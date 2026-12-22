// The 7 AM weather briefing: today's skiing hours compared with yesterday's, for people staying at a ski area.
//
// - Who: the phone notices arriving at and leaving a ski area by itself (its presence checks; nothing extra is asked
//   of its GPS) and says so here: PUT /api/stay while there, DELETE /api/stay on leaving. One stay per person, tied
//   to the phone that sent it, so an iPad at home never gets it.
// - Reliable or nothing: a phone that can see itself leave ("monitored": background location on) counts for 36 hours
//   after it was last seen there; one that can't, only if it was there the evening before (18:00 or later).
// - When: 7:00 to 7:59 in the ski area's own time zone (Open-Meteo knows it), once per person and day. No weather by
//   8:00: no briefing that day. The push expires after 3 hours, so a phone that was off doesn't get it at lunch.
// - What: Open-Meteo where most of the area's slopes and lifts are (areapoints.js; the phone's top station for an
//   area we have no map of), averaged over the skiing hours (9 to 16) of both days. Yesterday is a
//   weather-model estimate, not a station reading; whatever is missing is left out, never guessed.

import { allows } from './notifyprefs.js';

export const BRIEFING_SCHEMA = `
CREATE TABLE IF NOT EXISTS resort_stays (
  user_id text PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  token text NOT NULL,
  area text NOT NULL,
  area_name text NOT NULL,
  lat double precision NOT NULL,
  lon double precision NOT NULL,
  top_lat double precision NOT NULL,
  top_lon double precision NOT NULL,
  top_alt double precision,
  tz text NOT NULL,
  fahrenheit boolean NOT NULL DEFAULT false,
  monitored boolean NOT NULL DEFAULT false,
  seen_at double precision NOT NULL
);
CREATE TABLE IF NOT EXISTS briefings_sent (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  day text NOT NULL,
  sent_at double precision NOT NULL,
  PRIMARY KEY (user_id, day)
);
`;

export const BRIEFING_HOUR = 7;
export const MONITORED_S = 36 * 3600;
export const EVENING_HOUR = 18;
export const EXPIRES_S = 3 * 3600;
/** The hours compared, local time: from the first lifts to the last. */
export const SKI_FROM = 9;
export const SKI_TO = 16;

const finite = (v) => typeof v === 'number' && Number.isFinite(v);
const pad = (n) => String(n).padStart(2, '0');

/** Sunny, partly cloudy… from a WMO code (the apps' Sky). */
export function skyOf(code) {
  if (!finite(code)) return null;
  if (code === 0) return 'clear';
  if (code <= 2) return 'partly';
  if (code === 3) return 'cloudy';
  if (code === 45 || code === 48) return 'fog';
  if (code >= 51 && code <= 57) return 'drizzle';
  if ((code >= 61 && code <= 67) || (code >= 80 && code <= 82)) return 'rain';
  if ((code >= 71 && code <= 77) || code === 85 || code === 86) return 'snow';
  if (code >= 95) return 'storm';
  return 'cloudy';
}

/** The day's sky in one code: snow, rain or a storm when it lasts two hours or more, else what most hours are like. */
function dayCode(codes) {
  const count = (list) => {
    const n = new Map();
    for (const c of list) { const k = skyOf(c); n.set(k, { n: (n.get(k)?.n || 0) + 1, code: Math.max(n.get(k)?.code ?? 0, c) }); }
    // A tie goes to the worse weather (the higher code).
    return [...n.values()].sort((a, b) => b.n - a.n || b.code - a.code)[0]?.code ?? null;
  };
  const wet = codes.filter((c) => c >= 51);
  return count(wet.length >= 2 ? wet : codes);
}

