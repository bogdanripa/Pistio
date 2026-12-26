// The 7 AM weather briefing: against a real Postgres (TEST_DATABASE_URL), with a made-up clock and weather.
import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { briefingText, compareDays, localTime, reliable, skiingHours } from '../briefing.js';
import { openMeteoPoint } from '../conditions.js';
import { createPush } from '../push.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, app;
const pushes = [], asked = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens: tokens.map((t) => t.token), msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name: name || 'Skier', email: null }; };

const TODAY = { tempC: -3, feelsC: -6, code: 0, sunH: 7 };
const YESTERDAY = { tempC: -7, feelsC: -11, code: 73, sunH: 2 };
/** 2026-12-22 at hh:mm in Rome (UTC+1). */
const rome = (h, m = 0, day = 22) => Date.UTC(2026, 11, day, h - 1, m) / 1000;
let compare = null;

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  app = createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 },
    conditionsOptions: { weatherAt: async (p) => ({ alt: p.alt ?? null, tempC: -4, code: 0, windKmh: 5, days: [], compare }) },
    briefingTiming: { sweepMs: 0, log: { log: () => {}, error: () => {} }, now: () => rome(12),
      areaPoints: async ({ id }) => (id === 'ska-x' ? { mid: { lat: 45.36, lon: 25.49, alt: 1900 } } : null),
      weather: async (p) => asked.push(p) && (compare ? { alt: p.alt ?? null, compare } : null) },
  });
  server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });
beforeEach(async () => {
  pushes.length = 0;
  compare = { day: '2026-12-22', tz: 'Europe/Rome', utcOffsetS: 3600, today: TODAY, yesterday: YESTERDAY };
  await pool.query('DELETE FROM resort_stays'); await pool.query('DELETE FROM briefings_sent');
});

