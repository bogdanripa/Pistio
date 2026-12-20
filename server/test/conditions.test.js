// Resort conditions, skier reports and webcams: against a real Postgres (TEST_DATABASE_URL).
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { WEBCAM_SEEDS } from '../webcams-seed.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, app;
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name: name || 'Skier', email: null }; };
const weatherCalls = [];
const admin = [];
const weatherAt = async (p) => {
  weatherCalls.push(p);
  return { alt: p.alt ?? 1000, tempC: p.alt > 1800 ? -6 : -1, code: 0, windKmh: 25,
    days: Array.from({ length: 7 }, (_, i) => ({ day: `2026-12-2${i}`, code: 71, hiC: -4, loC: -9, snowCm: i === 2 ? 18 : 0, windKmh: 30 })) };
};

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  app = createApp({
    pool, verify, push: { send: async () => ({ sent: 0, gone: [], skipped: 0 }) }, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 },
    conditionsOptions: { weatherAt, notifyAdmin: async (t) => { admin.push(t); } },
    env: { RELEASE_KEY: 'rk' },
  });
  server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
  await app.conditions.seed(WEBCAM_SEEDS);
  await app.conditions.seed(WEBCAM_SEEDS); // twice: no duplicates
});
after(async () => { server.close(); await pool.end(); });

async function call(method, path, token, body, headers = {}) {
  const r = await fetch(base + path, {
    method, headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const nowS = () => Date.now() / 1000;
const SINAIA = 'lat=45.35&lon=25.52&top=45.3586,25.4885,1980&base=45.35,25.53,1400';

test('weather at the top and the base, a 7-day forecast, cached', async () => {
  const me = await signIn('c-me', 'Me');
  const r = (await call('GET', `/api/conditions?${SINAIA}`, me)).body;
  assert.equal(r.top.alt, 1980); assert.equal(r.top.tempC, -6);
  assert.equal(r.base.alt, 1400); assert.equal(r.base.tempC, -1);
  assert.equal(r.forecast.length, 7); assert.equal(r.forecast[2].snowCm, 18);
  assert.deepEqual(r.webcams.map((w) => w.name), ['Cota 2000']);
  assert.equal(r.skiersToday, 0);
  const n = weatherCalls.length;
  await call('GET', `/api/conditions?${SINAIA}`, me);
  assert.equal(weatherCalls.length, n); // second phone, same 20 minutes: no new weather call
  assert.equal((await call('GET', '/api/conditions?lat=x', me)).status, 400);
  assert.equal((await call('GET', `/api/conditions?${SINAIA}`)).status, 401);
});

test('skier reports only from someone skiing there now; counted, never named', async () => {
  const skier = await signIn('c-ski', 'Skier'); const home = await signIn('c-home', 'Home');
  await call('PUT', '/api/location', skier, { lat: 45.355, lon: 25.50, area: 'sinaia', activity: 'SKIING', dayStart: nowS() - 600 });
  assert.equal((await call('POST', '/api/conditions/reports', home, { kind: 'sunny' })).status, 403);
  assert.equal((await call('POST', '/api/conditions/reports', skier, { kind: 'tornado' })).status, 400);
  assert.equal((await call('POST', '/api/conditions/reports', skier, { kind: 'sunny' })).status, 200);
  await call('POST', '/api/conditions/reports', skier, { kind: 'sunny' }); // again within 20 min: still one
  await call('POST', '/api/conditions/reports', skier, { kind: 'icy' });
  const r = (await call('GET', `/api/conditions?${SINAIA}`, home)).body;
  assert.equal(r.reports.count, 2);
  assert.deepEqual(r.reports.kinds.map((k) => k.kind).sort(), ['icy', 'sunny']);
  assert.equal(r.skiersToday, 1);
  assert.ok(!JSON.stringify(r).includes('Skier'));
  // Far away: none of it.
  const far = (await call('GET', '/api/conditions?lat=46.53&lon=10.17', home)).body;
  assert.equal(far.reports.count, 0); assert.equal(far.skiersToday, 0);
  assert.deepEqual(far.webcams.map((w) => w.name).sort(), ['Carosello 3000', 'Mottolino']);
  // A wider area (the phone sends its outline's radius) reaches the next valley's cameras too.
  const wide = (await call('GET', `/api/conditions?${SINAIA}&r=15000`, home)).body;
  assert.ok(wide.webcams.some((w) => w.name === 'Azuga panorama'));
});

test('suggested webcams wait for moderation; broken ones hide', async () => {
  const a = await signIn('w-a', 'A'); const b = await signIn('w-b', 'B'); const c = await signIn('w-c', 'C'); const d = await signIn('w-d', 'D');
  assert.equal((await call('POST', '/api/webcams', a, { name: 'Valea Dorului', lat: 45.37, lon: 25.48, pageUrl: 'http://insecure.example' })).status, 400);
  const s = (await call('POST', '/api/webcams', a, { name: 'Valea Dorului', lat: 45.37, lon: 25.48, alt: 1850, pageUrl: 'https://example.org/cam' })).body;
  assert.ok(s.id);
  assert.match(admin.at(-1), /Valea Dorului/);
  const names = async (tok) => (await call('GET', `/api/conditions?${SINAIA}`, tok)).body.webcams.map((w) => w.name);
  assert.ok((await names(a)).includes('Valea Dorului')); // mine, pending
  assert.ok(!(await names(b)).includes('Valea Dorului'));
  assert.equal((await call('PUT', `/api/webcams/${s.id}`, null, { status: 'live' }, { authorization: 'Bearer nope' })).status, 401);
  assert.equal((await call('PUT', `/api/webcams/${s.id}`, null, { status: 'live' }, { authorization: 'Bearer rk' })).status, 200);
  assert.ok((await names(b)).includes('Valea Dorului'));
  for (const tok of [b, c]) await call('POST', `/api/webcams/${s.id}/report`, tok, { reason: 'broken' });
  await call('POST', `/api/webcams/${s.id}/report`, c, { reason: 'broken' }); // same person twice counts once
  assert.ok((await names(a)).includes('Valea Dorului'));
  await call('POST', `/api/webcams/${s.id}/report`, d, { reason: 'broken' });
  assert.ok(!(await names(a)).includes('Valea Dorului'));
  assert.equal((await call('POST', `/api/webcams/${s.id}/report`, d, { reason: 'ugly' })).status, 400);
});