/** One day's skiing hours from Open-Meteo's hourly lists, or null when they aren't all there. */
export function skiingHours(hourly, day) {
  const at = new Map((hourly?.time || []).map((t, i) => [t, i]));
  const pick = (name, from, to) => {
    const out = [];
    for (let h = from; h <= to; h++) out.push(hourly?.[name]?.[at.get(`${day}T${pad(h)}:00`)]);
    return out.every(finite) ? out : null;
  };
  const mean = (list) => (list ? Math.round((list.reduce((a, b) => a + b, 0) / list.length) * 10) / 10 : null);
  const codes = pick('weather_code', SKI_FROM, SKI_TO - 1);
  // Each value is the sunshine in the hour before it: 10:00 to 16:00 cover 9 to 16.
  const sun = pick('sunshine_duration', SKI_FROM + 1, SKI_TO);
  const out = {
    tempC: mean(pick('temperature_2m', SKI_FROM, SKI_TO)),
    feelsC: mean(pick('apparent_temperature', SKI_FROM, SKI_TO)),
    code: codes ? dayCode(codes) : null,
    sunH: sun ? Math.round((sun.reduce((a, b) => a + b, 0) / 3600) * 10) / 10 : null,
  };
  return Object.values(out).some((v) => v !== null) ? out : null;
}

/** { day, tz, utcOffsetS, today, yesterday } from an Open-Meteo answer; null without a forecast for today. */
export function compareDays(j) {
  const today = j?.current?.time?.slice(0, 10);
  if (!today || !j.hourly) return null;
  const before = new Date(Date.parse(`${today}T12:00:00Z`) - 86400e3).toISOString().slice(0, 10);
  const t = skiingHours(j.hourly, today);
  if (!t || t.tempC === null) return null;
  return { day: today, tz: j.timezone || null, utcOffsetS: finite(j.utc_offset_seconds) ? j.utc_offset_seconds : 0, today: t, yesterday: skiingHours(j.hourly, before) };
}

/** { day: '2026-12-22', hour: 7 } in a time zone at [t] (epoch s); null for a zone that doesn't exist. */
export function localTime(t, tz) {
  try {
    const p = Object.fromEntries(new Intl.DateTimeFormat('en-CA', {
      timeZone: tz, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit',
    }).formatToParts(new Date(t * 1000)).map((x) => [x.type, x.value]));
    return { day: `${p.year}-${p.month}-${p.day}`, hour: Number(p.hour) };
  } catch { return null; }
}

/** Is this stay solid enough to brief on, at [t]? */
export function reliable(stay, t) {
  if (stay.monitored) return t - stay.seen_at <= MONITORED_S;
  const seen = localTime(stay.seen_at, stay.tz); const today = localTime(t, stay.tz); const yesterday = localTime(t - 86400, stay.tz);
  if (!seen || !today) return false;
  return seen.day === today.day || (seen.day === yesterday.day && seen.hour >= EVENING_HOUR);
}

const EMOJI = { clear: '☀️', partly: '🌤️', cloudy: '☁️', fog: '🌫️', drizzle: '🌧️', rain: '🌧️', snow: '🌨️', storm: '⛈️' };
const SKY = {
  en: { clear: 'sunny', partly: 'partly cloudy', cloudy: 'overcast', fog: 'foggy', drizzle: 'drizzle', rain: 'rain', snow: 'snow', storm: 'thunderstorms' },
  ro: { clear: 'senin', partly: 'parțial noros', cloudy: 'înnorat', fog: 'ceață', drizzle: 'burniță', rain: 'ploaie', snow: 'ninsoare', storm: 'furtună' },
};

/**
 * The push. "Good morning, Madonna di Campiglio! ☀️" / "Warmer and sunnier than yesterday. Forecast: −3°C (+4°), feels
 * like −6°C (+5°), sunny (yesterday snow), 7 h of sun (+5 h)." Without yesterday: just the forecast.
 */
