// Live lift waits measured by skiers' phones, and the apps' diagnostic logs.
//
// Queue samples: each phone measures how long its owner stood in a lift line (from the track) and sends
// {liftId, wait, measuredAt}. Everyone at the same ski area then gets a live wait per lift: a median of
// the last half hour, recent samples counting most. Raw samples stay 30 days (time-of-day defaults later).
//
// Logs: structured events the apps buffer on disk and send in batches. No raw GPS traces, no tokens or
// emails (the apps strip them); kept 14 days to fix bugs and tune routing.

export const TELEMETRY_SCHEMA = `
CREATE TABLE IF NOT EXISTS queue_samples (
  id bigserial PRIMARY KEY,
  area text NOT NULL,
  lift_id text NOT NULL,
  wait_s integer NOT NULL,
  measured_at double precision NOT NULL,
  user_id text,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS queue_samples_area_time ON queue_samples (area, measured_at);
CREATE TABLE IF NOT EXISTS logs (
  id bigserial PRIMARY KEY,
  ts timestamptz NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now(),
  user_id text,
  device_id text,
  platform text,
  app_version text,
  build text,
  level text,
  category text,
  event text,
  area text,
  data jsonb
);
CREATE INDEX IF NOT EXISTS logs_ts ON logs (ts);
CREATE INDEX IF NOT EXISTS logs_category_ts ON logs (category, ts);
`;

/** A wait older than this isn't live any more (s). */
export const LIVE_WINDOW_S = 30 * 60;
/** A sample's weight halves about every 10 minutes. */
const DECAY_S = 600;
export const MAX_WAIT_S = 90 * 60;
export const QUEUE_RETENTION_DAYS = 30;
export const LOG_RETENTION_DAYS = 14;
export const MAX_SAMPLES_PER_POST = 50;
export const MAX_LOGS_PER_POST = 200;

const s = (v, max) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : null);
const n = (v) => (typeof v === 'number' && Number.isFinite(v) ? v : null);

/** The valid samples of one POST body, or [] (bad ones are dropped, not fatal). */
export function cleanSamples(body, now) {
  const area = s(body?.area, 80);
  if (!area || !Array.isArray(body?.samples)) return { area, samples: [] };
  const samples = body.samples.slice(0, MAX_SAMPLES_PER_POST).flatMap((x) => {
    const liftId = s(x?.liftId, 120), wait = n(x?.wait), at = n(x?.measuredAt);
    if (!liftId || wait === null || at === null) return [];
    if (wait < 0 || wait > MAX_WAIT_S) return [];
    if (at > now + 300 || at < now - 12 * 3600) return [];
    return [{ liftId, wait: Math.round(wait), measuredAt: at }];
  });
  return { area, samples };
}

/**
 * Per lift, the live wait from [rows] ({lift_id, wait_s, measured_at}): a weighted median of the samples
 * in the last [LIVE_WINDOW_S], newer ones weighing more. One sample is still shown, flagged lowConfidence.
 */
export function liveWaits(rows, now) {
  const byLift = new Map();
  for (const r of rows) {
    const age = now - r.measured_at;
    if (age < -300 || age > LIVE_WINDOW_S) continue;
    if (!byLift.has(r.lift_id)) byLift.set(r.lift_id, []);
    byLift.get(r.lift_id).push({ wait: r.wait_s, at: r.measured_at, w: Math.exp(-Math.max(0, age) / DECAY_S) });
  }
  const out = [];
  for (const [liftId, list] of byLift) {
    list.sort((a, b) => a.wait - b.wait);
    const total = list.reduce((t, x) => t + x.w, 0);
    let acc = 0, wait = list[list.length - 1].wait;
    for (const x of list) { acc += x.w; if (acc >= total / 2) { wait = x.wait; break; } }
    const latestAt = Math.max(...list.map((x) => x.at));
    out.push({ liftId, wait, samples: list.length, latestAt, lowConfidence: list.length < 2 });
  }
  return out.sort((a, b) => a.liftId.localeCompare(b.liftId));
}

/** The valid log events of one POST body, with the batch's device info on each. */
export function cleanLogs(body, now) {
  const device = s(body?.deviceId, 80), platform = s(body?.platform, 20);
  const appVersion = s(body?.appVersion, 20), build = s(body?.build, 20);
  if (!Array.isArray(body?.events)) return [];
  return body.events.slice(0, MAX_LOGS_PER_POST).flatMap((e) => {
    const event = s(e?.event, 80), category = s(e?.category, 40);
    if (!event || !category) return [];
    let ts = n(e?.ts);
    if (ts === null || ts > now + 600 || ts < now - 14 * 86400) ts = now;
    let data = null;
    if (e?.data && typeof e.data === 'object' && !Array.isArray(e.data)) {
      const text = JSON.stringify(e.data);
      data = text.length <= 4000 ? text : JSON.stringify({ truncated: text.slice(0, 3900) });
    }
    const level = ['debug', 'info', 'warn', 'error'].includes(e?.level) ? e.level : 'info';
    return [{ ts, device, platform, appVersion, build, level, category, event, area: s(e?.area, 80), data }];
  });
}
