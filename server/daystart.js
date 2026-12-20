// "Filip started skiing at Madonna di Campiglio": friends hear when one of theirs starts a ski day.
//
// The apps say when their day started on the location update they already send while recording
// (`dayStart`, `areaName` on PUT /api/location), so this costs the phones no extra calls. The server
// notes it for friends who are at or were last near the same ski area (same rule as the live map:
// same area id, otherwise within 25 km), batches starts close together into one push, caps pushes
// per person per day, and goes quiet (no sound) for someone who is skiing right now. Without push
// credentials, or past the cap, the notes still reach the app with /api/social and show on open.

import { sameArea, sameWorld } from './rideshare.js';
import { isSkiing } from './friendrequests.js';

export const DAY_START_SCHEMA = `
ALTER TABLE locations ADD COLUMN IF NOT EXISTS day_start double precision;
ALTER TABLE users ADD COLUMN IF NOT EXISTS notify_friend_days boolean NOT NULL DEFAULT true;
CREATE TABLE IF NOT EXISTS day_start_notices (
  id bigserial PRIMARY KEY,
  recipient_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  friend_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  day_start double precision NOT NULL,
  area text,
  area_name text,
  created_at double precision NOT NULL,
  sent_at double precision,
  pushed boolean NOT NULL DEFAULT false
);
CREATE UNIQUE INDEX IF NOT EXISTS day_start_notices_once ON day_start_notices (recipient_id, friend_id, day_start);
CREATE INDEX IF NOT EXISTS day_start_notices_recipient ON day_start_notices (recipient_id, created_at);
`;

/** A start only counts while it's fresh: an app reconnecting hours into its day isn't news. */
export const FRESH_START_S = 30 * 60;
/** Who hears: friends whose last location (today, or yesterday's ski day) is at the same area. */
export const RECIPIENT_AGE_S = 36 * 3600;
/** The first start waits this long, so friends starting together at the lift make one push. */
export const GRACE_S = 90;
/** Later starts wait until this long after the last push, then go out together. */
export const BATCH_S = 10 * 60;
/** At most this many pushes a person a day; the rest show in the app. */
export const DAILY_CAP = 3;
/** How long a note shows in the app. */
export const NOTICE_S = 12 * 3600;
/** A friend counts as still skiing while their phone sent a fix this recently. */
export const ACTIVE_S = 15 * 60;
const SAME_AREA_M = 25000;
const SAME_DAY_S = 4 * 3600;

function names(list, lang) {
  if (list.length === 1) return list[0];
  const and = lang === 'ro' ? 'și' : 'and';
  return `${list.slice(0, -1).join(', ')} ${and} ${list[list.length - 1]}`;
}

/** The push words: one friend "started skiing at X", several "are skiing at X". */
export function dayStartText(friendNames, areaName, lang) {
  const who = names(friendNames, lang);
  const ro = lang === 'ro';
  const at = areaName ? (ro ? ` la ${areaName}` : ` at ${areaName}`) : '';
  if (friendNames.length === 1) {
    return {
      title: ro ? `${who} a început ziua de schi${at}` : `${who} started skiing${at}`,
      body: ro ? 'Vezi unde e pe hartă.' : 'See where on the map.',
    };
  }
  return {
    title: ro ? `${who} schiază${at}` : `${who} are skiing${at}`,
    body: ro ? 'Vezi unde sunt pe hartă.' : 'See where they are on the map.',
  };
}

