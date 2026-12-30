// Resort conditions, skier reports and webcams: against a real Postgres (TEST_DATABASE_URL).
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { conditionsRoutes } from '../conditions.js';
import { WEBCAM_RETIRED, WEBCAM_SEEDS } from '../webcams-seed.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, app;
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name: name || 'Skier', email: null }; };
const weatherCalls = [];
const KNOWN = { mid: { lat: 45.36, lon: 25.49, alt: 1900 }, top: { lat: 45.361, lon: 25.494, alt: 2062 }, base: { lat: 45.349, lon: 25.546, alt: 850 } };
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
    conditionsOptions: { weatherAt, areaPoints: async ({ id, center }) => (id === 'ska-x' || center.lat === 45.3587 ? KNOWN : null), notifyAdmin: async (t) => { admin.push(t); } },
    env: { RELEASE_KEY: 'rk', COMMUNITY_SKIER_STEP: '3' },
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
  assert.deepEqual(r.webcams.map((w) => w.name).sort(), ['Sinaia', 'Sinaia: Cota 1000', 'Sinaia: Cota 1400', 'Sinaia: Cota 2000', 'Sinaia: Valea Soarelui']);
  assert.equal(r.skiersToday, 0);
  const n = weatherCalls.length;
  await call('GET', `/api/conditions?${SINAIA}`, me);
  assert.equal(weatherCalls.length, n); // second phone, same 20 minutes: no new weather call
  assert.equal((await call('GET', '/api/conditions?lat=x', me)).status, 400);
  assert.equal((await call('GET', `/api/conditions?${SINAIA}`)).status, 401);
});

test('an area we know: the real stations, and the middle of the skiing for apps that ask with its id', async () => {
  const me = await signIn('c-me', 'Me');
  // An app already in the stores, map not open: it used to show the ground in the middle of the box as the top.
  const old = (await call('GET', '/api/conditions?lat=45.3587&lon=25.5092&r=4000', me)).body;
  assert.equal(old.top.alt, 2062); assert.equal(old.base.alt, 850); assert.equal(old.mid, undefined);
  const r = (await call('GET', '/api/conditions?lat=45.35&lon=25.5&r=4000&top=45.3,25.4,1700&area=ska-x', me)).body;
  assert.equal(r.mid.alt, 1900); assert.equal(r.top.alt, 2062); assert.equal(r.base.alt, 850);
});