export function briefingText(c, areaName, lang, fahrenheit) {
  const ro = lang === 'ro'; const L = ro ? 'ro' : 'en';
  const deg = (v) => Math.round(fahrenheit ? v * 1.8 + 32 : v);
  const num = (v) => (v < 0 ? `−${Math.abs(v)}` : `${v}`);
  const diff = (v, unit) => (v === 0 ? (ro ? 'la fel' : 'same') : `${v > 0 ? '+' : '−'}${Math.abs(v)}${unit}`);
  const t = c.today; const y = c.yesterday || {};
  const both = (k) => t[k] !== null && t[k] !== undefined && y[k] !== null && y[k] !== undefined;
  const vs = (text) => (text === null ? '' : ` (${text})`);
  // Differences are between the numbers shown, so they always add up.
  const dTemp = both('tempC') ? deg(t.tempC) - deg(y.tempC) : null;
  const dFeels = both('feelsC') ? deg(t.feelsC) - deg(y.feelsC) : null;
  const dSun = both('sunH') ? Math.round(t.sunH) - Math.round(y.sunH) : null;
  const unit = fahrenheit ? '°F' : '°C';
  const parts = [`${num(deg(t.tempC))}${unit}${vs(dTemp === null ? null : diff(dTemp, '°'))}`];
  if (t.feelsC !== null) parts.push(`${ro ? 'se simt ca' : 'feels like'} ${num(deg(t.feelsC))}${unit}${vs(dFeels === null ? null : diff(dFeels, '°'))}`);
  const sky = skyOf(t.code); const was = skyOf(y.code);
  if (sky) parts.push(`${SKY[L][sky]}${vs(!was ? null : sky === was ? (ro ? 'la fel' : 'same') : `${ro ? 'ieri' : 'yesterday'} ${SKY[L][was]}`)}`);
  if (t.sunH !== null) parts.push(`${Math.round(t.sunH)} h ${ro ? 'de soare' : 'of sun'}${vs(dSun === null ? null : diff(dSun, ' h'))}`);

  const words = [];
  if (dTemp) words.push(dTemp > 0 ? (ro ? 'mai cald' : 'warmer') : (ro ? 'mai frig' : 'colder'));
  if (dSun) words.push(dSun > 0 ? (ro ? 'mai mult soare' : 'sunnier') : (ro ? 'mai mulți nori' : 'cloudier'));
  let head = '';
  if (words.length) {
    const s = words.join(ro ? ' și ' : ' and ');
    head = `${s[0].toUpperCase()}${s.slice(1)} ${ro ? 'decât ieri' : 'than yesterday'}. `;
  } else if (dTemp === 0 && dSun === 0) head = ro ? 'Cam ca ieri. ' : 'Much like yesterday. ';
  return {
    title: `${ro ? 'Bună dimineața' : 'Good morning'}, ${areaName}!${sky ? ` ${EMOJI[sky]}` : ''}`,
    body: `${head}${ro ? 'Prognoza' : 'Forecast'}: ${parts.join(', ')}.`,
  };
}