async function call(method, path, token, body) {
  const r = await fetch(base + path, {
    method, headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
async function skier(sub, tok = `tok-${sub}`, lang = 'en') {
  const s = (await call('POST', '/api/session', null, { idToken: `${sub}|${sub}` })).body.token;
  await call('PUT', '/api/push-token', s, { token: tok, platform: 'ios', lang });
  return s;
}
const stay = (s, sub, extra = {}) => call('PUT', '/api/stay', s, {
  token: `tok-${sub}`, area: 'campiglio', areaName: 'Madonna di Campiglio', lat: 46.23, lon: 10.82,
  top: { lat: 46.21, lon: 10.85, alt: 2500 }, tz: 'Europe/Rome', monitored: true, ...extra });
/** The server's clock is fixed at noon on the 22nd; put the last sighting where a test needs it. */
const seen = (at) => pool.query('UPDATE resort_stays SET seen_at = $1', [at]);

test('the example from the issue, in words', () => {
  const c = { today: TODAY, yesterday: YESTERDAY };
  assert.deepEqual(briefingText(c, 'Madonna di Campiglio', 'en', false), {
    title: 'Good morning, Madonna di Campiglio! ☀️',
    body: 'Warmer and sunnier than yesterday. Forecast: −3°C (+4°), feels like −6°C (+5°), sunny (yesterday snow), 7 h of sun (+5 h).',
  });
  assert.match(briefingText(c, 'Sinaia', 'ro', false).body, /^Mai cald și mai mult soare decât ieri\. Prognoza: −3°C \(\+4°\)/);
  assert.match(briefingText(c, 'Vail', 'en', true).body, /Forecast: 27°F \(\+8°\), feels like 21°F \(\+9°\)/);
  assert.match(briefingText({ today: YESTERDAY, yesterday: TODAY }, 'X', 'en', false).body, /^Colder and cloudier than yesterday\..*−7°C \(−4°\).*2 h of sun \(−5 h\)/);
  assert.match(briefingText({ today: TODAY, yesterday: TODAY }, 'X', 'en', false).body, /^Much like yesterday\..*\(same\)/);
});

test('without yesterday: only the forecast, no comparison made up', () => {
  assert.equal(briefingText({ today: TODAY, yesterday: null }, 'X', 'en', false).body, 'Forecast: −3°C, feels like −6°C, sunny, 7 h of sun.');
  // Only part of yesterday is there: only that part is compared.
  assert.equal(briefingText({ today: TODAY, yesterday: { tempC: -7, feelsC: null, code: null, sunH: null } }, 'X', 'en', false).body,
    'Warmer than yesterday. Forecast: −3°C (+4°), feels like −6°C, sunny, 7 h of sun.');
});

function openMeteo({ holes = false } = {}) {
  const time = []; const temp = []; const feels = []; const code = []; const sun = [];
  for (const [d, t] of [['2026-12-21', -7], ['2026-12-22', -3]]) for (let h = 0; h < 24; h++) {
    const ski = h >= 9 && h <= 16;
    time.push(`${d}T${String(h).padStart(2, '0')}:00`);
    temp.push(ski ? t : -30); feels.push(holes && d === '2026-12-21' && h === 11 ? null : ski ? t - 3 : -40);
    code.push(t === -3 ? 0 : h === 10 || h === 11 ? 73 : 3); sun.push(t === -3 && h >= 10 && h <= 16 ? 3600 : h === 9 ? 3600 : 0);
  }
  return { timezone: 'Europe/Rome', utc_offset_seconds: 3600, current: { time: '2026-12-22T07:00', temperature_2m: -5, weather_code: 0, wind_speed_10m: 4 },
    hourly: { time, temperature_2m: temp, apparent_temperature: feels, weather_code: code, sunshine_duration: sun },
    daily: { time: ['2026-12-21', '2026-12-22', '2026-12-23'], weather_code: [73, 0, 1], temperature_2m_max: [-6, -1, 0], temperature_2m_min: [-9, -8, -7], snowfall_sum: [5, 0, 0], wind_speed_10m_max: [9, 8, 7] } };
}

test('the same skiing hours of both days; nights and gaps left out', () => {
  const c = compareDays(openMeteo());
  assert.deepEqual(c.today, { tempC: -3, feelsC: -6, code: 0, sunH: 7 });
  assert.deepEqual(c.yesterday, { tempC: -7, feelsC: -10, code: 73, sunH: 0 }); // two hours of snow make it a snow day; 8-9 sun isn't counted
  assert.equal(compareDays(openMeteo({ holes: true })).yesterday.feelsC, null);
  assert.equal(skiingHours({ time: [] }, '2026-12-22'), null);
  assert.equal(compareDays({ current: { time: '2026-12-22T07:00' } }), null);
});

test('the forecast still starts today, though yesterday is asked for too', async () => {
  let asked;
  const w = await openMeteoPoint({ lat: 46.2, lon: 10.8, alt: 2500 }, async (u) => { asked = u; return { ok: true, json: async () => openMeteo() }; });
  assert.equal(asked.searchParams.get('past_days'), '1'); assert.equal(asked.searchParams.get('elevation'), '2500');
  assert.deepEqual(w.days.map((d) => d.day), ['2026-12-22', '2026-12-23']);
  assert.equal(w.days[0].hiC, -1); assert.equal(w.compare.tz, 'Europe/Rome');
});

test('a forecast day is what the skiing hours are like, not its worst hour', async () => {
  const j = openMeteo();
  const day = (d, codes, sunH) => j.hourly.time.forEach((t, i) => {
    const h = Number(t.slice(11, 13));
    if (t.startsWith(d)) { j.hourly.weather_code[i] = codes(h); j.hourly.sunshine_duration[i] = h >= 10 && h < 10 + sunH ? 3600 : 0; }
  });
  const code = async () => (await openMeteoPoint({ lat: 45.36, lon: 25.49, alt: 1900 }, async () => ({ ok: true, json: async () => j }))).days[0].code;
  j.daily.weather_code[1] = 73;
  day('2026-12-22', (h) => (h < 6 ? 73 : 1), 6); assert.equal(await code(), 1); // snow before dawn, a fine day
  assert.deepEqual((await openMeteoPoint({ lat: 45.36, lon: 25.49 }, async () => ({ ok: true, json: async () => j }))).days.map((d) => d.sunH), [6, null]);
  day('2026-12-22', () => 3, 5); assert.equal(await code(), 2); // thin high cloud, five hours of sun
  day('2026-12-22', () => 3, 1); assert.equal(await code(), 3);
  day('2026-12-22', () => 0, 0); assert.equal(await code(), 0); // clear, but the sun never rises that far north
  day('2026-12-22', (h) => (h === 11 || h === 12 ? 71 : 3), 5); assert.equal(await code(), 71);
  day('2026-12-22', (h) => (h === 12 ? null : 1), 5); assert.equal(await code(), 73); // an hour is missing: Open-Meteo's own
});

test('one push at 7:00 where the ski area is, to the phone that is there', async () => {
  const s = await skier('a'); await call('PUT', '/api/push-token', s, { token: 'tok-ipad', platform: 'ios' });
  assert.equal((await stay(s, 'a')).status, 200);
  await seen(rome(20, 0, 21));
  assert.equal((await app.briefing.flush(rome(6, 59))).sent, 0);
  assert.equal((await app.briefing.flush(rome(7, 0))).sent, 1);
  assert.deepEqual(pushes[0].tokens, ['tok-a']);
  assert.equal(pushes[0].msg.data.kind, 'briefing'); assert.equal(pushes[0].msg.data.area, 'campiglio');
  assert.equal(pushes[0].msg.ttlS, 3 * 3600);
  assert.equal((await app.briefing.flush(rome(7, 1))).sent, 0);
  // Another ski area the same morning: still one briefing a day.
  await stay(s, 'a', { area: 'folgarida', areaName: 'Folgarida' });
  assert.equal((await app.briefing.flush(rome(7, 30))).sent, 0);
});

test('the ski area’s time zone wins over the phone’s', async () => {
  const s = await skier('b');
  await stay(s, 'b', { tz: 'Europe/Bucharest' }); await seen(rome(20, 0, 21));
  assert.equal((await app.briefing.flush(rome(6, 5))).sent, 0); // 7:05 in Bucharest, 6:05 at the slopes
  assert.equal((await app.briefing.flush(rome(7, 0))).sent, 1);
});

test('left, turned off, or not surely there: nothing', async () => {
  const s = await skier('c');
  await stay(s, 'c'); await seen(rome(20, 0, 21));
  await call('DELETE', '/api/stay', s, { token: 'tok-other' }); // another phone leaving changes nothing
  assert.equal((await pool.query('SELECT 1 FROM resort_stays')).rowCount, 1);
  await call('PUT', '/api/notifications', s, { briefing: false });
  assert.equal((await app.briefing.flush(rome(7))).sent, 0);
  await call('PUT', '/api/notifications', s, { briefing: true });
  await seen(rome(18, 0, 20)); // 37 hours ago
  assert.equal((await app.briefing.flush(rome(7))).sent, 0);
  await stay(s, 'c'); await call('DELETE', '/api/stay', s, { token: 'tok-c' });
  assert.equal((await app.briefing.flush(rome(7))).sent, 0);
  assert.equal((await stay(s, 'c', { tz: 'Mars/Base' })).status, 400);
  assert.equal((await stay(null, 'c')).status, 401);
});

test('a phone that can’t see itself leave counts only from the evening before', () => {
  const st = (at) => ({ monitored: false, tz: 'Europe/Rome', seen_at: at });
  assert.equal(reliable(st(rome(16, 0, 21)), rome(7)), false);
  assert.equal(reliable(st(rome(19, 0, 21)), rome(7)), true);
  assert.equal(reliable(st(rome(6, 30)), rome(7)), true);
  assert.equal(reliable(st(rome(19, 0, 20)), rome(7)), false);
  assert.deepEqual(localTime(rome(0, 5), 'Europe/Rome'), { day: '2026-12-22', hour: 0 });
});

test('weather down at 7:00: tried again, never with yesterday’s copy, given up at 8:00', async () => {
  const s = await skier('d'); await stay(s, 'd'); await seen(rome(20, 0, 21));
  const good = compare; compare = null;
  assert.equal((await app.briefing.flush(rome(7))).sent, 0);
  compare = { ...good, day: '2026-12-21' };
  assert.equal((await app.briefing.flush(rome(7, 1))).sent, 0);
  compare = good;
  assert.equal((await app.briefing.flush(rome(8))).sent, 0);
  assert.equal((await app.briefing.flush(rome(7, 40))).sent, 1);
});

test('the conditions answer carries the comparison', async () => {
  const s = await skier('e');
  const r = (await call('GET', '/api/conditions?lat=46.23&lon=10.82&top=46.21,10.85,2500', s)).body;
  assert.equal(r.compare.alt, 2500); assert.equal(r.compare.today.tempC, -3); assert.equal(r.compare.yesterday.sunH, 2);
});

test('the push expires (FCM ttl)', async () => {
  const { privateKey } = await import('node:crypto').then((c) => c.generateKeyPairSync('rsa', { modulusLength: 2048 }));
  const sent = [];
  const p = createPush({
    env: { FCM_SERVICE_ACCOUNT: JSON.stringify({ client_email: 'a@b', project_id: 'p', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) }) },
    fetchImpl: async (u, o) => { if (String(u).includes('oauth2')) return { ok: true, json: async () => ({ access_token: 'x' }) }; sent.push(JSON.parse(o.body)); return { ok: true }; },
    log: { log: () => {} },
  });
  await p.send([{ token: 't', platform: 'android' }], { title: 'a', body: 'b', ttlS: 10800 });
  assert.equal(sent[0].message.android.ttl, '10800s');
});

test('the weather is taken where most slopes and lifts are when the area is known, else at the phone\'s top station', async () => {
  const s = await skier('mid');
  for (const [area, alt] of [['ska-x', 1900], ['campiglio', 2500]]) {
    await stay(s, 'mid', { area });
    await pool.query('UPDATE resort_stays SET seen_at = $1', [rome(20, 0, 21)]);
    await pool.query('DELETE FROM briefings_sent'); asked.length = 0;
    await app.briefing.flush(rome(7, 1));
    assert.equal(asked[0]?.alt, alt);
  }
});
