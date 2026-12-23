// The median skier: what "1×" means in Settings > Your pace.
//
// Each phone sends how fast its owner skis each slope colour and moves on the flat (m/s, learned on the phone
// from recorded days; no track, no place, no date), once a day at most. One row per skier, replaced each time.
// The reference is the median over skiers, each counting once however much they ski, worked out about once a
// week. A colour needs MIN_SKIERS: a median of fewer says little, and could tell one person's speed.
import { median } from './telemetry.js';
import { isSandbox } from './testaccounts.js';

export const PACE_SCHEMA = `
CREATE TABLE IF NOT EXISTS skier_pace (
  user_id text PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  speeds jsonb NOT NULL,
  updated_at double precision NOT NULL
);
CREATE TABLE IF NOT EXISTS pace_reference (
  id integer PRIMARY KEY CHECK (id = 1),
  speeds jsonb NOT NULL,
  skiers integer NOT NULL,
  computed_at double precision NOT NULL
);
`;

/** Slope colours (PaceBook.KEYS in the shared core) and "flat": skating and walking between lifts. */
export const PACE_KEYS = ['novice', 'easy', 'intermediate', 'advanced', 'expert', 'unknown', 'flat'];
export const MIN_SKIERS = 5;
/** On one colour, less skiing than this (s) isn't yet that skier's pace. */
export const MIN_SECONDS = 600;
export const REFRESH_S = 7 * 86400;
/** Not heard from for a year: no longer counted, and deleted. */
export const RETENTION_S = 365 * 86400;
const SPEED = [0.3, 30];

/** The usable speeds of a post: { easy: 3.95, … }; the rest is dropped. */
export function cleanPace(pace) {
  const out = {};
  for (const key of PACE_KEYS) {
    const x = Object.hasOwn(pace, key) ? pace[key] : null;
    if (typeof x?.speed !== 'number' || typeof x?.seconds !== 'number') continue;
    if (!(x.speed >= SPEED[0] && x.speed <= SPEED[1]) || !(x.seconds >= MIN_SECONDS)) continue;
    out[key] = Math.round(x.speed * 100) / 100;
  }
  return out;
}

/** The median per colour over [rows] ({ speeds }), and how many skiers are behind it. */
export function paceReference(rows) {
  const speeds = {};
  const counted = new Set();
  for (const key of PACE_KEYS) {
    const who = rows.filter((r) => typeof r.speeds?.[key] === 'number');
    if (who.length < MIN_SKIERS) continue;
    speeds[key] = Math.round(median(who.map((r) => r.speeds[key])) * 100) / 100;
    who.forEach((r) => counted.add(r));
  }
  return { speeds, skiers: counted.size };
}

export function paceRoutes({ q, readJson, HttpError, now, limit }) {
  async function reference() {
    const t = now();
    const { rows: [kept] } = await q('SELECT speeds, skiers, computed_at FROM pace_reference WHERE id = 1');
    if (kept && t - kept.computed_at < REFRESH_S) return kept;
    const { rows } = await q('SELECT speeds FROM skier_pace WHERE updated_at > $1', [t - RETENTION_S]);
    const fresh = { ...paceReference(rows), computed_at: t };
    // Nothing to publish yet: looked at again next time, so the week starts with the first real median.
    if (!fresh.skiers) {
      if (kept) await q('DELETE FROM pace_reference WHERE id = 1');
      return fresh;
    }
    await q(`INSERT INTO pace_reference (id, speeds, skiers, computed_at) VALUES (1, $1, $2, $3)
      ON CONFLICT (id) DO UPDATE SET speeds = excluded.speeds, skiers = excluded.skiers, computed_at = excluded.computed_at`,
      [JSON.stringify(fresh.speeds), fresh.skiers, t]);
    return fresh;
  }

  return {
    routes: {
      /**
       * { pace: { easy: { speed, seconds }, … } } replaces what I sent before; an empty pace (sharing off, pace
       * reset) deletes it; no pace (nothing learned on this phone) leaves it. -> the median skier.
       */
      'POST /api/pace': async (req, me) => {
        if (!limit(me)) throw new HttpError(429, 'slow_down');
        const { pace } = await readJson(req, 4096) || {};
        // Store reviewers and test accounts never move the median.
        if (pace && typeof pace === 'object' && !Array.isArray(pace) && !isSandbox(me)) {
          const speeds = cleanPace(pace);
          if (Object.keys(speeds).length) {
            await q(`INSERT INTO skier_pace (user_id, speeds, updated_at) VALUES ($1, $2, $3)
              ON CONFLICT (user_id) DO UPDATE SET speeds = excluded.speeds, updated_at = excluded.updated_at`,
              [me, JSON.stringify(speeds), now()]);
          } else await q('DELETE FROM skier_pace WHERE user_id = $1', [me]);
        }
        const r = await reference();
        return { speeds: r.speeds, skiers: r.skiers, computedAt: r.computed_at };
      },
    },
    purge: () => q('DELETE FROM skier_pace WHERE updated_at < $1', [now() - RETENTION_S]),
  };
}