test('skier reports only from someone skiing there now; counted, never named', async () => {
  const skier = await signIn('c-ski', 'Skier'); const home = await signIn('c-home', 'Home');
  await call('PUT', '/api/location', skier, { lat: 45.355, lon: 25.50, area: 'sinaia', activity: 'SKIING', dayStart: nowS() - 600 });
  assert.equal((await call('POST', '/api/conditions/reports', home, { kind: 'sunny' })).status, 403);
  assert.equal((await call('POST', '/api/conditions/reports', skier, { kind: 'tornado' })).status, 400);
  assert.equal((await call('POST', '/api/conditions/reports', skier, { kind: 'sunny' })).status, 200);
  await call('POST', '/api/conditions/reports', skier, { kind: 'sunny' }); // again within 20 min: still one
  await call('POST', '/api/conditions/reports', skier, { kind: 'icy' });
  // One that waited for a signal: from where and when it was made, never from elsewhere or before the day.
  const late = { kind: 'fog', lat: 45.36, lon: 25.49, alt: 1900, at: nowS() - 500 };
  assert.equal((await call('POST', '/api/conditions/reports', skier, { ...late, lat: 46.53, lon: 10.17 })).status, 403);
  assert.equal((await call('POST', '/api/conditions/reports', skier, { ...late, at: nowS() - 3600 })).status, 403);
  assert.equal((await call('POST', '/api/conditions/reports', skier, { ...late, lat: 'x' })).status, 400);
  assert.equal((await call('POST', '/api/conditions/reports', skier, late)).status, 200);
  assert.equal((await call('POST', '/api/conditions/reports', skier, late)).status, 200); // sent twice: still one
  const fog = (await pool.query("SELECT lat, alt, at FROM condition_reports WHERE kind = 'fog'")).rows;
  assert.deepEqual([fog.length, fog[0].lat, fog[0].alt, Math.round(fog[0].at)], [1, 45.36, 1900, Math.round(late.at)]);
  await pool.query("DELETE FROM condition_reports WHERE kind = 'fog'");
  const r = (await call('GET', `/api/conditions?${SINAIA}`, home)).body;
  assert.equal(r.reports.count, 2);
  assert.deepEqual(r.reports.kinds.map((k) => k.kind).sort(), ['icy', 'sunny']);
  assert.equal(r.skiersToday, 1);
  assert.ok(!JSON.stringify(r).includes('Skier'));
  // Far away: none of it.
  const far = (await call('GET', '/api/conditions?lat=46.53&lon=10.17', home)).body;
  assert.equal(far.reports.count, 0); assert.equal(far.skiersToday, 0);
  assert.ok(far.webcams.length > 3 && far.webcams.every((w) => /^(Carosello|Mottolino): /.test(w.name)));
  // A wider area (the phone sends its outline's radius) reaches the next valley's cameras too.
  const wide = (await call('GET', `/api/conditions?${SINAIA}&r=15000`, home)).body;
  assert.ok(wide.webcams.some((w) => w.name === 'Azuga gondola'));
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

test('unrelated skiers share fresh way reports with one vote each, scoped to a resort', async () => {
  const path = '/api/community/reports';
  const area = 'madonna-di-campiglio';
  const a = await signIn('way-a', 'First'), b = await signIn('way-b', 'Second');
  const read = (token, resort = area) => call('GET', path + '?area=' + resort, token);
  const t = nowS() - 15;
  const vote = (token, action, offset, extra = {}) => call('PUT', path, token,
    { area, wayId: 'way-17', kind: 'CLOSURE', vote: action, observedAt: t + offset, ...extra });
  assert.equal((await read(null)).status, 401);
  for (const token of [a,b]) {
    const r = await call('PUT', '/api/location', token, { lat: 46.23, lon: 10.83, area, activity: 'SKIING', dayStart: t - 600 });
    assert.equal(r.status, 200);
  }
  assert.equal((await vote(a, 'confirm', 0, { kind: 'QUEUE_TIME' })).status, 400);
  assert.equal((await vote(a, 'confirm', -10801)).status, 400);
  assert.equal((await vote(a, 'confirm', 0)).status, 200);
  await vote(a, 'confirm', 1);
  const first = (await read(b)).body;
  assert.equal(first.required, 2);
  assert.equal(first.reports.length, 1);
  assert.deepEqual(first.reports[0], { wayId: 'way-17', kind: 'CLOSURE', confirmations: 1, disputes: 0,
    observedAt: t+1, expiresAt: t+1+10800, refreshAt: t+1+10800, mine: null, confirmed: false, avoid: false, required: 3 });
  assert.deepEqual((await read(b, 'sinaia')).body.reports, []);
  const second = (await vote(b, 'confirm', 2)).body.reports[0];
  assert.deepEqual([second.avoid, second.mine], [false, 'confirm'], 'two are not enough to close it');
  // This fixture raises the other reports' threshold at three active skiers instead of the production default of 50.
  const c = await signIn('way-c', 'Third');
  await call('PUT', '/api/location', c, { lat: 46.23, lon: 10.83, area, activity: 'SKIING', dayStart: t - 600 });
  assert.equal((await read(a)).body.required, 3);
  assert.equal((await vote(c, 'confirm', 2)).body.reports[0].avoid, true, 'three close it');
  assert.equal((await read(a)).body.reports[0].confirmed, true);
  assert.equal((await vote(c, 'dispute', 3)).body.reports[0].avoid, false);
  await pool.query("UPDATE locations SET updated_at = 0 WHERE user_id = 'google:way-c'");
  const quiet = (await read(a)).body;
  assert.equal(quiet.required, 2);
  assert.deepEqual([quiet.reports[0].disputes, quiet.reports[0].required], [1, 3]);
  assert.equal((await vote(c, 'confirm', 4)).body.reports[0].avoid, true);
  await pool.query(`UPDATE way_votes SET expires = 0 WHERE user_id = 'google:way-a'`);
  assert.equal((await read(b)).body.reports[0].avoid, false);
  await vote(c, 'withdraw', 5);
  await vote(a, 'confirm', 3);
  assert.equal((await vote(b, 'dispute', 4)).body.reports[0].avoid, false);
  await vote(a, 'withdraw', 5);
  assert.deepEqual((await vote(a, 'confirm', 3)).body.reports, []);
  await vote(a, 'confirm', 6, { kind: 'ICY' });
  const icy = (await vote(b, 'confirm', 7, { kind: 'ICY' })).body.reports[0];
  assert.equal(icy.confirmed, true);
  assert.equal(icy.avoid, false);
  assert.equal(icy.expiresAt, t+7+14400);
});

test('a report made offline, without shared location or with a fast phone clock still counts', async () => {
  const path = '/api/community/reports', area = 'livigno';
  const a = await signIn('late-a', 'Late'), b = await signIn('late-b', 'Quiet'), c = await signIn('late-c', 'Third'), t = nowS();
  const vote = (token, observedAt, wayId = 'way-9') => call('PUT', path, token, { area, wayId, kind: 'CLOSURE', vote: 'confirm', observedAt });
  // Neither shares a location. One saw it two hours ago and was offline since.
  assert.equal((await vote(a, t - 7200)).body.reports[0].confirmed, false);
  await vote(b, t - 60);
  const both = (await vote(c, t - 50)).body.reports[0];
  assert.equal(both.avoid, true);
  assert.equal(both.refreshAt, t - 7200 + 10800); // the old sighting still runs out on its own time
  assert.equal((await vote(a, t - 10801)).status, 400);
  // Clock ten minutes ahead: taken as seen now, never as newer than now.
  const ahead = (await vote(a, t + 600, 'way-10')).body.reports.find(r => r.wayId === 'way-10');
  assert.ok(ahead.observedAt <= nowS());
  assert.equal((await vote(a, t + 90000, 'way-11')).status, 400);
});

test('one ride opens a lift that skiers said is closed, today or for good', async () => {
  const path = '/api/community/reports', area = 'ride-area', t = nowS();
  const people = await Promise.all(['ride-a', 'ride-b', 'ride-c', 'ride-d'].map((x) => signIn(x, x)));
  const read = async () => (await call('GET', `${path}?area=${area}`, people[0])).body.reports.map((r) => [r.wayId, r.kind, r.confirmations, r.avoid]);
  const vote = (token, wayId, kind, at, v = 'confirm') => call('PUT', path, token, { area, wayId, kind, vote: v, observedAt: at });
  const ride = (liftId, measuredAt, alone = true) =>
    call('POST', '/api/queues', people[3], { area, samples: [{ liftId, wait: 60, measuredAt, ride: 400, ...(alone === undefined ? {} : { alone }) }] });
  for (const p of people.slice(0, 3)) for (const [id, kind] of [['l1', 'CLOSURE'], ['l1', 'CLOSED_FOR_GOOD'], ['l2', 'CLOSURE']]) await vote(p, id, kind, t - 1000);
  const all = [['l1', 'CLOSED_FOR_GOOD', 3, true], ['l1', 'CLOSURE', 3, true], ['l2', 'CLOSURE', 3, true]];
  assert.deepEqual((await read()).sort(), all);
  await ride('l1', t - 1100);
  await ride('l1', t - 900, false);
  assert.deepEqual((await read()).sort(), all, 'a ride before it closed, or on a lift with another beside it, says nothing');
  await ride('l1', t - 800);
  assert.deepEqual(await read(), [['l2', 'CLOSURE', 3, true]]);
  await vote(people[0], 'l1', 'CLOSURE', t - 850);
  assert.deepEqual(await read(), [['l2', 'CLOSURE', 3, true]], 'what someone saw before the ride stays out of date');
  for (const p of people.slice(0, 3)) await vote(p, 'l1', 'CLOSURE', t - 700);
  assert.deepEqual((await read()).sort(), [['l1', 'CLOSURE', 3, true], ['l2', 'CLOSURE', 3, true]], 'it can close again');
});

test('a starting webcam whose page lost its camera is hidden; a skier\'s own suggestion stays', async () => {
  const page = WEBCAM_RETIRED[1];
  assert.ok(!WEBCAM_SEEDS.some((w) => WEBCAM_RETIRED.includes(w.pageUrl)));
  await app.conditions.seed([{ name: 'Old', lat: 45.35, lon: 25.52, pageUrl: page, source: 'x' }]);
  await pool.query(`INSERT INTO webcams (name, lat, lon, page_url, status, added_by, created_at) VALUES ('Mine', 45.35, 25.52, $1, 'pending', 'google:x', 1)`, [WEBCAM_RETIRED[2]]);
  await app.conditions.retire(WEBCAM_RETIRED);
  const rows = (await pool.query(`SELECT name, status FROM webcams WHERE page_url = ANY($1) ORDER BY name`, [WEBCAM_RETIRED])).rows;
  assert.deepEqual(rows, [{ name: 'Mine', status: 'pending' }, { name: 'Old', status: 'hidden' }]);
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM webcams WHERE status = 'live' AND added_by IS NULL`)).rows[0].n, WEBCAM_SEEDS.length);
});

test('a small area shows the cameras just outside it; a big one those of all its villages', async () => {
  const me = await signIn('c-me', 'Me');
  const names = async (where) => (await call('GET', `/api/conditions?${where}`, me)).body.webcams.map((w) => w.name);
  assert.deepEqual((await names('lat=45.4358&lon=25.5917&r=1100')).sort(), ['Azuga gondola', 'Azuga: town']);
  const valleys = (await names('lat=45.3459&lon=6.5804&r=19300')).join();
  for (const v of ['Val Thorens', 'Orelle', 'Les Menuires', 'Saint-Martin', 'Méribel', 'Courchevel', 'La Tania', 'Brides']) assert.ok(valleys.includes(v), v);
});

test('a starting webcam we move or rename follows the list; one a moderator hid stays hidden', async () => {
  const w = { name: 'Before', lat: 10, lon: 10, pageUrl: 'https://example.org/moved', source: 'x' };
  await app.conditions.seed([w]);
  await pool.query(`UPDATE webcams SET status = 'hidden' WHERE page_url = $1`, [w.pageUrl]);
  await app.conditions.seed([{ ...w, name: 'After', lat: 11 }]);
  assert.deepEqual((await pool.query(`SELECT name, lat, status FROM webcams WHERE page_url = $1`, [w.pageUrl])).rows, [{ name: 'After', lat: 11, status: 'hidden' }]);
});

test('a ski area phones know under two ids: one list of reports and one of lift waits', async () => {
  const path = '/api/community/reports', t = nowS(), ids = ['poiana-brasov', 'osm-poiana-brașov-4558-2555', 'ska-e057dafbfd'];
  const people = await Promise.all([0, 1, 2].map((i) => signIn(`c-two-ids-${i}`, `Two${i}`)));
  const said = (i, area, vote, observedAt) => call('PUT', path, people[i], { area, wayId: 'osm-way-77', kind: 'CLOSURE', vote, observedAt });
  const seen = async (area) => (await call('GET', `${path}?area=${encodeURIComponent(area)}`, people[0])).body;
  for (let i = 0; i < 3; i++) assert.equal((await said(i, ids[i], 'confirm', t - 60)).status, 200);
  for (const id of ids) {
    const all = await seen(id);
    assert.equal(all.area, id); // the app goes by the id it asked with
    assert.equal(all.reports[0].confirmations, 3); assert.equal(all.reports[0].avoid, true);
  }
  // The same skier again under another id: counted once, and only their newest word.
  await said(0, ids[1], 'confirm', t - 40);
  assert.equal((await seen(ids[2])).reports[0].confirmations, 3);
  await said(0, ids[2], 'withdraw', t - 30);
  assert.equal((await seen(ids[0])).reports[0].confirmations, 2);
  // An older report that waited offline under another id can't bring it back.
  await said(0, ids[0], 'confirm', t - 35);
  assert.equal((await seen(ids[0])).reports[0].confirmations, 2);

  const waits = async (area) => (await call('GET', `/api/queues?area=${encodeURIComponent(area)}`, people[0])).body;
  assert.equal((await waits(ids[0])).lifts.length, 0);
  await call('POST', '/api/queues', people[1], { area: ids[1], samples: [{ liftId: 'w-ruia', wait: 120, measuredAt: t - 60, ride: 400 }] });
  for (const id of ids) { const w = await waits(id); assert.equal(w.area, id); assert.equal(w.lifts.length, 1); }
});

test('the weather service is asked a few points at a time, once per point, and gets a minute of rest after a refusal', async () => {
  let running = 0, most = 0, calls = 0, refuse = false;
  const { weather } = conditionsRoutes({ q: null, HttpError: Error, readJson: null, str: null, now: () => 1, log: { error() {} }, weatherAt: async () => {
    calls++; most = Math.max(most, ++running);
    await new Promise((r) => { setTimeout(r, 2); }); running--;
    if (refuse) throw new Error('open-meteo 429');
    return { tempC: 1, days: [] };
  } });
  const at = (i) => ({ lat: 45 + i / 10, lon: 6 });
  const twice = [...Array(20).keys(), ...Array(20).keys()];
  assert.ok((await Promise.all(twice.map((i) => weather(at(i))))).every((w) => w.tempC === 1));
  assert.equal(calls, 20); assert.ok(most <= 3, `${most} at once`);
  refuse = true;
  await weather(at(50)); const before = calls;
  assert.equal(await weather(at(51)), null); assert.equal(calls, before);
  assert.equal((await weather(at(1))).tempC, 1); // what we know still shows
});
