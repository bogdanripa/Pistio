// Live lift waits measured by skiers' phones, and the apps' diagnostic logs.
//
// Queue samples: each phone measures how long its owner stood in a lift line (from the track) and sends
// {liftId, wait, measuredAt, ride, slot, dayType}. Everyone at the same ski area then gets, per lift:
//  - a live wait: a median of the last half hour, recent samples counting most;
//  - the usual wait for each half hour of the day (local time at the resort, which the phone sends as
//    `slot` 0–47) on weekdays and on weekends/holidays, since queues follow the clock;
//  - the median ride time (board to unload), so routes use real lift speeds.
// Raw samples stay one season (120 days); nothing in them says who measured what beyond the user id.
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
ALTER TABLE queue_samples ADD COLUMN IF NOT EXISTS ride_s integer;
ALTER TABLE queue_samples ADD COLUMN IF NOT EXISTS slot smallint;
ALTER TABLE queue_samples ADD COLUMN IF NOT EXISTS day_type text;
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
export const QUEUE_RETENTION_DAYS = 120;
/** Usual waits and ride times look this far back, older samples counting less (half weight per ~30 days). */
export const HISTORY_DAYS = 120;
const HISTORY_DECAY_S = 30 * 86400 / Math.LN2;
export const DAY_TYPES = ['wd', 'we'];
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
    let ride = n(x?.ride);
    if (ride !== null && (ride < 20 || ride > 3600)) ride = null;
    let slot = n(x?.slot);
    if (slot !== null && (slot < 0 || slot > 47)) slot = null;
    const dayType = DAY_TYPES.includes(x?.dayType) ? x.dayType : null;
    return [{ liftId, wait: Math.round(wait), measuredAt: at, ride: ride === null ? null : Math.round(ride),
      slot: slot === null ? null : Math.floor(slot), dayType }];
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

function weightedMedian(list) {
  list.sort((a, b) => a.v - b.v);
  const total = list.reduce((t, x) => t + x.w, 0);
  let acc = 0;
  for (const x of list) { acc += x.w; if (acc >= total / 2) return x.v; }
  return list[list.length - 1].v;
}

/** Per lift, the median ride time (s) over the season, recent rides counting more; needs 2 rides. */
export function liftRides(rows, now) {
  const by = new Map();
  for (const r of rows) {
    if (r.ride_s == null) continue;
    const age = Math.max(0, now - r.measured_at);
    if (age > HISTORY_DAYS * 86400) continue;
    if (!by.has(r.lift_id)) by.set(r.lift_id, []);
    by.get(r.lift_id).push({ v: r.ride_s, w: Math.exp(-age / HISTORY_DECAY_S) });
  }
  const out = {};
  for (const [lift, list] of by) if (list.length >= 2) out[lift] = weightedMedian(list);
  return out;
}

/**
 * The usual wait per lift for each half hour of the day, by day type: {liftId: {"we-21": 420, …}}.
 * A slot borrows its neighbours (half weight) so a few samples already say something; it needs 3 in all.
 */
export function typicalWaits(rows, now) {
  const by = new Map();
  for (const r of rows) {
    if (r.slot == null || !DAY_TYPES.includes(r.day_type)) continue;
    const age = Math.max(0, now - r.measured_at);
    if (age > HISTORY_DAYS * 86400) continue;
    const w = Math.exp(-age / HISTORY_DECAY_S);
    for (const [d, f] of [[0, 1], [-1, 0.5], [1, 0.5]]) {
      const slot = r.slot + d;
      if (slot < 0 || slot > 47) continue;
      const key = `${r.lift_id}|${r.day_type}-${slot}`;
      if (!by.has(key)) by.set(key, []);
      by.get(key).push({ v: r.wait_s, w: w * f, own: d === 0 });
    }
  }
  const out = {};
  for (const [key, list] of by) {
    if (list.length < 3 || !list.some((x) => x.own)) continue;
    const [lift, slot] = key.split('|');
    (out[lift] ??= {})[slot] = weightedMedian(list);
  }
  return out;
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
