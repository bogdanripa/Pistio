// Where friends are while they ski: my position in, theirs out, only at the same ski area.

import { ACTIVE_S } from './daystart.js';
import { ACTIVE } from './groups.js';
import { HttpError, now, num, readJson, str } from './http.js';
import { stillSince } from './messages.js';
import { NOT_BLOCKED } from './moderation.js';
import { cleanHeading, fixTime, sameArea } from './rideshare.js';

/** Friends' locations older than this are not handed out at all. */
export const LOCATION_MAX_AGE_S = 12 * 3600;
/** ...and not older than this to someone who only says they're at the ski area and shares no position there. */
const LOOKING_MAX_AGE_S = 3 * 3600;
/**
 * A friend counts as skiing (recording a day) while their phone has shared a position this recently. Recording
 * phones send one every 10 s while moving and every minute while paused; this leaves room for a lift with no signal.
 */
const SKIING_WINDOW_S = 30 * 60;
/** A phone that checks in is noted at most this often (it asks every 15 s on screen, every minute in the pocket). */
const CHECK_IN_EVERY_S = 45;
/** Friends see each other only at the same ski area: same area id when both apps send one, else this close. */
export const SAME_AREA_M = 25000;

/** Where the app says it is now, from ?lat=&lon=&area= (all optional but lat/lon); null if missing or nonsense. */
function placeFrom(params) {
  const lat = Number(params.get('lat')), lon = Number(params.get('lon'));
  if (!params.has('lat') || !params.has('lon') || !Number.isFinite(lat) || !Number.isFinite(lon)) return null;
  if (Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat === 0 && lon === 0)) return null;
  return { lat, lon, area: str(params.get('area'), 80) };
}