export function briefingRoutes({ q, HttpError, readJson, str, now, push, weather, areaPoints = async () => null, log = console }) {
  const place = (lat, lon) => (finite(lat) && finite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180);

  const routes = {
    /**
     * I'm staying at this ski area: { token, area, areaName, lat, lon, top?: { lat, lon, alt }, tz, fahrenheit?,
     * monitored?, seenAt? }. token: this phone's push token. lat/lon: the ski area's middle, never my own place.
     */
    'PUT /api/stay': async (req, me) => {
      const b = await readJson(req, 4096);
      const token = str(b.token, 400); const area = str(b.area, 80); const name = str(b.areaName, 80); const tz = str(b.tz, 60);
      if (!token || !area || !name || !place(b.lat, b.lon) || !tz || !localTime(0, tz)) throw new HttpError(400, 'bad_stay');
      const top = b.top && place(b.top.lat, b.top.lon) ? b.top : { lat: b.lat, lon: b.lon };
      const alt = finite(top.alt) && top.alt > -500 && top.alt < 9000 ? top.alt : null;
      const t = now();
      const seen = finite(b.seenAt) ? Math.min(b.seenAt, t) : t;
      await q(`INSERT INTO resort_stays (user_id, token, area, area_name, lat, lon, top_lat, top_lon, top_alt, tz, fahrenheit, monitored, seen_at)
               VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13)
               ON CONFLICT (user_id) DO UPDATE SET token = EXCLUDED.token, area = EXCLUDED.area, area_name = EXCLUDED.area_name,
                 lat = EXCLUDED.lat, lon = EXCLUDED.lon, top_lat = EXCLUDED.top_lat, top_lon = EXCLUDED.top_lon, top_alt = EXCLUDED.top_alt,
                 tz = EXCLUDED.tz, fahrenheit = EXCLUDED.fahrenheit, monitored = EXCLUDED.monitored, seen_at = EXCLUDED.seen_at
               WHERE resort_stays.seen_at <= EXCLUDED.seen_at`,
        [me, token, area, name, b.lat, b.lon, top.lat, top.lon, alt, tz, b.fahrenheit === true, b.monitored === true, seen]);
      return { ok: true };
    },

    /** Left (or briefings turned off): { token }. Another phone's stay is left alone. */
    'DELETE /api/stay': async (req, me) => {
      const b = await readJson(req, 4096);
      await q('DELETE FROM resort_stays WHERE user_id = $1 AND token = $2', [me, str(b.token, 400) || '']);
      return { ok: true };
    },
  };

  let running = false;
  /** Every minute: whoever's ski area has just reached 7:00. */
  async function flush(t = now()) {
    if (running) return { sent: 0 };
    running = true;
    try { return await run(t); } finally { running = false; }
  }

  async function run(t) {
    let sent = 0;
    const stays = (await q(
      `SELECT s.*, p.platform, p.env, p.lang FROM resort_stays s JOIN push_tokens p ON p.token = s.token AND p.user_id = s.user_id
        WHERE s.seen_at > $1 AND s.user_id NOT LIKE 'review:%' AND ${allows('briefing', 's.user_id')}`, [t - MONITORED_S])).rows;
    for (const s of stays) {
      try {
        if (localTime(t, s.tz)?.hour !== BRIEFING_HOUR) continue;
        const day = localTime(t, s.tz).day;
        if (!reliable(s, t)) continue;
        if ((await q('SELECT 1 FROM briefings_sent WHERE user_id = $1 AND day = $2', [s.user_id, day])).rowCount) continue;
        const known = await areaPoints({ id: s.area }).catch(() => null);
        const w = await weather(known?.mid || { lat: s.top_lat, lon: s.top_lon, alt: s.top_alt ?? undefined });
        const c = w?.compare;
        // The phone's clock can be in another zone than the ski area: the area's own counts.
        if (c?.tz && c.tz !== s.tz && localTime(t, c.tz)) {
          await q('UPDATE resort_stays SET tz = $2 WHERE user_id = $1', [s.user_id, c.tz]);
          if (localTime(t, c.tz).hour !== BRIEFING_HOUR) continue;
        }
        // No weather, or an old copy from yesterday: try again next minute, until 8:00.
        if (!c || c.day !== localTime(t, c.tz || s.tz).day) continue;
        const claimed = await q('INSERT INTO briefings_sent (user_id, day, sent_at) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING RETURNING day', [s.user_id, c.day, t]);
        if (!claimed.rowCount) continue;
        const out = await push.send([{ token: s.token, platform: s.platform, env: s.env, lang: s.lang }], {
          ...briefingText(c, s.area_name, s.lang || 'en', s.fahrenheit), ttlS: EXPIRES_S,
          data: { kind: 'briefing', area: s.area, areaName: s.area_name, lat: String(s.lat), lon: String(s.lon), day: c.day },
        });
        sent += out.sent;
        if (out.gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [out.gone]);
        log.log(`briefing: ${s.area} ${c.day} sent=${out.sent} compared=${!!c.yesterday}`);
      } catch (e) { log.error('briefing', s.area, e.message); }
    }
    return { sent };
  }

  /** Stays nobody confirmed for two days, and old "sent" marks. */
  async function purge(t = now()) {
    await q('DELETE FROM resort_stays WHERE seen_at < $1', [t - 2 * 86400]);
    await q('DELETE FROM briefings_sent WHERE sent_at < $1', [t - 14 * 86400]);
  }

  return { routes, flush, purge };
}
