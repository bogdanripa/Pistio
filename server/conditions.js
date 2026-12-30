// Conditions at a ski area: the "Conditions" line on the Ski tab and the resort page (Explore too).
//
// - Weather from Open-Meteo at three points of the area, each at its own elevation: the middle of the skiing (where
//   most slopes and lifts are), the highest lift station and the lowest (areapoints.js). Areas we have no map of use
//   the stations the phone names from its own. Plus 7 days of forecast. Cached per point, so a busy resort makes
//   one weather call every 20 minutes, whatever the number of phones.
// - Skier reports, Waze style ("sunny", "fog", "icy"...): only from someone who is at the ski area right now
//   (their last position, sent while recording, is fresh and close). Shown for 3 hours.
// - Webcams near the area: official or public feeds, suggested by users (moderated by email/WhatsApp: they show once approved) and
//   reported when broken, in the wrong place or private; 3 people saying "broken" within a week hide one.
// - Pistio skiers today: a count, never names (friends at home see nothing about friends on the slopes).
// Keyed by position, not area id, so any ski area works (catalog, presets, or "area near you").
import { isSandbox } from './testaccounts.js';

import { compareDays, skiingHours } from './briefing.js';

export const CONDITIONS_SCHEMA = `
CREATE TABLE IF NOT EXISTS condition_reports (
  id bigserial PRIMARY KEY,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  lat double precision NOT NULL,
  lon double precision NOT NULL,
  alt double precision,
  kind text NOT NULL,
  at double precision NOT NULL
);
CREATE INDEX IF NOT EXISTS condition_reports_at ON condition_reports (at);
CREATE TABLE IF NOT EXISTS webcams (
  id bigserial PRIMARY KEY,
  name text NOT NULL,
  lat double precision NOT NULL,
  lon double precision NOT NULL,
  alt double precision,
  image_url text,
  page_url text,
  source text,
  status text NOT NULL DEFAULT 'pending',
  added_by text,
  created_at double precision NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS webcams_page ON webcams (coalesce(image_url, ''), coalesce(page_url, ''));
CREATE TABLE IF NOT EXISTS webcam_reports (
  webcam_id bigint NOT NULL REFERENCES webcams(id) ON DELETE CASCADE,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  reason text NOT NULL,
  at double precision NOT NULL,
  PRIMARY KEY (webcam_id, user_id, reason)
);
`;

export const REPORT_KINDS = ['sunny', 'cloudy', 'fog', 'snowing', 'raining', 'windy', 'icy', 'powder', 'slushy', 'hard_packed'];
export const WEBCAM_REASONS = ['broken', 'wrong_place', 'private', 'other'];
export const REPORT_TTL_S = 3 * 3600;
export const REPORT_EVERY_S = 20 * 60;
export const HERE_S = 30 * 60;
/** How far someone can have skied from a report that waited for a signal. */
const SAME_DAY_M = 20000;
/** Default radius of a ski area around its middle; the phone sends its own (from the area's outline) as r. */
export const NEAR_M = 6000;
/** A small area's camera often stands just outside its lifts and slopes (the car park, the village): look this far at least. */
const CAMS_NEAR_M = 2500;
export const HIDE_AFTER_BROKEN = 3;
const WEATHER_TTL_MS = 20 * 60 * 1000;
/** The web pages of all resorts ask around the clock, and Open-Meteo gives us 10,000 calls a day: an hour is new enough there. */
const PAGE_WEATHER_TTL_MS = 60 * 60 * 1000;
/** Open-Meteo refuses (429) many calls at once, as after a restart. So a few at a time, and a minute's rest after a refusal. */
const WEATHER_AT_ONCE = 3, WEATHER_REST_MS = 60 * 1000;

