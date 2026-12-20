// Bringing people back, and letting them choose which notifications they get.
//
// - Notification settings per type (GET/PUT /api/notifications). Every push type checks them on the server;
//   "Need help" always rings. Old apps keep sending { friendDays } and get it back.
// - Ski visits: one row per person, ski area and day, noted from the location updates phones already send
//   while recording a day (no extra calls). They drive the two hooks below.
// - Season opening, for areas someone skied in an earlier season and not yet this one: "Sinaia opens on
//   Saturday" (from season_openings, a small table we keep) a few days ahead, otherwise "The season is on at
//   Sinaia" once a Pistio user records the first day there this season. Once per area and season.
// - Fresh snow: each morning, Open-Meteo's last-day snowfall at areas visited in the last 30 days. People who
//   skied there get a silent push; the phone shows "35 cm of fresh snow at Sinaia" only if it is within 250 km
//   (it knows where it is; the server never asks). At most once every 3 days per area and person.
// All of it daytime only (07:00–20:00 UTC), never to store-review accounts.

import { quietHours } from './versions.js';
import { NOTIFY_TYPES, allows } from './notifyprefs.js';

export { NOTIFY_TYPES, allows };

export const REENGAGE_SCHEMA = `
ALTER TABLE users ADD COLUMN IF NOT EXISTS notify_prefs jsonb NOT NULL DEFAULT '{}'::jsonb;
CREATE TABLE IF NOT EXISTS ski_visits (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  area text NOT NULL,
  area_name text,
  lat double precision NOT NULL,
  lon double precision NOT NULL,
  alt double precision,
  day text NOT NULL,
  season text NOT NULL,
  first_at double precision NOT NULL,
  PRIMARY KEY (user_id, area, day)
);
CREATE INDEX IF NOT EXISTS ski_visits_area ON ski_visits (area, season);
CREATE TABLE IF NOT EXISTS season_openings (
  area text PRIMARY KEY,
  area_name text NOT NULL,
  opens_on text NOT NULL
);
CREATE TABLE IF NOT EXISTS reengage_sent (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind text NOT NULL,
  area text NOT NULL,
  key text NOT NULL,
  sent_at double precision NOT NULL,
  PRIMARY KEY (user_id, kind, area, key)
);
`;

/** "2026/27" for any day from July 2026 to June 2027 (northern-hemisphere seasons). */
export function seasonOf(t) {
  const d = new Date(t * 1000);
  const y = d.getUTCMonth() >= 6 ? d.getUTCFullYear() : d.getUTCFullYear() - 1;
  return `${y}/${String((y + 1) % 100).padStart(2, '0')}`;
}

const dayOf = (t) => new Date(t * 1000).toISOString().slice(0, 10);

export const SNOW_MIN_CM = 15;
export const SNOW_RECENT_S = 30 * 86400;
export const SNOW_REPEAT_S = 3 * 86400;
export const SNOW_RADIUS_KM = 250;
export const OPENING_AHEAD_DAYS = 3;

export function seasonText(kind, areaName, opensOn, lang) {
  const ro = lang === 'ro';
  if (kind === 'announced') {
    const day = new Date(`${opensOn}T12:00:00Z`).toLocaleDateString(ro ? 'ro-RO' : 'en-GB', { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'UTC' });
    return ro ? { title: `${areaName} se deschide ${day}`, body: 'Începe sezonul. Pistio te așteaptă pe pârtie.' }
      : { title: `${areaName} opens on ${day}`, body: 'The season is starting. Pistio is ready when you are.' };
  }
  return ro ? { title: `A început sezonul la ${areaName}`, body: 'Primii schiori sunt deja pe pârtie.' }
    : { title: `The season is on at ${areaName}`, body: 'The first skiers are on the slopes today.' };
}

export function snowText(cm, areaName, lang) {
  return lang === 'ro'
    ? { title: `${cm} cm de zăpadă proaspătă la ${areaName}`, body: 'Pârtiile te așteaptă.' }
    : { title: `${cm} cm of fresh snow at ${areaName}`, body: 'The slopes are waiting.' };
}

/** Open-Meteo: snowfall in cm over the last day at a point (and its elevation, if known). */
export async function openMeteoSnow({ lat, lon, alt }, fetchImpl = fetch) {
  const u = new URL('https://api.open-meteo.com/v1/forecast');
  u.search = new URLSearchParams({
    latitude: lat.toFixed(4), longitude: lon.toFixed(4), daily: 'snowfall_sum', past_days: '1', forecast_days: '1', timezone: 'UTC',
    ...(Number.isFinite(alt) ? { elevation: String(Math.round(alt)) } : {}),
  }).toString();
  const r = await fetchImpl(u, { signal: AbortSignal.timeout(10000) });
  if (!r.ok) throw new Error(`open-meteo ${r.status}`);
  const j = await r.json();
  const v = j?.daily?.snowfall_sum?.[0];
  return Number.isFinite(v) ? v : 0;
}