export function locationRoutes({ q, places, dayStarts, reengage }) {
  const routes = {
    /**
     * My latest position, or `paused: true` when I've turned sharing off. `at` is when the fix was taken (a phone
     * that was offline sends its latest one late); an older fix than the one stored is ignored. `heading`
     * ({ name, lat, lon, kind?, ref?, etaAt? }) is where I'm navigating to; null or missing clears it.
     *
     * Apps send it live only from inside a ski area and only when a friend or group-mate could see it. With nobody
     * to see it they send one position per ski day, for the visit noted below. `away: true` (no position) says I've
     * left the ski area: the position is dropped, so I and my friends there stop seeing each other. updated_at stays,
     * so a fix taken before I left can't bring it back as new.
     */
    'PUT /api/location': async (req, me) => {
      const b = await readJson(req);
      if (b.away === true) {
        await q(`UPDATE locations SET lat = 0, lon = 0, alt = NULL, area = NULL, way = NULL, heading = NULL, still_since = NULL, seen_at = NULL
                  WHERE user_id = $1`, [me]);
        return { ok: true };
      }
      const paused = b.paused === true;
      const lat = num(b.lat), lon = num(b.lon);
      const t = now();
      if (paused) {
        await q(
          `INSERT INTO locations (user_id, lat, lon, paused, updated_at) VALUES ($1, 0, 0, true, $2)
           ON CONFLICT (user_id) DO UPDATE SET paused = true, heading = NULL, seen_at = NULL, updated_at = EXCLUDED.updated_at`, [me, t]);
        return { ok: true };
      }
      if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) throw new HttpError(400, 'bad_location');
      const battery = num(b.battery);
      const at = fixTime(b.at, t, LOCATION_MAX_AGE_S);
      const heading = cleanHeading(b.heading, t);
      // One place too many for a day (places.js): my friends still get the position, but it opens no ski area to me.
      const here = places(me, { lat, lon });
      // When my ski day started (sent while recording): a new one tells friends at the same area.
      const before = (await q('SELECT day_start, lat, lon, activity, paused, still_since FROM locations WHERE user_id = $1', [me])).rows[0];
      const prev = before?.day_start ?? null;
      const dayStart = num(b.dayStart);
      // Standing still since when (a stop on a slope for minutes: "You OK?" on friends' phones).
      const still = stillSince(before, { lat, lon, activity: str(b.activity, 20), at });
      const r = await q(
        `INSERT INTO locations (user_id, lat, lon, alt, activity, way, battery, paused, updated_at, area, heading, charging, day_start, still_since)
         VALUES ($1, $2, $3, $4, $5, $6, $7, false, $8, $9, $10::jsonb, $11, $12, $13)
         ON CONFLICT (user_id) DO UPDATE SET lat = EXCLUDED.lat, lon = EXCLUDED.lon, alt = EXCLUDED.alt,
           activity = EXCLUDED.activity, way = EXCLUDED.way, battery = EXCLUDED.battery, paused = false,
           updated_at = EXCLUDED.updated_at, area = EXCLUDED.area, heading = EXCLUDED.heading, charging = EXCLUDED.charging,
           day_start = COALESCE(EXCLUDED.day_start, locations.day_start), still_since = EXCLUDED.still_since
         WHERE locations.updated_at <= EXCLUDED.updated_at`,
        [me, lat, lon, num(b.alt), str(b.activity, 20), str(b.way, 120),
          battery === null ? null : Math.max(0, Math.min(100, Math.round(battery))), at, here ? str(b.area, 80) : null,
          heading ? JSON.stringify(heading) : null, typeof b.charging === 'boolean' ? b.charging : null, dayStart, still]);
      await dayStarts.located(me, b, prev, t);
      if (here && r.rowCount > 0 && dayStart !== null) await reengage.visited(me, b, at);
      return { ok: true, stored: r.rowCount > 0 };
    },

    /**
     * Just arrived at a ski area ({ area, lat, lon }): which friends are skiing here right now, so the phone can
     * say "Bogdan is also skiing here" next to its own "Welcome to Sinaia". Only friends really skiing (a fix in the
     * last 15 minutes, not paused, a day started) at the same area. My place is used for the check only, never stored.
     */
    'POST /api/arrival': async (req, me) => {
      const b = await readJson(req);
      const lat = num(b.lat), lon = num(b.lon);
      if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) throw new HttpError(400, 'bad_location');
      const mine = { lat, lon, area: str(b.area, 80) };
      if (!places(me, mine)) return { skiing: [] };
      const t = now();
      const r = await q(
        `SELECT u.id, u.name, l.lat, l.lon, l.area, l.day_start FROM friendships f
           JOIN locations l ON l.user_id = f.friend_id JOIN users u ON u.id = f.friend_id
          WHERE f.user_id = $1 AND l.updated_at > $2 AND NOT l.paused AND l.day_start IS NOT NULL
          ORDER BY l.day_start`, [me, t - ACTIVE_S]);
      return { skiing: r.rows.filter((l) => sameArea(mine, l, SAME_AREA_M)).map((l) => ({ id: l.id, name: l.name, since: l.day_start })) };
    },

    /**
     * Where my friends (and people in a group with me) are: only them, only recent, and only those at the same ski area as me
     * right now (same area id when both apps send one, otherwise within 25 km). Someone at home
     * never sees friends on the slopes, and the other way round. "Location paused" follows the
     * same rule, by the last place they shared. `skiing: true` marks friends recording a day now.
     *
     * Before my own day starts my last shared position is old (it's only sent while recording), so
     * the app may say where it is now: ?lat=&lon=&area=. It's used for the same-area check only, never
     * stored or shown to anyone, and not when I've paused sharing: no sharing, no friends.
     *
     * The phone's word is all there is for where it is, so it gets a few places a day (places.js), and until I
     * share a position at the ski area myself I see friends' last hours there, not their whole day.
     *
     * ?live=1: a day is being recorded and shared live, and this call is also a sign of life. A phone on a hut's table
     * has no new fix for an hour, so its position (`updatedAt`) is old, but friends read "last seen 1 min ago"
     * (`seenAt`, only when newer). It never makes a position newer: who sees whom, `skiing` and everything else
     * goes by the fix. Nothing is noted without a position friends can see now (paused, left the area).
     */
    'GET /api/locations': async (req, me) => {
      const t = now();
      const stored = (await q('SELECT lat, lon, area, paused, updated_at FROM locations WHERE user_id = $1', [me])).rows[0];
      const params = new URL(req.url, 'http://x').searchParams;
      if (params.get('live') === '1') {
        await q(`UPDATE locations SET seen_at = $2 WHERE user_id = $1 AND NOT paused AND NOT (lat = 0 AND lon = 0)
                    AND updated_at >= $3 AND (seen_at IS NULL OR seen_at < $4)`, [me, t, t - LOCATION_MAX_AGE_S, t - CHECK_IN_EVERY_S]);
      }
      const here = placeFrom(params);
      const mine = stored?.paused ? null
        : here ?? (stored && stored.updated_at >= t - LOCATION_MAX_AGE_S ? stored : null);
      if (!mine || (mine.lat === 0 && mine.lon === 0) || !places(me, mine)) return { friends: [] };
      const sharing = stored && stored.updated_at >= t - LOCATION_MAX_AGE_S && sameArea(mine, stored, SAME_AREA_M);
      const r = await q(
        `SELECT u.id, u.name, l.lat, l.lon, l.alt, l.activity, l.way, l.battery, l.paused, l.updated_at, l.area, l.heading, l.charging, l.still_since, l.seen_at,
                EXISTS (SELECT 1 FROM friendships f WHERE f.user_id = $1 AND f.friend_id = p.id) AS friend
           FROM (SELECT friend_id AS id FROM friendships WHERE user_id = $1
                 UNION
                 SELECT m2.user_id FROM group_members m JOIN group_members m2 ON m2.group_id = m.group_id
                   JOIN ski_groups g ON g.id = m.group_id
                  WHERE m.user_id = $1 AND m2.user_id <> $1 AND ${ACTIVE('g', '$3')}) p
           JOIN locations l ON l.user_id = p.id JOIN users u ON u.id = p.id
          WHERE l.updated_at > $2 AND ${NOT_BLOCKED('$1', 'p.id')}`, [me, t - (sharing ? LOCATION_MAX_AGE_S : LOOKING_MAX_AGE_S), t]);
      return {
        friends: r.rows.filter((l) => sameArea(mine, l, SAME_AREA_M)).map((l) => (l.paused
          ? { id: l.id, name: l.name, paused: true, skiing: false, updatedAt: l.updated_at, friend: l.friend }
          : {
            id: l.id, name: l.name, friend: l.friend, lat: l.lat, lon: l.lon, alt: l.alt ?? undefined, activity: l.activity || undefined,
            way: l.way || undefined, battery: l.battery ?? undefined, paused: false,
            skiing: l.updated_at >= t - SKIING_WINDOW_S, updatedAt: l.updated_at,
            seenAt: l.seen_at > l.updated_at ? l.seen_at : undefined,
            heading: l.heading || undefined, charging: l.charging ?? undefined, stillSince: l.still_since ?? undefined,
          })),
      };
    },
  };

  return { routes };
}