const rad = (d) => (d * Math.PI) / 180;
export function distanceM(a, b) {
  const x = rad(b.lon - a.lon) * Math.cos(rad((a.lat + b.lat) / 2));
  const y = rad(b.lat - a.lat);
  return Math.sqrt(x * x + y * y) * 6371000;
}
/** Degrees boxes for an index-friendly prefilter around a point. */
const box = (p, m) => {
  const dLat = m / 111320; const dLon = m / (111320 * Math.max(0.2, Math.cos(rad(p.lat))));
  return [p.lat - dLat, p.lat + dLat, p.lon - dLon, p.lon + dLon];
};

/** Open-Meteo at one point and elevation: now + 7 days, and today's skiing hours next to yesterday's (compare). */
export async function openMeteoPoint({ lat, lon, alt }, fetchImpl = fetch) {
  const u = new URL('https://api.open-meteo.com/v1/forecast');
  u.search = new URLSearchParams({
    latitude: lat.toFixed(4), longitude: lon.toFixed(4),
    current: 'temperature_2m,weather_code,wind_speed_10m',
    daily: 'weather_code,temperature_2m_max,temperature_2m_min,snowfall_sum,wind_speed_10m_max',
    hourly: 'temperature_2m,apparent_temperature,weather_code,sunshine_duration',
    past_days: '1', forecast_days: '7', timezone: 'auto',
    ...(Number.isFinite(alt) ? { elevation: String(Math.round(alt)) } : {}),
  }).toString();
  const r = await fetchImpl(u, { signal: AbortSignal.timeout(10000) });
  if (!r.ok) throw new Error(`open-meteo ${r.status}`);
  const j = await r.json();
  const c = j.current || {}; const d = j.daily || {};
  const r1 = (v) => (Number.isFinite(v) ? Math.round(v * 10) / 10 : null);
  // past_days: the daily lists start with yesterday; the forecast starts today.
  const from = Math.max(0, (d.time || []).indexOf(c.time?.slice(0, 10)));
  return {
    alt: Number.isFinite(alt) ? Math.round(alt) : (Number.isFinite(j.elevation) ? Math.round(j.elevation) : null),
    tempC: r1(c.temperature_2m), code: Number.isFinite(c.weather_code) ? c.weather_code : null, windKmh: r1(c.wind_speed_10m),
    days: (d.time || []).map((day, i) => ({ day, ski: skiingHours(j.hourly, day), i })).map(({ day, ski, i }) => ({
      // The sky and the hours of sun while people ski. Open-Meteo's own code for a day is its worst hour, 3 AM included:
      // only when hours are missing.
      day, code: ski?.code ?? d.weather_code?.[i] ?? null, sunH: ski?.sunH ?? null, hiC: r1(d.temperature_2m_max?.[i]), loC: r1(d.temperature_2m_min?.[i]),
      snowCm: r1(d.snowfall_sum?.[i]), windKmh: r1(d.wind_speed_10m_max?.[i]),
    })).slice(from),
    compare: compareDays(j),
  };
}