export function reengageRoutes({ q, HttpError, readJson, str, now, push, snowAt = openMeteoSnow, quiet = quietHours, log = console }) {
  /** From PUT /api/location while recording: notes today's visit to this ski area. */
  async function visited(me, b, t) {
    const area = str(b.area, 80);
    if (!area || typeof b.dayStart !== 'number' || me.startsWith('review:')) return;
    const lat = Number(b.lat); const lon = Number(b.lon);
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) return;
    await q(`INSERT INTO ski_visits (user_id, area, area_name, lat, lon, alt, day, season, first_at)
             VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9) ON CONFLICT DO NOTHING`,
      [me, area, str(b.areaName, 80), lat, lon, Number.isFinite(Number(b.alt)) ? Number(b.alt) : null, dayOf(t), seasonOf(t), t]);
  }

  async function sendTo(userId, kind, area, key, text, data, { silent = false, minBuild = 0 } = {}) {
    const claimed = await q(`INSERT INTO reengage_sent (user_id, kind, area, key, sent_at) VALUES ($1, $2, $3, $4, $5)
                             ON CONFLICT DO NOTHING RETURNING user_id`, [userId, kind, area, key, now()]);
    if (!claimed.rowCount) return 0;
    const tokens = (await q(`SELECT token, platform, env, lang FROM push_tokens WHERE user_id = $1 AND COALESCE(app_build, 0) >= $2`,
      [userId, minBuild])).rows;
    let sent = 0; let gone = [];
    for (const lang of [...new Set(tokens.map((x) => x.lang || 'en'))]) {
      const msg = text(lang);
      const out = await push.send(tokens.filter((x) => (x.lang || 'en') === lang), { ...msg, data: { kind, area, ...data }, quiet: true, silent });
      sent += out.sent; gone = gone.concat(out.gone);
    }
    if (gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [gone]);
    return sent;
  }

  /** Season openings: announced dates a few days ahead, or the first recorded day of the season. */
  async function seasons(t = now()) {
    if (quiet(t)) return { sent: 0 };
    const season = seasonOf(t);
    const today = dayOf(t);
    const ahead = dayOf(t + OPENING_AHEAD_DAYS * 86400);
    let sent = 0;
    // Areas opening soon (announced) or already open this season (someone recorded a day there).
    const areas = (await q(
      `SELECT area, area_name, opens_on, 'announced' AS how FROM season_openings WHERE opens_on >= $1 AND opens_on <= $2
       UNION ALL
       SELECT v.area, max(v.area_name), NULL, 'first' FROM ski_visits v WHERE v.season = $3
          AND NOT EXISTS (SELECT 1 FROM season_openings o WHERE o.area = v.area AND o.opens_on >= $1)
        GROUP BY v.area`, [today, ahead, season])).rows;
    for (const a of areas) {
      // People who skied here in an earlier season, not yet this one, and want these.
      const who = (await q(
        `SELECT DISTINCT v.user_id FROM ski_visits v
          WHERE v.area = $1 AND v.season < $2 AND v.user_id NOT LIKE 'review:%' AND ${allows('season', 'v.user_id')}
            AND NOT EXISTS (SELECT 1 FROM ski_visits w WHERE w.user_id = v.user_id AND w.area = v.area AND w.season = $2)`,
        [a.area, season])).rows;
      for (const { user_id: id } of who) {
        sent += await sendTo(id, 'season', a.area, season, (lang) => seasonText(a.how, a.area_name || a.area, a.opens_on, lang), {});
      }
    }
    return { sent };
  }

  /** Fresh snow at areas visited in the last month; the phone decides if it's near enough to show it. */
  async function snow(t = now()) {
    if (quiet(t)) return { sent: 0 };
    let sent = 0;
    const areas = (await q(
      `SELECT area, max(area_name) AS area_name, avg(lat) AS lat, avg(lon) AS lon, max(alt) AS alt
         FROM ski_visits WHERE first_at > $1 GROUP BY area`, [t - SNOW_RECENT_S])).rows;
    for (const a of areas) {
      let cm;
      try { cm = Math.round(await snowAt({ lat: a.lat, lon: a.lon, alt: a.alt })); } catch (e) { log.error('snow', a.area, e.message); continue; }
      if (cm < SNOW_MIN_CM) continue;
      const who = (await q(
        `SELECT DISTINCT v.user_id FROM ski_visits v
          WHERE v.area = $1 AND v.first_at > $2 AND v.user_id NOT LIKE 'review:%' AND ${allows('snow', 'v.user_id')}
            AND NOT EXISTS (SELECT 1 FROM reengage_sent s WHERE s.user_id = v.user_id AND s.kind = 'snow' AND s.area = v.area AND s.sent_at > $3)`,
        [a.area, t - SNOW_RECENT_S, t - SNOW_REPEAT_S])).rows;
      for (const { user_id: id } of who) {
        sent += await sendTo(id, 'snow', a.area, dayOf(t), (lang) => snowText(cm, a.area_name || a.area, lang),
          { cm: String(cm), lat: String(a.lat), lon: String(a.lon), radiusKm: String(SNOW_RADIUS_KM), areaName: a.area_name || '' },
          // Silent: the phone shows it only within SNOW_RADIUS_KM. Apps before build 27 can't check, so they don't get it.
          { silent: true, minBuild: 27 });
      }
    }
    return { sent };
  }

  return {
    visited,
    seasons,
    snow,
    routes: {
      /** My notification settings: { requests, friendDays, messages, groups, arrival, season, snow, updates }. */
      'GET /api/notifications': async (_req, me) => prefsOf(me),
      'PUT /api/notifications': async (req, me) => {
        const b = await readJson(req);
        const set = Object.fromEntries(NOTIFY_TYPES.filter((k) => typeof b[k] === 'boolean').map((k) => [k, b[k]]));
        if (Object.keys(set).length) {
          await q(`UPDATE users SET notify_prefs = notify_prefs || $2::jsonb WHERE id = $1`, [me, JSON.stringify(set)]);
          if ('friendDays' in set) await q('UPDATE users SET notify_friend_days = $2 WHERE id = $1', [me, set.friendDays]);
        }
        return prefsOf(me);
      },
    },
  };

  async function prefsOf(me) {
    const r = (await q('SELECT notify_prefs, notify_friend_days FROM users WHERE id = $1', [me])).rows[0];
    const p = r?.notify_prefs || {};
    const out = Object.fromEntries(NOTIFY_TYPES.map((k) => [k, p[k] !== false]));
    out.friendDays = r ? r.notify_friend_days : true;
    return out;
  }
}
