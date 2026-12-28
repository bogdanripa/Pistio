// What a ski area's phones send and ask for: its map, lift waits, and the apps' diagnostic logs.

import { areaIds, liveArea } from './areaids.js';
import { areaCache } from './areacache.js';
import { openRidden } from './community.js';
import { HttpError, RAW, clientIp, now, readJson, sendRaw, str } from './http.js';
import { validBox } from './overpass.js';
import { HISTORY_DAYS, TYPICAL_RIDE_SAMPLES, cleanLogs, cleanSamples, liftRides, liveWaits, plausibleRide, todayForecast, typicalWaits } from './telemetry.js';
import { isSandbox } from './testaccounts.js';

export function areaDataRoutes({ q, auth, maps, overpass, live, areaLimit, areaFetchLimit, areaFetchTotal, queueLimit, logLimit, logBudget, anonLogBudget, onLog = [] }) {
  // GET /api/queues: live waits, usual ones and today's forecast at a ski area.
  const queues = areaCache(async (area) => {
    const t = now();
    const r = await q('SELECT lift_id, wait_s, measured_at, ride_s, slot, day_type FROM queue_samples WHERE area = ANY($1) AND measured_at > $2',
      [areaIds(area), t - HISTORY_DAYS * 86400]);
    return { now: t, lifts: liveWaits(r.rows, t), rides: liftRides(r.rows, t), typical: typicalWaits(r.rows, t),
      today: todayForecast(r.rows, t) };
  });

  const routes = {
    /**
     * A ski area's map data: { id, name, bbox: [minLat, minLon, maxLat, maxLon], query? } -> the raw
     * Overpass JSON the apps would get from a public mirror. The query is built here from bbox (the
     * client's is ignored), cached 7 days, then served stale while it refreshes. Catalog areas come from the
     * published files (maps.js), which newer apps read directly.
     */
    'POST /api/area': async (req, _me, _params, res) => {
      const b = await readJson(req);
      const box = validBox(b.bbox);
      if (!box) throw new HttpError(400, 'bad_bbox');
      const ip = clientIp(req);
      if (!areaLimit(ip)) throw new HttpError(429, 'slow_down');
      try {
        const file = await maps?.get(box);
        if (file) { sendRaw(req, res, file, { 'x-pistio-cache': 'file' }); return RAW; }
        if (overpass.has && !(await overpass.has(box))) {
          if (!areaFetchLimit(ip) || !areaFetchTotal('all')) throw new HttpError(429, 'slow_down');
          setImmediate(() => overpass.prune().catch((e) => console.error('area cleanup', e.message)));
        }
        const { body, cache } = await overpass.area(box);
        sendRaw(req, res, body, { 'x-pistio-cache': cache });
        return RAW;
      } catch (e) {
        if (e instanceof HttpError) throw e;
        console.error('area', str(b.id, 80), e.message);
        throw new HttpError(502, 'overpass_unavailable');
      }
    },

    /** Lift waits my phone measured from my track: {area, samples: [{liftId, wait, measuredAt}]}. */
    'POST /api/queues': async (req, me) => {
      if (!queueLimit(me)) throw new HttpError(429, 'slow_down');
      const { area, samples } = cleanSamples(await readJson(req), now());
      if (!area) throw new HttpError(400, 'no_area');
      // Store reviewers and test accounts never feed the waits real skiers see.
      if (!samples.length || isSandbox(me)) return { ok: true, stored: 0 };
      // The crowd's usual ride per lift, to judge rides sent without the lift's length (apps before build 12).
      const t = now();
      const hist = await q('SELECT lift_id, ride_s, measured_at FROM queue_samples WHERE area = ANY($1) AND lift_id = ANY($2) AND ride_s IS NOT NULL AND measured_at > $3',
        [areaIds(area), [...new Set(samples.map((x) => x.liftId))], t - HISTORY_DAYS * 86400]);
      const typical = liftRides(hist.rows, t, TYPICAL_RIDE_SAMPLES);
      let stored = 0, longer = 0;
      for (const x of samples) {
        const ride = plausibleRide(x.ride, x.liftLength, typical[x.liftId]);
        // Each measurement once: older apps send it again on every launch. The first copy stays; a re-send only
        // brings a longer plausible ride (the first was sent mid-ride).
        const r = await q(`INSERT INTO queue_samples (area, lift_id, wait_s, measured_at, user_id, ride_s, slot, day_type)
          VALUES ($1, $2, $3, $4, $5, $6, $7, $8) ON CONFLICT DO NOTHING`,
          [area, x.liftId, x.wait, x.measuredAt, me, ride, x.slot, x.dayType]);
        if (r.rowCount) stored++;
        else if (ride != null) {
          const u = await q('UPDATE queue_samples SET ride_s = $4 WHERE user_id = $1 AND lift_id = $2 AND measured_at = $3 AND (ride_s IS NULL OR ride_s < $4)',
            [me, x.liftId, x.measuredAt, ride]);
          longer += u.rowCount;
        }
      }
      if (stored || longer) queues.forget(liveArea(area));
      await openRidden(q, area, me, samples);
      await live.ridden(area, samples);
      return { ok: true, stored };
    },

    /**
     * At a ski area: live waits (last half hour), usual waits by time of day, median ride times per lift, and
     * today: how busy today is against usual (factor, per lift too) and the usual waits × that for the rest of today.
     * The same for everyone there, so it's worked out once a minute per area, and again when a new wait comes in.
     */
    'GET /api/queues': async (req) => {
      const area = str(new URL(req.url, 'http://x').searchParams.get('area'), 80);
      if (!area) throw new HttpError(400, 'no_area');
      return { area, ...await queues.get(liveArea(area)) };
    },

    /**
     * Diagnostic logs from the apps, in batches. Works before sign-in too (the token is optional);
     * rate-limited per account (or address) and capped in size.
     */
    'POST /api/logs': async (req) => {
      let me = null;
      if ((req.headers.authorization || '').startsWith('Bearer ')) me = await auth(req).catch(() => null);
      // Without an account the limit goes by address: the device id is whatever the phone says it is.
      if (!logLimit(me || `ip:${clientIp(req)}`)) throw new HttpError(429, 'slow_down');
      const events = cleanLogs(await readJson(req, 256 * 1024), now());
      const bytes = events.reduce((n, e) => n + 200 + (e.data?.length || 0), 0);
      if (!(me ? logBudget(me, bytes) : anonLogBudget('all', bytes))) throw new HttpError(429, 'slow_down');
      let stored = 0;
      for (const e of events) {
        // An event this device already sent (same id) is skipped: the apps may resend after a lost reply.
        const r = await q(
          `INSERT INTO logs (ts, user_id, device_id, platform, app_version, build, level, category, event, area, data, event_id)
           VALUES (to_timestamp($1), $2, $3, $4, $5, $6, $7, $8, $9, $10, $11::jsonb, $12)
           ON CONFLICT (device_id, event_id) WHERE event_id IS NOT NULL DO NOTHING RETURNING id`,
          [e.ts, me, e.device, e.platform, e.appVersion, e.build, e.level, e.category, e.event, e.area, e.data, e.id]);
        stored += r.rowCount ?? 0;
        if (r.rowCount) for (const tell of onLog) tell(me, e, r.rows[0].id);
      }
      return { ok: true, stored, received: events.length };
    },
  };

  return { routes };
}