export function conditionsRoutes({ q, HttpError, readJson, str, now, weatherAt = openMeteoPoint, areaPoints = async () => null, notifyAdmin = async () => {}, adminKey, resorts = { near: () => null }, log = console }) {
  const cache = new Map(), asking = new Map(), queue = [];
  let busy = 0, restUntil = 0;
  /** Runs [work] when fewer than WEATHER_AT_ONCE others run. */
  async function inTurn(work) {
    if (busy >= WEATHER_AT_ONCE) await new Promise((go) => { queue.push(go); }); else busy++;
    // Whoever is done hands its place to the next one.
    try { return await work(); } finally { const next = queue.shift(); if (next) next(); else busy--; }
  }
  async function weather(p, ttl = WEATHER_TTL_MS) {
    const key = `${p.lat.toFixed(3)},${p.lon.toFixed(3)},${Number.isFinite(p.alt) ? Math.round(p.alt / 25) * 25 : ''}`;
    const hit = cache.get(key);
    if (hit && Date.now() - hit.at < ttl) return hit.value;
    if (asking.has(key)) return asking.get(key);
    const answer = inTurn(async () => {
      if (Date.now() < restUntil) return hit?.value ?? null;
      try {
        const value = { ...await weatherAt(p), at: now() };
        if (cache.size > 2000) cache.clear();
        cache.set(key, { at: Date.now(), value });
        return value;
      } catch (e) {
        if (/\b429\b/.test(e.message)) restUntil = Date.now() + WEATHER_REST_MS;
        log.error('weather', e.message);
        return hit?.value ?? null; // stale beats nothing
      }
    }).finally(() => asking.delete(key));
    asking.set(key, answer);
    return answer;
  }

  const point = (lat, lon, alt) => {
    const la = Number(lat); const lo = Number(lon); const al = alt === undefined || alt === null || alt === '' ? NaN : Number(alt);
    if (!Number.isFinite(la) || !Number.isFinite(lo) || Math.abs(la) > 90 || Math.abs(lo) > 180) return null;
    return { lat: la, lon: lo, alt: Number.isFinite(al) && al > -500 && al < 9000 ? al : undefined };
  };

  async function reports(center, t, near) {
    const [a, b, c, d] = box(center, near);
    const rows = (await q(`SELECT kind, lat, lon, alt, at FROM condition_reports WHERE at > $1 AND lat BETWEEN $2 AND $3 AND lon BETWEEN $4 AND $5 ORDER BY at DESC`,
      [t - REPORT_TTL_S, a, b, c, d])).rows.filter((r) => distanceM(center, r) <= near);
    const counts = {};
    for (const r of rows) counts[r.kind] = (counts[r.kind] || 0) + 1;
    return { count: rows.length, lastAt: rows[0]?.at ?? null, kinds: Object.entries(counts).sort((x, y) => y[1] - x[1]).map(([kind, n]) => ({ kind, n })) };
  }

  async function webcams(center, me, near) {
    const [a, b, c, d] = box(center, near);
    return (await q(`SELECT id, name, lat, lon, alt, image_url, page_url, source, status, added_by FROM webcams
                      WHERE lat BETWEEN $1 AND $2 AND lon BETWEEN $3 AND $4 AND (status = 'live' OR (status = 'pending' AND added_by = $5))
                      ORDER BY alt DESC NULLS LAST, id`, [a, b, c, d, me])).rows
      .filter((w) => distanceM(center, w) <= near)
      .map((w) => ({ id: String(w.id), name: w.name, lat: w.lat, lon: w.lon, alt: w.alt ?? undefined, imageUrl: w.image_url || undefined,
        pageUrl: w.page_url || undefined, source: w.source || undefined, pending: w.status === 'pending' || undefined }));
  }

  async function skiersToday(center, t, near) {
    const today = new Date(t * 1000).toISOString().slice(0, 10);
    const [a, b, c, d] = box(center, near);
    const r = await q(`SELECT DISTINCT user_id, lat, lon FROM ski_visits WHERE day = $1 AND lat BETWEEN $2 AND $3 AND lon BETWEEN $4 AND $5`, [today, a, b, c, d]);
    return new Set(r.rows.filter((v) => distanceM(center, v) <= near).map((v) => v.user_id)).size;
  }

  const cleanUrl = (v) => {
    const s = str(v, 500);
    if (!s) return null;
    try { const u = new URL(s); return u.protocol === 'https:' ? u.toString() : null; } catch { return null; }
  };

  /** A decision about a webcam: live | hidden | pending. Its reports have been dealt with then. */
  async function setWebcam(id, status) {
    if (!['live', 'hidden', 'pending'].includes(status) || !/^\d{1,18}$/.test(id)) throw new HttpError(400, 'bad_status');
    const r = await q('UPDATE webcams SET status = $2 WHERE id = $1', [id, status]);
    if (!r.rowCount) throw new HttpError(404, 'not_found');
    if (status !== 'pending') await q('DELETE FROM webcam_reports WHERE webcam_id = $1', [id]);
    return { ok: true };
  }

  /** The page at /admin/webcams/ (staff.js). */
  const staff = {
    list: async () => ({ webcams: (await q(`SELECT w.id::text AS id, w.name, w.lat, w.lon, w.image_url AS "imageUrl", w.page_url AS "pageUrl", w.status, w.created_at AS at,
          w.added_by IS NOT NULL AS suggested, (SELECT json_object_agg(reason, n) FROM (SELECT reason, count(*)::int AS n FROM webcam_reports r WHERE r.webcam_id = w.id GROUP BY reason) x) AS reports
        FROM webcams w ORDER BY w.created_at DESC, w.name`)).rows.map(({ lat, lon, ...w }) => ({ ...w, reports: w.reports || {}, resort: resorts.near(lat, lon) })) }),
    decide: async (b) => setWebcam(String(b.id), b.status),
    waiting: async () => (await q(`SELECT count(*)::int AS n FROM webcams w WHERE status = 'pending' OR EXISTS (SELECT 1 FROM webcam_reports r WHERE r.webcam_id = w.id)`)).rows[0].n,
  };

  const brief = (w) => (w ? { alt: w.alt, tempC: w.tempC, code: w.code, windKmh: w.windKmh, snowCm: w.days?.[0]?.snowCm ?? null } : null);

  /** Weather and webcams of the catalog area [id] in [box], for its web page (resortpages.js). The weather's age is that of its oldest point. */
  async function forPage(id, [s, w, n, e]) {
    const center = { lat: (s + n) / 2, lon: (w + e) / 2 }, near = Math.max(1000, Math.min(20000, distanceM(center, { lat: n, lon: e })));
    const known = await areaPoints({ id, center, r: near }).catch(() => null);
    const [top, mid, base] = await Promise.all([weather(known?.top || center, PAGE_WEATHER_TTL_MS), known ? weather(known.mid, PAGE_WEATHER_TTL_MS) : null, known && known.top.alt - known.base.alt >= 150 ? weather(known.base, PAGE_WEATHER_TTL_MS) : null]);
    const main = mid || top;
    return {
      weather: main ? { at: Math.min(...[top, mid, base].filter(Boolean).map((x) => x.at)), top: brief(top), mid: brief(mid), base: brief(base), days: main.days || [] } : null,
      webcams: (await webcams(center, null, Math.max(near, CAMS_NEAR_M))).map(({ name, alt, pageUrl, imageUrl, source }) => ({ name, alt, url: pageUrl || imageUrl, source: source === 'user' ? undefined : source })),
    };
  }

  const routes = {
    /**
     * GET /api/conditions?lat=&lon=&top=lat,lon,alt&base=lat,lon,alt&area=id -> { mid?, top, base, forecast, reports, webcams, skiersToday }.
     * lat/lon: the ski area (its middle); r: its radius in metres (from its outline, 1-20 km, default 6 km).
     * top/base: the phone's reference points from its map (optional), for areas we don't know the stations of.
     * area: the catalog id. Apps that send it (build 40 on) get mid, and the forecast there. Older ones call the
     * forecast's height the top's, so theirs stays at the top.
     */
    'GET /api/conditions': async (req, me) => {
      const s = new URL(req.url, 'http://x').searchParams;
      const center = point(s.get('lat'), s.get('lon'));
      if (!center) throw new HttpError(400, 'bad_location');
      const parse = (v) => { if (!v) return null; const [la, lo, al] = v.split(','); return point(la, lo, al); };
      const r = s.get('r') ? Number(s.get('r')) : NaN;
      const near = Number.isFinite(r) ? Math.max(1000, Math.min(20000, r)) : NEAR_M;
      const t = now();
      const id = str(s.get('area'), 80); const sent = parse(s.get('top'));
      const known = await areaPoints({ id, center, r, top: sent }).catch((e) => { log.error('area points', e.message); return null; });
      const topP = known?.top || sent || center;
      // A base close to the top says nothing new.
      const baseP = known ? (known.top.alt - known.base.alt >= 150 ? known.base : null) : parse(s.get('base'));
      const [top, base, mid] = await Promise.all([weather(topP), baseP ? weather(baseP) : null, known ? weather(known.mid) : null]);
      const main = mid || top;
      return {
        mid: id && mid ? brief(mid) : undefined, top: brief(top), base: brief(base), forecast: (id ? main : top)?.days || [],
        // Today's skiing hours next to yesterday's, where the 7 AM briefing takes them (this is it in full).
        compare: main?.compare ? { ...main.compare, alt: main.alt } : undefined,
        reports: await reports(center, t, near), webcams: await webcams(center, me, Math.max(near, CAMS_NEAR_M)), skiersToday: await skiersToday(center, t, near),
      };
    },

    /**
     * "How is it?" { kind, lat?, lon?, alt?, at? }: only from someone skiing here now, by the position we have of them.
     * A report can wait for a signal, so it says where and when it was made; that counts only near that position, on the
     * same ski day. Older apps send just the kind.
     */
    'POST /api/conditions/reports': async (req, me) => {
      const b = await readJson(req);
      if (!REPORT_KINDS.includes(b.kind)) throw new HttpError(400, 'bad_kind');
      // Store reviewers and test accounts: thanks, and nothing real skiers would see.
      if (isSandbox(me)) return { ok: true };
      const t = now();
      const loc = (await q('SELECT lat, lon, alt, updated_at, paused, day_start FROM locations WHERE user_id = $1', [me])).rows[0];
      if (!loc || loc.paused || loc.day_start === null || loc.updated_at < t - HERE_S || (loc.lat === 0 && loc.lon === 0)) throw new HttpError(403, 'not_on_the_slopes');
      let from = { lat: loc.lat, lon: loc.lon, alt: loc.alt }; let at = t;
      if (b.at !== undefined) {
        const p = point(b.lat, b.lon, b.alt); at = Math.min(Number(b.at), t);
        if (!p || !Number.isFinite(at)) throw new HttpError(400, 'bad_place');
        if (at < Math.max(loc.day_start, t - REPORT_TTL_S) || distanceM(p, loc) > SAME_DAY_M) throw new HttpError(403, 'not_on_the_slopes');
        from = { ...p, alt: p.alt ?? null };
      }
      const recent = (await q('SELECT 1 FROM condition_reports WHERE user_id = $1 AND kind = $2 AND at > $3 AND at < $4', [me, b.kind, at - REPORT_EVERY_S, at + REPORT_EVERY_S])).rowCount;
      if (!recent) await q('INSERT INTO condition_reports (user_id, lat, lon, alt, kind, at) VALUES ($1, $2, $3, $4, $5, $6)', [me, from.lat, from.lon, from.alt, b.kind, at]);
      return { ok: true };
    },

    /** Suggest a webcam: { name, lat, lon, alt?, imageUrl?, pageUrl? } (https). Shows to me at once, to others once approved. */
    'POST /api/webcams': async (req, me) => {
      const b = await readJson(req);
      const p = point(b.lat, b.lon, b.alt);
      const name = str(b.name, 60); const imageUrl = cleanUrl(b.imageUrl); const pageUrl = cleanUrl(b.pageUrl);
      if (!p || !name || (!imageUrl && !pageUrl)) throw new HttpError(400, 'bad_webcam');
      if (isSandbox(me)) return { ok: true, id: null };
      const mine = (await q(`SELECT count(*)::int AS n FROM webcams WHERE added_by = $1 AND status = 'pending'`, [me])).rows[0].n;
      if (mine >= 10) throw new HttpError(429, 'slow_down');
      const r = await q(`INSERT INTO webcams (name, lat, lon, alt, image_url, page_url, source, status, added_by, created_at)
                         VALUES ($1, $2, $3, $4, $5, $6, 'user', 'pending', $7, $8) ON CONFLICT DO NOTHING RETURNING id`,
        [name, p.lat, p.lon, p.alt ?? null, imageUrl, pageUrl, me, now()]);
      if (r.rowCount) notifyAdmin(`New Pistio webcam to review (#${r.rows[0].id}): ${name}\n${imageUrl || ''}\n${pageUrl || ''}\nLook at it and decide: https://pistioapp.com/admin/webcams/`).catch(() => {});
      return { ok: true, id: r.rowCount ? String(r.rows[0].id) : null };
    },

    /** Report a webcam: { reason: broken | wrong_place | private | other }. Enough "broken" hides it. */
    'POST /api/webcams/:id/report': async (req, me, params) => {
      const b = await readJson(req);
      if (!WEBCAM_REASONS.includes(b.reason) || !/^\d+$/.test(params.id)) throw new HttpError(400, 'bad_report');
      const t = now();
      const w = (await q('SELECT id, name, status FROM webcams WHERE id = $1', [params.id])).rows[0];
      if (!w) throw new HttpError(404, 'not_found');
      if (isSandbox(me)) return { ok: true };
      await q(`INSERT INTO webcam_reports (webcam_id, user_id, reason, at) VALUES ($1, $2, $3, $4)
               ON CONFLICT (webcam_id, user_id, reason) DO UPDATE SET at = EXCLUDED.at`, [w.id, me, b.reason, t]);
      const broken = (await q(`SELECT count(*)::int AS n FROM webcam_reports WHERE webcam_id = $1 AND reason = 'broken' AND at > $2`, [w.id, t - 7 * 86400])).rows[0].n;
      if (w.status === 'live' && broken >= HIDE_AFTER_BROKEN) await q(`UPDATE webcams SET status = 'hidden' WHERE id = $1`, [w.id]);
      if (b.reason !== 'broken') notifyAdmin(`Pistio webcam #${w.id} (${w.name}) reported: ${b.reason}\nhttps://pistioapp.com/admin/webcams/`).catch(() => {});
      return { ok: true };
    },

    /** The same decision with the server's admin key (Bearer): { status: live | hidden | pending }. */
    'PUT /api/webcams/:id': async (req, _me, params) => {
      if (!adminKey || req.headers.authorization !== `Bearer ${adminKey}`) throw new HttpError(401, 'no_admin_key');
      return setWebcam(params.id, (await readJson(req)).status);
    },
  };

  /** Seeds (official/public feeds): once each. Name and place follow the list; live or hidden stays a moderator's choice. */
  async function seed(list) {
    for (const w of list) {
      await q(`INSERT INTO webcams (name, lat, lon, alt, image_url, page_url, source, status, created_at)
               VALUES ($1, $2, $3, $4, $5, $6, $7, 'live', $8)
               ON CONFLICT ((coalesce(image_url, '')), (coalesce(page_url, ''))) DO UPDATE
               SET name = EXCLUDED.name, lat = EXCLUDED.lat, lon = EXCLUDED.lon, alt = EXCLUDED.alt, source = EXCLUDED.source WHERE webcams.added_by IS NULL`,
        [w.name, w.lat, w.lon, w.alt ?? null, w.imageUrl ?? null, w.pageUrl ?? null, w.source, now()]);
    }
  }

  /** Seeds whose page lost its camera: hidden (a skier's own suggestion is left to the moderator). */
  async function retire(pages) {
    await q(`UPDATE webcams SET status = 'hidden' WHERE page_url = ANY($1) AND added_by IS NULL AND status <> 'hidden'`, [pages]);
  }

  async function purge(t = now()) {
    await q('DELETE FROM condition_reports WHERE at < $1', [t - 7 * 86400]);
  }

  return { routes, staff, seed, retire, purge, weather, forPage };
}