export function dayStartRoutes(ctx) {
  const { q, readJson, now, push, log = console, graceS = GRACE_S, batchS = BATCH_S } = ctx;

  /**
   * Called from PUT /api/location with the body it got. A new, fresh `dayStart` notes the start for
   * friends at the same area; repeats of the same day do nothing. [prev] is my day_start before.
   */
  async function located(me, b, prev, t) {
    const ds = typeof b.dayStart === 'number' && Number.isFinite(b.dayStart) ? b.dayStart : null;
    // A restart within hours (stop, start again) is the same day as far as friends are concerned.
    if (ds === null || (prev !== null && Math.abs(ds - prev) < SAME_DAY_S) || ds > t + 60 || t - ds > FRESH_START_S) return;
    const mine = (await q('SELECT lat, lon, area FROM locations WHERE user_id = $1', [me])).rows[0];
    const r = await q(
      `SELECT f.friend_id AS id, l.lat, l.lon, l.area FROM friendships f
         JOIN locations l ON l.user_id = f.friend_id JOIN users u ON u.id = f.friend_id
        WHERE f.user_id = $1 AND l.updated_at > $2 AND u.notify_friend_days`, [me, t - RECIPIENT_AGE_S]);
    const to = r.rows.filter((l) => sameWorld(me, l.id) && sameArea(mine, l, SAME_AREA_M)).map((l) => l.id);
    const areaName = typeof b.areaName === 'string' ? b.areaName.trim().slice(0, 80) || null : null;
    for (const id of to) {
      await q(`INSERT INTO day_start_notices (recipient_id, friend_id, day_start, area, area_name, created_at)
               VALUES ($1, $2, $3, $4, $5, $6) ON CONFLICT DO NOTHING`, [id, me, ds, mine?.area || null, areaName, t]);
    }
    log.log(`day start: ${to.length} friend(s) to tell`);
    if (to.length) setImmediate(() => flush(now()).catch((e) => log.error('day start flush:', e.message)));
  }

  /** Sends what's due: one push per person, with every friend who started since the last one. */
  async function flush(t = now()) {
    const due = (await q(
      `SELECT recipient_id, min(created_at) AS first FROM day_start_notices
        WHERE sent_at IS NULL AND created_at > $1 GROUP BY recipient_id`, [t - NOTICE_S])).rows;
    let sent = 0;
    for (const { recipient_id: to, first } of due) {
      const last = (await q(
        `SELECT max(sent_at) AS last, count(DISTINCT sent_at) FILTER (WHERE pushed AND sent_at > $2) AS today
           FROM day_start_notices WHERE recipient_id = $1`, [to, t - 86400])).rows[0];
      if (t < first + graceS || (last.last && t < last.last + batchS)) continue;
      const pending = (await q(
        `SELECT n.id, u.name, n.area_name FROM day_start_notices n JOIN users u ON u.id = n.friend_id
          WHERE n.recipient_id = $1 AND n.sent_at IS NULL ORDER BY n.created_at`, [to])).rows;
      if (!pending.length) continue;
      const pushed = Number(last.today) < DAILY_CAP && await send(to, pending, t);
      await q('UPDATE day_start_notices SET sent_at = $2, pushed = $3 WHERE id = ANY($1)',
        [pending.map((p) => p.id), t, pushed]);
      sent += pushed ? 1 : 0;
    }
    return sent;
  }

  /** True when at least one of their phones got it. Never to review accounts. */
  async function send(to, pending, t) {
    if (to.startsWith('review:')) return false;
    try {
      const tokens = (await q('SELECT token, platform, env, lang FROM push_tokens WHERE user_id = $1', [to])).rows;
      if (!tokens.length) return false;
      const loc = (await q('SELECT activity, paused, updated_at FROM locations WHERE user_id = $1', [to])).rows[0];
      const quiet = isSkiing(loc, t);
      const who = [...new Set(pending.map((p) => p.name || 'Skier'))];
      const areaName = pending.find((p) => p.area_name)?.area_name || null;
      let ok = 0, gone = [];
      for (const lang of [...new Set(tokens.map((x) => x.lang || 'en'))]) {
        const out = await push.send(tokens.filter((x) => (x.lang || 'en') === lang),
          { ...dayStartText(who, areaName, lang), quiet, data: { kind: 'friend_day', name: who.join(', ') } });
        ok += out.sent || 0;
        gone = gone.concat(out.gone);
      }
      if (gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [gone]);
      return ok > 0;
    } catch (e) {
      log.error('day start push:', e.message);
      return false;
    }
  }

  /** Starts I wasn't pushed about (no push set up, or past the cap), for the app to show on open. */
  async function notices(me, t = now()) {
    // "Filip is already skiing" only while he really is: his phone is still sending this day's fixes
    // (fresh, same day_start) from the same ski area. Finished, gone quiet or on the bus home: no line.
    const r = await q(
      `SELECT n.id, n.friend_id, u.name, n.area_name, n.created_at FROM day_start_notices n
         JOIN users u ON u.id = n.friend_id
         JOIN locations l ON l.user_id = n.friend_id
        WHERE n.recipient_id = $1 AND n.created_at > $2 AND NOT n.pushed
          AND l.updated_at > $3 AND NOT l.paused
          AND l.day_start IS NOT NULL AND abs(l.day_start - n.day_start) < $4
          AND (n.area IS NULL OR l.area = n.area)
        ORDER BY n.created_at`, [me, t - NOTICE_S, t - ACTIVE_S, SAME_DAY_S]);
    return r.rows.map((n) => ({ id: String(n.id), friendId: n.friend_id, name: n.name, areaName: n.area_name || undefined, at: n.created_at }));
  }

  const routes = {
    /** { friendDays: bool }: whether I hear when friends start skiing (default on). */
    'PUT /api/notifications': async (req, me) => {
      const b = await readJson(req);
      if (typeof b.friendDays === 'boolean') await q('UPDATE users SET notify_friend_days = $2 WHERE id = $1', [me, b.friendDays]);
      const r = await q('SELECT notify_friend_days FROM users WHERE id = $1', [me]);
      return { friendDays: r.rows[0]?.notify_friend_days ?? true };
    },
  };

  return { located, flush, notices, routes };
}
