// Resorts' own live boards: when they're read, the routine's jobs, the locked connectors. Against a real Postgres (TEST_DATABASE_URL).
import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { mkdtempSync, mkdirSync, readFileSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { CLOSURE_S, WAITS_S, closuresAfter, createRoutine, dueNow, shownNow, together } from '../live.js';
import { FetchError, allowedUrl, createLiveFetch, isPublic } from '../livefetch.js';
import { checkAnswer, checkSpec, contextAt, hoursOn, loadConnector, loadConnectors, readBoard, runConnector } from '../liveparse.js';
import { doubtedLifts } from '../livereach.js';
import { alike, auditMatches, knownClosed, likeOurs, proposeMatches } from '../livematch.js';
import { problems } from '../../live-status/check.mjs';

const SPEC = { area: 'ska-x', name: 'X', source: 'https://x.example/live', hosts: ['x.example'], timeZone: 'Europe/Rome', closes: '16:30', expect: { lifts: 2, slopes: 1 }, items: { a: ['osm-way-1'], s: ['osm-way-7', 'osm-way-8'] } };
const CODE = `function requests(r) { return r.length ? [] : [{ url: 'https://x.example/feed' }]; }
function read(r) { return JSON.parse(r[0].body); }`;
const connector = (version = 'v1', code = CODE) => ({ area: 'ska-x', spec: SPEC, code, version });
const board = (a = 'open', b = 'closed') => ({ items: [{ id: 'a', name: 'Lift A', kind: 'lift', status: a }, { id: 'b', name: 'Lift B', kind: 'lift', status: b }, { id: 's', name: 'Run S', kind: 'slope', status: 'open' }] });
/** 2026-12-22 at hh:mm in Rome (UTC+1). */
const rome = (h, m = 0) => Date.UTC(2026, 11, 22, h - 1, m) / 1000;

let pool, server, base, app, t = rome(10), answer = board(), fetched = 0, refuse = null;
let mountain = null, boxes;
const calls = [], told = [], connectors = new Map();
/** Areas with a map of their own here: id -> way id -> tags. */
const waysOn = {};
before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  await pool.query(`INSERT INTO users (id, name) SELECT x, x FROM unnest(ARRAY['google:1', 'google:2', 'review:1', 'google:pistio-test-a', 'google:pistio-test-live1']) x`);
  app = createApp({
    pool, verify: async (x) => ({ id: `google:${x}`, name: x, email: null }), push: { send: async () => ({ sent: 0, gone: [], skipped: 0 }) }, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 }, briefingTiming: { sweepMs: 0 }, eventOptions: { sweepMs: 0 },
    resortBoxes: boxes = new Map([['ska-x', [45, 7, 45.1, 7.2]], ['ska-y', [46, 7, 46.1, 7.2]], ...['poiana-brasov', 'ska-e057dafbfd', 'madonna-di-campiglio', 'ska-fd830ae87b'].map((id) => [id, [45.5, 25.5, 45.6, 25.6]])]),
    liveOptions: {
      sweepMs: 0, now: () => t, connectors, weather: async () => ({ compare: { tz: 'Europe/Rome' } }), notifyAdmin: async (x) => { told.push(x); },
      maps: { elements: async () => mountain, ways: async (id) => waysOn[id] ?? new Map([[1, { aerialway: 'gondola', name: 'A' }], [7, { 'piste:type': 'downhill', name: 'S', 'piste:difficulty': 'easy' }], [8, { 'piste:type': 'downhill', name: 'S', 'piste:difficulty': 'easy' }], [9, { highway: 'path' }]]) },
      get: async () => { fetched++; if (refuse) throw refuse; return { url: 'https://x.example/feed', status: 200, type: 'application/json', body: JSON.stringify(answer) }; },
      routine: async (text) => { if (refuse?.status) throw refuse; calls.push(JSON.parse(text)); return 'https://claude.ai/code/session_1'; },
    },
  });
  server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });
beforeEach(async () => {
  await pool.query('DELETE FROM locations; DELETE FROM resort_stays; DELETE FROM live_jobs; DELETE FROM live_areas;');
  connectors.clear(); calls.length = 0; told.length = 0; fetched = 0; refuse = null; answer = board(); t = rome(10);
});

const skiing = (user = 'google:1', area = 'ska-x') => pool.query(`INSERT INTO locations (user_id, lat, lon, paused, updated_at, area, day_start) VALUES ($1, 45.05, 7.1, false, $2, $3, $2)
  ON CONFLICT (user_id) DO UPDATE SET updated_at = $2, area = $3`, [user, t, area]);
const staying = (user = 'google:2') => pool.query(`INSERT INTO resort_stays (user_id, token, area, area_name, lat, lon, top_lat, top_lon, tz, monitored, seen_at) VALUES ($1, 'k', 'ska-x', 'X', 45, 7, 45, 7, 'Europe/Rome', true, $2)`, [user, t]);
const at = async (h, m, still = true) => { t = rome(h, m); if (still) await pool.query('UPDATE locations SET updated_at = $1', [t]); await app.live.tick(); };
const job = async () => (await pool.query('SELECT * FROM live_jobs ORDER BY id DESC LIMIT 1')).rows[0];
const area = async (id = 'ska-x') => (await pool.query('SELECT * FROM live_areas WHERE area = $1', [id])).rows[0];
const api = async (method, secret, body) => {
  const r = await fetch(`${base}/api/live/job`, { method, headers: { authorization: `Bearer ${secret}`, 'content-type': 'application/json' }, body: body && JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
};

test('nobody there: no requests, and test or review accounts are nobody', async () => {
  connectors.set('ska-x', connector());
  await app.live.tick();
  await skiing('review:1'); await skiing('google:pistio-test-a'); await skiing('google:2', 'somewhere-else');
  await app.live.tick();
  assert.equal(fetched, 0); assert.equal(await job(), undefined);
  await skiing('google:pistio-test-live1');
  await app.live.tick();
  assert.equal(fetched, 1);
});

test('when it is due: every 15 minutes in the morning, 30 on the mountain, once after closing', () => {
  const due = (h, m, who, row, closes) => dueNow({ t: rome(h, m), local: { localDate: '2026-12-22', localTime: `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}` }, mountain: 0, town: 0, ...who, row, closes });
  assert.equal(due(6, 59, { town: 1 }), null);
  assert.equal(due(7, 0, { town: 1 }), 'morning');
  assert.equal(due(7, 14, { town: 1 }, { last_try: rome(7) }), null);
  assert.equal(due(7, 15, { town: 1 }, { last_try: rome(7) }), 'morning');
  assert.equal(due(9, 30, { town: 5 }, { last_try: rome(9, 15) }), null);
  assert.equal(due(9, 44, { mountain: 1 }, { last_try: rome(9, 15) }), null);
  assert.equal(due(9, 45, { mountain: 1 }, { last_try: rome(9, 15) }), 'day');
  assert.equal(due(21, 0, { mountain: 1 }), 'day');
  assert.equal(due(10, 0, { mountain: 1 }, { retry_after: rome(11) }), null);
  assert.equal(due(16, 59, { town: 1 }, {}, '16:30'), null);
  assert.equal(due(17, 0, { town: 1 }, {}, '16:30'), 'closing');
  assert.equal(due(17, 0, { town: 1 }), null);
  assert.equal(due(17, 1, { town: 1 }, { last_try: rome(17), closing_day: '2026-12-22' }, '16:30'), null);
  assert.equal(due(17, 0, {}, {}, '16:30'), null);
});

test('a closure lasts three hours from the last time the resort said so', () => {
  const closed = [{ id: 'a', status: 'closed' }], open = [{ id: 'a', status: 'open' }];
  let c = closuresAfter({}, closed, rome(10));
  assert.equal(c.a, rome(13));
  c = closuresAfter(c, closed, rome(10, 30)); assert.equal(c.a, rome(13, 30));
  assert.deepEqual(closuresAfter(c, [], rome(11)), c);
  assert.deepEqual(closuresAfter(c, closed, rome(11), true), c);
  assert.deepEqual(closuresAfter(c, open, rome(11)), {});
  assert.deepEqual(closuresAfter(c, [], c.a), {});
  assert.equal(CLOSURE_S, 10800);
});

test('a resort without a connector: one call, with a secret for that job only; then the merged connector proves itself', async () => {
  await skiing(); await skiing('google:2');
  await Promise.all([app.live.tick(), app.live.tick()]); await at(10, 35); await at(10, 50);
  assert.equal(calls.length, 1);
  const { secret, ...ask } = calls[0];
  assert.deepEqual(ask, { job: Number((await job()).id), kind: 'area_requested', area: 'ska-x', name: 'ska-x', api: 'https://pistioapp.com/api/live/job' });
  assert.ok(!JSON.stringify(await job()).includes(secret));

  t = rome(10, 30);
  assert.equal((await api('GET', 'plj_' + 'x'.repeat(43))).status, 401);
  const mine = (await api('GET', secret)).body;
  assert.equal(mine.skiers, 2); assert.equal(mine.timeZone, 'Europe/Rome');
  assert.deepEqual(mine.ourWays.map((w) => [w.kind, w.name, w.ways]), [['lift', 'A', ['osm-way-1']], ['slope', 'S', ['osm-way-7', 'osm-way-8']]]);
  assert.equal((await api('POST', secret, { status: 'done', note: 'x' })).status, 400);
  assert.equal((await api('POST', secret, { status: 'working', note: 'found the feed' })).status, 200);
  assert.equal((await api('POST', secret, { status: 'done', note: 'all matched', pr: 300 })).status, 200);
  assert.equal((await api('GET', secret)).status, 401);

  await at(12, 0); assert.equal((await job()).status, 'merging'); assert.equal(calls.length, 1);
  connectors.set('ska-x', connector());
  await at(12, 40); assert.equal((await job()).status, 'done');
  const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
  const { status } = await (await fetch(`${base}/api/live?area=ska-x`, { headers: { authorization: `Bearer ${token}` } })).json();
  assert.deepEqual(status.lifts, { open: 1, total: 2, mapped: 1 });
  assert.equal(status.items[1].closedUntil, t + CLOSURE_S); assert.equal(status.items[0].closedUntil, undefined);
  assert.equal((await fetch(`${base}/api/live?area=ska-x`)).status, 401);
});

test('failed runs wait longer each time, and three in a row stop it for two weeks', async () => {
  for (let n = 1; n <= 3; n++) {
    await skiing(); await app.live.tick();
    assert.equal(calls.length, n);
    assert.equal((await api('POST', calls.at(-1).secret, { status: 'failed', note: `try ${n}` })).status, 200);
    assert.equal((await area()).wait_until, t + WAITS_S[n - 1]);
    t += WAITS_S[n - 1] - 60; await skiing(); await app.live.tick();
    assert.equal(calls.length, n);
    t += 1800;
  }
  assert.equal(told.length, 1); assert.match(told[0], /three failed tries/);
});

test('a run nobody hears from has failed; a resort that says no waits a month and we are told', async () => {
  await skiing(); await app.live.tick();
  t += 3601; await app.live.tick();
  assert.equal((await job()).status, 'failed');
  assert.equal((await api('GET', calls[0].secret)).status, 401);
  t += WAITS_S[0] + 1800; await skiing(); await app.live.tick();
  await api('POST', calls[1].secret, { status: 'blocked', note: 'robots.txt closes it' });
  assert.equal((await area()).wait_until, t + 30 * 86400); assert.match(told.at(-1), /says no to robots/);
});

test('the routine refusing: the job stays, tried again later, and only a clear no counts as not started', async () => {
  refuse = Object.assign(new Error('routine 401'), { status: 401 });
  await skiing(); await app.live.tick();
  assert.equal((await job()).status, 'queued'); assert.equal(told.length, 1);
  refuse = null; t += 60; await app.live.tick(); assert.equal(calls.length, 0);
  t += 600; await app.live.tick(); assert.equal(calls.length, 1);
});

test('a broken connector calls a repair at once; a short outage or a busy site does not', async () => {
  connectors.set('ska-x', connector());
  await skiing(); await app.live.tick();
  const good = (await area()).snapshot;
  refuse = new FetchError('http_429', '', 7200); await at(10, 30); await at(11, 0);
  assert.equal(fetched, 2); assert.equal((await area()).failures, 0);
  refuse = new FetchError('timeout'); await at(13, 0); await at(13, 30);
  assert.equal(await job(), undefined);
  await at(14, 0);
  assert.equal((await job()).kind, 'area_not_working');
  refuse = null; await at(14, 30);
  assert.equal((await area()).failures, 0);
  await pool.query('DELETE FROM live_jobs');
  answer = { items: [{ id: 'a', name: 'A', kind: 'lift', status: 'geschlossen' }] }; await at(15, 0);
  assert.equal((await job()).kind, 'area_not_working'); assert.match((await job()).reason, /geschlossen/);
  assert.deepEqual((await area()).snapshot.items, good.items);
});

test('everything closed is a real answer', async () => {
  connectors.set('ska-x', connector()); answer = board('closed', 'closed'); answer.items[2].status = 'closed';
  await skiing(); await app.live.tick();
  assert.equal(await job(), undefined); assert.equal((await area()).snapshot.lifts.open, 0);
});

test('a connector is locked in: no files, environment, processes, network or escape into the server', async () => {
  const says = (body) => runConnector(`function read() { ${body} }`, 'read', { responses: [], ctx: {} });
  assert.deepEqual(await says(`return [typeof process, typeof require, typeof fetch, text('<b>a&amp;b</b><br>&#355;')]`), ['undefined', 'undefined', 'undefined', 'a&b ţ']);
  await assert.rejects(says(`return Function('return process')()`), /bad_connector/);
  await assert.rejects(says(`return this.constructor.constructor('return process')().env`), /bad_connector/);
  await assert.rejects(says('for (;;) {}'), /timed out/);
  await assert.rejects(says('return undefined'), /returned nothing/);
  await assert.rejects(readBoard(connector('v', 'function requests() { return [{ url: "https://x.example/" }]; } function read() {}'), { t, get: async () => ({ body: '' }) }), /too many requests/);
});

test('only the hosts it names, on the public internet, saying who we are', async () => {
  for (const u of ['http://x.example/', 'https://y.example/', 'https://x.example:8443/', 'https://a:b@x.example/', 'https://127.0.0.1/', 'file:///etc/passwd', 'https://x.example.evil.com/']) assert.throws(() => allowedUrl(u, ['x.example', '127.0.0.1']), /not_allowed/);
  for (const ip of ['127.0.0.1', '10.1.2.3', '172.18.0.2', '192.168.1.1', '169.254.169.254', '100.64.0.1', '0.0.0.0', '::1', 'fd00::1', 'fe80::1', '::ffff:10.0.0.1', '2002:a00:1::', '64:ff9b::a00:1']) assert.equal(isPublic(ip), false, ip);
  for (const ip of ['93.184.216.34', '2606:2800:220:1::1', '2001:4860:4860::8888']) assert.equal(isPublic(ip), true, ip);
  const seen = [];
  const get = createLiveFetch({ request: async (u, o) => { seen.push([u.href, o]); return u.pathname === '/go' ? { status: 302, headers: { location: 'https://evil.example/' }, body: Buffer.alloc(0) } : u.pathname === '/busy' ? { status: 429, headers: { 'retry-after': '90' }, body: Buffer.alloc(0) } : { status: 200, headers: { 'content-type': 'text/html; charset=iso-8859-2', 'last-modified': 'Tue, 22 Dec 2026 08:00:00 GMT' }, body: Buffer.from([0xfe]) }; } });
  assert.equal((await get({ url: 'https://x.example/a' }, ['x.example'])).body, 'ţ');
  assert.equal((await get({ url: 'https://x.example/a' }, ['x.example'])).modified, '2026-12-22T08:00:00.000Z');
  assert.match(seen[0][1].headers['user-agent'], /^Pistio-Server/);
  await assert.rejects(get({ url: 'https://x.example/go' }, ['x.example']), /evil.example/);
  await assert.rejects(get({ url: 'https://x.example/busy' }, ['x.example']), (e) => e.code === 'http_429' && e.retryAfter === 90);
  await assert.rejects(get({ url: 'https://x.example/', headers: { 'User-Agent': 'Mozilla' } }, ['x.example']), /user-agent/);
  await assert.rejects(get({ url: 'https://x.example/', headers: { cookie: 'a=b' } }, ['x.example']), /cookie/);
});

test('answers that make no sense never reach skiers', () => {
  const no = (a, why) => assert.throws(() => checkAnswer(a, SPEC, t), why);
  no({ items: [] }, /no items/); no({ items: [...board().items, board().items[0]] }, /twice/);
  no({ items: board().items.map((i) => ({ ...i, status: 'unknown' })) }, /unknown/);
  no({ ...board(), updatedAt: '2026-12-22 09:00' }, /zone/); no({ ...board(), updatedAt: '2027-12-22T09:00:00Z' }, /updatedAt/);
  assert.throws(() => checkAnswer({ items: board().items.slice(2) }, SPEC, t), /0 lifts where 2/);
});

test('the address and token of the routine, and the call itself', async () => {
  assert.equal(createRoutine({}), null);
  assert.equal(createRoutine({ LIVE_ROUTINE_URL: 'https://evil.example/fire', LIVE_ROUTINE_TOKEN: 'k' }), null);
  let sent; const url = 'https://api.anthropic.com/v1/claude_code/routines/trig_1/fire';
  const call = createRoutine({ LIVE_ROUTINE_URL: url, LIVE_ROUTINE_TOKEN: 'k' }, async (u, o) => { sent = { u, o }; return Response.json({ claude_code_session_url: 'https://claude.ai/code/s' }); });
  assert.equal(await call('hi'), 'https://claude.ai/code/s');
  assert.equal(sent.u, url); assert.equal(sent.o.headers.authorization, 'Bearer k'); assert.deepEqual(JSON.parse(sent.o.body), { text: 'hi' });
});

test('the resorts we have pass their checks, and the checks catch what they should', async () => {
  assert.deepEqual(await problems(fileURLToPath(new URL('../../live-status', import.meta.url))), []);
  const root = mkdtempSync(`${tmpdir()}/live-`), dir = `${root}/resorts/ska-x`;
  mkdirSync(dir, { recursive: true });
  const put = (name, text) => writeFileSync(`${dir}/${name}`, typeof text === 'string' ? text : JSON.stringify(text));
  put('notes.md', '# X\nNot matched: Lift B'); assert.deepEqual(await problems(root), []);
  put('connector.json', SPEC); put('connector.js', CODE);
  put('fixture.json', { t, responses: [{ url: 'https://x.example/feed', status: 200, type: '', body: JSON.stringify(board()) }] });
  put('expected.json', { updatedAt: null, items: board().items }); assert.deepEqual(await problems(root), []);
  assert.equal(loadConnectors(`${root}/resorts`).get('ska-x').version.length, 12);
  put('expected.json', { updatedAt: null, items: [] }); assert.match((await problems(root))[0], /expected.json/);
  put('notes.md', `secret plj_${'a'.repeat(43)}`); assert.match((await problems(root))[0], /secret/);
  put('notes.md', '# X'); put('run.sh', 'x'); assert.match((await problems(root))[0], /run.sh/);
  mkdirSync(`${root}/resorts/ska-z`); symlinkSync('/etc/passwd', `${root}/resorts/ska-z/connector.js`); writeFileSync(`${root}/resorts/ska-z/connector.json`, '{}');
  assert.throws(() => loadConnector(`${root}/resorts/ska-z`, 'ska-z'), /plain/);
  assert.match((await problems(root, ['ska-z']))[0], /connector.js/);
});

test('names: written differently, the same one is found; what is not certain is never called sure', () => {
  for (const [a, b] of [['Pârtia nr. 3 Vânturiș', 'Vanturis 3'], ['Sesselbahn Hochalm II', 'Hochalm 2'], ['Télésiège de l’Aigle', 'Aigle'], ['Weiß Hang', 'Weisshang'], ['Fis Black', 'FIS']]) assert.ok(alike(a, b), `${a} / ${b}`);
  assert.equal(alike('Pârtia Vânturiș', 'Vanturis'), 'same'); assert.equal(alike('Hochalm II', 'Hochalm 2'), 'same');
  assert.equal(alike('Hochalm 1', 'Hochalm 2'), 'close'); assert.equal(alike('Panorama', 'Panorana'), 'close'); assert.equal(alike('Pista 3', 'Slope 3'), 'close');
  assert.equal(alike('Valea Dorului', 'Valea Soarelui'), null); assert.equal(alike('Sorica Nord', 'Sorica Sud'), null);
  const ours = [{ kind: 'lift', name: 'Carpat', type: 'gondola', ways: ['osm-way-1'] }, { kind: 'lift', name: 'Carpat', type: 'chair_lift', ways: ['osm-way-2'] }, { kind: 'slope', name: 'Carpat', type: 'downhill', ways: ['osm-way-3', 'osm-way-4'] }];
  const sure = (...items) => proposeMatches(items.map(([kind, name], i) => ({ id: String(i), kind, name })), ours).map((m) => m.sure?.ways[0] ?? null);
  assert.deepEqual(sure(['lift', 'Telescaun Carpat'], ['lift', 'Telegondola Carpat'], ['slope', 'Pârtia Carpat']), ['osm-way-2', 'osm-way-1', 'osm-way-3']);
  assert.deepEqual(sure(['lift', 'Carpat']), [null]);
  assert.deepEqual(sure(['slope', 'Carpat'], ['slope', 'Pârtia Carpat']), [null, null]);
  const items = [{ id: 'x', kind: 'lift', name: 'Carpat' }, { id: 'y', kind: 'slope', name: 'Dor' }];
  const { errors, doubts } = auditMatches(items, { x: ['osm-way-3', 'osm-way-1'], y: ['osm-way-1', 'osm-way-4', 'osm-way-99'] }, ours);
  assert.deepEqual(errors.map((e) => [e.id, e.ways[0]]), [['x', 'osm-way-3'], ['x', 'osm-way-1'], ['y', 'osm-way-1'], ['y', 'osm-way-1']]);
  assert.deepEqual(doubts.map((d) => [d.id, d.ways[0]]), [['y', 'osm-way-99'], ['y', 'osm-way-4']]);
});

test('a match that can\'t be right stays off the map and calls a repair', async () => {
  connectors.set('ska-x', { ...connector(), spec: { ...SPEC, items: { a: ['osm-way-7'], s: ['osm-way-8'] } } });
  await skiing(); await app.live.tick();
  const { items } = (await area()).snapshot;
  assert.deepEqual(items.map((i) => i.ways), [[], [], ['osm-way-8']]);
  assert.match((await job()).reason, /Lift A: not a lift on our map/);
});

test('a third party: named, with its age, and it counts for routing like the resort', async () => {
  const spec = { ...SPEC, thirdParty: 'Ski Portal' };
  assert.throws(() => checkSpec({ ...SPEC, thirdParty: ' ' }, 'ska-x'), /thirdParty/);
  await skiing();
  connectors.set('ska-x', { ...connector('v2'), spec });
  answer = { ...board(), updatedAt: new Date((rome(10, 35)) * 1000).toISOString() };
  await at(10, 40);
  const row = await area();
  assert.equal(row.closures.b, t + CLOSURE_S);
  assert.equal(row.snapshot.thirdParty, 'Ski Portal'); assert.equal(row.snapshot.updatedAt, rome(10, 35));
  assert.equal(row.snapshot.items[1].status, 'closed');
  answer = board(); await at(11, 15);
  assert.equal((await area()).snapshot.updatedAt, null); assert.equal((await area()).closures.b, t + CLOSURE_S);
});

test('a third party without a time: yesterday\'s open lifts are not known until one of them changes today', async () => {
  connectors.set('ska-x', { ...connector('v2'), spec: { ...SPEC, thirdParty: 'Ski Portal' } });
  await skiing(); await at(16, 0);
  const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
  const now = async () => { const { status } = await (await fetch(`${base}/api/live?area=ska-x`, { headers: { authorization: `Bearer ${token}` } })).json(); return [status.items.map((i) => i.status).join(), status.lifts.open]; };
  assert.deepEqual(await now(), ['open,closed,open', 1]);
  await at(24 + 8, 0); assert.deepEqual(await now(), ['unknown,closed,open', 0]);
  await at(24 + 8, 15); assert.deepEqual(await now(), ['unknown,closed,open', 0]);
  await app.live.ridden('ska-x', [{ liftId: 'osm-way-1', measuredAt: t, alone: true }]); assert.deepEqual(await now(), ['open,closed,open', 1]);
  await pool.query(`UPDATE live_areas SET ridden = '{}'`);
  answer = board('open', 'open'); await at(24 + 8, 30); assert.deepEqual(await now(), ['open,open,open', 2]);
  await at(24 + 8, 45); assert.deepEqual(await now(), ['open,open,open', 2]);
  // The resort's own board needs no such proof.
  connectors.set('ska-x', connector('v3')); await at(48 + 8, 0); assert.deepEqual(await now(), ['open,open,open', 2]);
});

test('a third party without a time: the same lifts as yesterday count from 10:00, also with only guests in the village', async () => {
  connectors.set('ska-x', { ...connector('v2'), spec: { ...SPEC, thirdParty: 'Ski Portal' } });
  const read = async (h, m) => { t = rome(h, m); await pool.query('UPDATE resort_stays SET seen_at = $1', [t]); const n = fetched; await app.live.tick(); return [fetched - n, !!(await area())?.snapshot?.carried]; };
  await skiing(); await at(16, 0); await pool.query('DELETE FROM locations'); await staying();
  assert.deepEqual(await read(24 + 8, 0), [1, true]);
  assert.deepEqual(await read(24 + 9, 15), [1, true]);
  assert.deepEqual(await read(24 + 9, 59), [0, true]);
  assert.deepEqual(await read(24 + 10, 0), [1, false]);
  assert.deepEqual(await read(24 + 10, 30), [0, false]);
  // The next morning starts anew. A skier's first look of the day, at noon, is believed at once.
  assert.deepEqual(await read(48 + 8, 0), [1, true]);
  await skiing(); await at(72 + 12, 0); assert.equal((await area()).snapshot.carried, undefined);
});

test('someone looking from elsewhere: a fresh answer at once, at most every half hour, by day, and never a job', async () => {
  const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
  const ask = async (area = 'ska-x') => { const n = fetched, { status } = await (await fetch(`${base}/api/live?area=${area}`, { headers: { authorization: `Bearer ${token}` } })).json(); return [fetched - n, status?.checkedAt ?? null]; };
  const look = (h, m) => { t = rome(h, m); return ask(); };
  // A resort we can't read yet stays that way.
  assert.deepEqual(await look(10, 0), [0, null]);
  connectors.set('ska-x', connector());
  assert.deepEqual(await look(6, 59), [0, null]);
  assert.deepEqual(await look(10, 0), [1, rome(10)]);
  assert.deepEqual(await look(10, 20), [0, rome(10)]);
  assert.deepEqual(await look(15, 20), [1, rome(15, 20)]);
  assert.deepEqual(await look(18, 0), [0, rome(15, 20)]);
  // Several at once: one request, and all get the new answer.
  t = rome(24 + 11); const n = fetched, all = await Promise.all([ask(), ask(), ask()]);
  assert.equal(fetched - n, 1); assert.deepEqual(all.map((x) => x[1]), [t, t, t]);
  // It broke: the old answer, no repair until skiers are there, and a site that asks us to wait gets its rest.
  refuse = new FetchError('not_allowed', 'no'); assert.deepEqual(await look(24 + 12, 0), [1, rome(24 + 11)]);
  refuse = new FetchError('http_429', 'slow down', 7200); assert.deepEqual(await look(24 + 12, 30), [1, rome(24 + 11)]); assert.deepEqual(await look(24 + 13, 30), [0, rome(24 + 11)]);
  assert.equal(await job(), undefined); assert.equal((await area()).here_at, null);
});

test('a thousand skiers there: one request', async () => {
  connectors.set('ska-x', connector());
  await pool.query(`INSERT INTO users (id, name) SELECT 'google:k' || n, 'k' FROM generate_series(1, 1000) n`);
  await pool.query(`INSERT INTO locations (user_id, lat, lon, paused, updated_at, area, day_start) SELECT 'google:k' || n, 45.05, 7.1, false, $1, 'ska-x', $1 FROM generate_series(1, 1000) n`, [t]);
  await Promise.all([app.live.tick(), app.live.tick(), app.live.tick()]);
  assert.equal(fetched, 1);
  await pool.query(`DELETE FROM locations; DELETE FROM users WHERE id LIKE 'google:k%'`);
});

test('only guests in the village: checks from 7:00 to 9:15, one after closing, none at night, no job at 22:00', async () => {
  const at = async (h, m) => { t = rome(h, m); await pool.query('UPDATE resort_stays SET seen_at = $1', [t]); const n = fetched; await app.live.tick(); return fetched - n; };
  await staying(); assert.equal(await at(22, 0), 0); assert.equal(await job(), undefined);
  connectors.set('ska-x', connector());
  const day = []; for (let m = 24 * 60; m < 48 * 60; m++) if (await at(0, m)) day.push(`${Math.floor(m / 60) - 24}:${String(m % 60).padStart(2, '0')}`);
  assert.deepEqual(day, ['7:00', '7:15', '7:30', '7:45', '8:00', '8:15', '8:30', '8:45', '9:00', '9:15', '17:00']);
  // Arriving at 8:07: at once. Someone last heard from two days ago isn't there.
  await pool.query('DELETE FROM live_areas'); assert.equal(await at(48 + 8, 7), 1);
  await pool.query('UPDATE resort_stays SET seen_at = $1', [t - 48 * 3600]); const n = fetched; t = rome(48 + 8, 30); await app.live.tick(); assert.equal(fetched, n);
});

test('a skier at 19:10 with an old answer: at once, again at 19:40, and nothing once they left', async () => {
  connectors.set('ska-x', connector()); await skiing(); await at(16, 0);
  const n = () => fetched; let before = n();
  await at(19, 10); assert.equal(n() - before, 1); await at(19, 39); assert.equal(n() - before, 1); await at(19, 40); assert.equal(n() - before, 2);
  await at(23, 59); await at(24, 29); assert.equal(n() - before, 4);
  before = n(); await at(26, 0, false); assert.equal(n(), before);
});

test('the clock is the resort\'s: summer time and other zones', () => {
  const at = (iso, tz) => contextAt(Date.parse(iso) / 1000, tz);
  assert.equal(at('2027-03-27T06:00:00Z', 'Europe/Rome').localTime, '07:00'); assert.equal(at('2027-03-28T05:00:00Z', 'Europe/Rome').localTime, '07:00');
  assert.deepEqual([at('2027-01-01T23:30:00Z', 'Europe/Bucharest').localDate, at('2027-01-01T23:30:00Z', 'America/Denver').localDate], ['2027-01-02', '2027-01-01']);
});

test('closed for good but still on the board: known, left out, and told to the routine', async () => {
  const closed = [{ name: '1 Pârtia Nouă', kind: 'slope' }], is = (name, kind = 'slope') => knownClosed({ name, kind }, closed);
  assert.ok(is('1 Partia Nouă')); assert.ok(is('Pârtia nouă')); assert.ok(!is('2 Partia Nouă')); assert.ok(!is('1 Partia Veche')); assert.ok(!is('1 Partia Nouă', 'lift'));
  await pool.query(`INSERT INTO closed_ways (way_id, area, note, at, name) VALUES (55, 'ska-x', 'gone', 1, 'Lift B')`);
  try {
    await skiing(); await app.live.tick();
    assert.deepEqual((await api('GET', calls[0].secret)).body.closedForGood, [{ name: 'Lift B', kind: null, ways: ['osm-way-55'] }]);
    connectors.set('ska-x', connector()); await at(10, 40);
    const { snapshot, closures } = await area();
    assert.deepEqual(snapshot.items.map((i) => i.id), ['a', 's']); assert.equal(snapshot.lifts.total, 1); assert.deepEqual(closures, {});
  } finally { await pool.query('DELETE FROM closed_ways'); }
});

test('after closing time an old "open" is gone, and yesterday\'s is not today\'s', () => {
  const hours = { area: '08:30-16:30', lifts: { a: '08:00-17:00' }, until: '2027-04-30' };
  const snapshot = { updatedAt: null, checkedAt: rome(16), thirdParty: null, items: ['a', 'b'].map((id) => ({ id, kind: 'lift', status: 'open' })).concat({ id: 's', kind: 'slope', status: 'open' }) };
  const at = (h, m, more = {}, snap = {}) => shownNow({ snapshot: { ...snapshot, ...snap }, closures: {}, hours, tz: 'Europe/Rome', t: rome(h, m), ...more });
  const all = (...x) => at(...x).map((i) => i.status).join();
  assert.equal(all(16, 29), 'open,open,open');
  assert.equal(all(16, 30), 'open,closed,unknown'); assert.equal(at(16, 30)[1].opens, '08:30');
  assert.equal(all(17, 0), 'closed,closed,unknown');
  assert.equal(all(20, 0, {}, { checkedAt: rome(20) }), 'closed,closed,unknown');
  // The resort itself said so after closing time, with the other lifts closed: an evening session. A third party's word isn't enough for that.
  const evening = { items: snapshot.items.with(0, { ...snapshot.items[0], status: 'closed' }) };
  assert.equal(all(20, 0, {}, { ...evening, updatedAt: rome(19) }), 'closed,open,open');
  assert.equal(all(20, 0, {}, { ...evening, updatedAt: rome(19), thirdParty: 'P' }), 'closed,closed,unknown');
  // Ischgl, 25 December 2026, 16:45: the time moves on by itself, and every lift still says open.
  assert.equal(all(16, 46, {}, { updatedAt: rome(16, 45) }), 'open,closed,unknown'); assert.equal(all(20, 0, {}, { updatedAt: rome(19) }), 'closed,closed,unknown');
  assert.equal(all(33, 0), 'unknown,unknown,unknown'); assert.equal(all(33, 0, { hours: null }), 'unknown,unknown,unknown');
  assert.equal(all(20, 0, { hours: null }), 'open,open,open');
  assert.equal(all(20, 0, { hours: { ...hours, until: '2026-12-21' } }), 'open,open,open');
  // Read just before opening: said for today. Before it opens it's still closed.
  assert.equal(all(8, 31, {}, { checkedAt: rome(8, 29) }), 'open,open,open'); assert.equal(all(8, 31, {}, { checkedAt: rome(8, 10) }), 'open,unknown,unknown');
  assert.equal(all(8, 29, {}, { checkedAt: rome(8, 28) }), 'open,closed,unknown');
  assert.throws(() => checkSpec({ ...SPEC, hours: { area: '16:30-08:30', until: '2027-04-30' } }, 'ska-x'), /hours/);
  // A timetable that changes during the season: a list, in order.
  const jan = { area: '09:00-16:15', until: '2027-01-29' }, feb = { area: '09:00-16:45', until: '2027-03-26' }, season = checkSpec({ ...SPEC, hours: [jan, feb] }, 'ska-x');
  assert.deepEqual(['2027-01-02', '2027-01-29', '2027-01-30', '2027-05-01'].map((d) => hoursOn(season, d)), [jan, jan, feb, feb]);
  assert.equal(hoursOn(SPEC, '2027-01-02'), null); assert.equal(hoursOn(undefined, '2027-01-02'), null); assert.equal(hoursOn({ hours: jan }, '2027-01-02'), jan);
  for (const hours of [[feb, jan], [], [jan, null]]) assert.throws(() => checkSpec({ ...SPEC, hours }, 'ska-x'), /hours/);
});

test('a board read before opening with nothing open says it is early, not that all is closed today', () => {
  const hours = { area: '08:30-16:30', until: '2027-04-30' }, closures = { a: rome(10), s: rome(10), s2: rome(10) };
  const items = [{ id: 'a', kind: 'lift', status: 'closed' }, { id: 's', kind: 'slope', status: 'closed' }, { id: 's2', kind: 'slope', status: 'closed' }];
  const at = (h, m, its = items, checkedAt = rome(7, 30)) => shownNow({ snapshot: { updatedAt: null, checkedAt, items: its }, closures, hours, tz: 'Europe/Rome', t: rome(h, m) }).map((i) => [i.status, !!i.closedUntil, i.opens ?? null]);
  assert.deepEqual(at(7, 40), [['closed', false, '08:30'], ['unknown', false, null], ['unknown', false, null]]);
  assert.deepEqual(at(8, 35), [['unknown', false, null], ['unknown', false, null], ['unknown', false, null]]);
  // Some slopes already open: the others are closed.
  assert.deepEqual(at(7, 40, items.with(1, { ...items[1], status: 'open' })).at(-1), ['closed', true, null]);
  assert.deepEqual(at(8, 50, items, rome(8, 45)), [['closed', true, null], ['closed', true, null], ['closed', true, null]]);
});

test('a ski day that starts counts someone there, also with sharing off: a resort without a connector goes to the routine', async () => {
  const start = (area, ts = t) => ({ category: 'recording', event: 'start', area, ts });
  t = rome(11);
  await app.live.dayStarted('google:1', start('ska-x', t - 5 * 3600)); // came in hours late: that day may be over
  await app.live.dayStarted('google:1', { ...start('ska-x'), event: 'day_finished' });
  await app.live.dayStarted('google:1', start('nowhere')); await app.live.dayStarted('google:1', start(null));
  await app.live.dayStarted(null, start('ska-x')); await app.live.dayStarted('google:pistio-test-a', start('ska-x'));
  await app.live.tick();
  assert.equal(await area(), undefined); assert.equal(calls.length, 0);
  await app.live.dayStarted('google:1', start('ska-x', t - 2000)); await app.live.tick(); // no signal for half an hour
  assert.equal(calls.length, 1);
  assert.ok(!JSON.stringify((await pool.query('SELECT * FROM live_areas')).rows).includes('google'));
});

/** A lift from the village (1000 m) to 1400, one on to 2000 and a slope up there; [more]: other ways on the map. */
const MOUNTAIN = (() => {
  const node = (id, h, lat) => ({ type: 'node', id, h, lat, lon: 25 }), way = (id, tags, ...nodes) => ({ type: 'way', id, tags, nodes });
  const nodes = [node(1, 1000, 45), node(2, 1400, 45.01), node(3, 1405, 45.0102), node(4, 2000, 45.03), node(5, 1995, 45.0302), node(6, 1700, 45.045), node(7, 1420, 45.0103), node(8, 1980, 45.0304), node(9, 1000, 45.06)];
  return (...more) => [...nodes, way(1, { aerialway: 'gondola' }, 1, 2), way(2, { aerialway: 'chair_lift' }, 3, 4), way(7, { 'piste:type': 'downhill' }, 5, 6), ...more.map((m) => way(...m))];
})();

test('a lift listed as closed that an open slope needs is not known', async () => {
  const of = (first, second, slope, more = []) => [{ id: 'a', kind: 'lift', status: first, ways: ['osm-way-1'] }, { id: 'b', kind: 'lift', status: second, ways: ['osm-way-2'] }, { id: 's', kind: 'slope', status: slope, ways: ['osm-way-7'] }, ...more];
  const doubts = (items, map = MOUNTAIN()) => [...doubtedLifts(items, map)];
  assert.deepEqual(doubts(of('open', 'closed', 'open')), ['b']);
  assert.deepEqual(doubts(of('open', 'closed', 'closed')), []);
  assert.deepEqual(doubts(of('open', 'hold', 'open')), []);
  assert.deepEqual(doubts(of('closed', 'closed', 'open')), [], 'no lift runs at all: ski touring');
  // Two ways up, and nobody can tell which one runs; one that isn't closed explains the slope.
  const third = [3, { aerialway: 'gondola' }, 7, 8], c = (status) => [{ id: 'c', kind: 'lift', status, ways: ['osm-way-3'] }];
  assert.deepEqual(doubts(of('open', 'closed', 'open', c('closed')), MOUNTAIN(third)), ['b', 'c']);
  assert.deepEqual(doubts(of('open', 'closed', 'open', c('unknown')), MOUNTAIN(third)), []);
  // A lift the list doesn't have, from the next valley.
  assert.deepEqual(doubts(of('open', 'closed', 'open'), MOUNTAIN([4, { aerialway: 'gondola' }, 9, 4])), []);
  // A drag lift only up there explains nothing. Without heights nobody knows the way down.
  assert.deepEqual(doubts(of('open', 'closed', 'open'), MOUNTAIN([5, { aerialway: 't-bar' }, 6, 5])), ['b']);
  assert.deepEqual(doubts(of('open', 'closed', 'open'), MOUNTAIN().map(({ h, ...e }) => e)), []);
});

test('the real case: Sinaia with only a slope at 2000 m and the two lifts from town open', () => {
  const { items } = JSON.parse(readFileSync(new URL('../../live-status/resorts/ska-249b71bbd0/connector.json', import.meta.url), 'utf8'));
  const { elements } = JSON.parse(readFileSync(new URL('../../shared/src/jvmTest/resources/sinaia-osm.json', import.meta.url), 'utf8'));
  const list = (...open) => Object.entries(items).map(([id, ways]) => ({ id, ways, kind: id.startsWith('lift-') ? 'lift' : 'slope', status: open.includes(id) ? 'open' : 'closed' }));
  assert.deepEqual([...doubtedLifts(list('Laptici_1', 'lift-3', 'lift-4'), elements)].sort(), ['lift-1', 'lift-12', 'lift-2']);
  assert.equal(doubtedLifts(list('Laptici_1', 'lift-2', 'lift-3', 'lift-4'), elements).size, 0);
  assert.equal(doubtedLifts(list('lift-3', 'lift-4'), elements).size, 0);
});

test('such a lift is shown as not known and stays in routes, unless it ran earlier that day', async () => {
  connectors.set('ska-x', connector()); mountain = MOUNTAIN();
  const { items } = SPEC; SPEC.items = { a: ['osm-way-1'], b: ['osm-way-2'], s: ['osm-way-7'] };
  try {
    const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
    const lift = async () => { const { status } = await (await fetch(`${base}/api/live?area=ska-x&here=1`, { headers: { authorization: `Bearer ${token}` } })).json(); return status?.items.find((i) => i.id === 'b'); };
    const read = async (h, b) => { t = rome(h); answer = board('open', b); await lift(); await app.live.tick(); return lift(); };
    assert.deepEqual(await read(10, 'closed'), { id: 'b', name: 'Lift B', kind: 'lift', status: 'unknown', ways: ['osm-way-2'] });
    assert.equal((await read(11, 'open')).status, 'open');
    const stopped = await read(12, 'closed');
    assert.equal(stopped.status, 'closed'); assert.ok(stopped.closedUntil > t);
    assert.equal((await read(13, 'closed')).status, 'closed');
  } finally { SPEC.items = items; mountain = null; }
});

test('a lift on two maps is told by the part that was read last enough', () => {
  const t = rome(12), part = (area, status, checkedAt) => ({ area, status: { source: area, thirdParty: null, updatedAt: null, checkedAt, stale: false, tz: 'Europe/Vienna', hours: null, failing: false, items: [{ id: 'a', name: 'A', kind: 'lift', status, ways: ['osm-way-1'] }] } });
  const { items, lifts } = together([part('old', 'closed', t - 4 * 3600), part('new', 'open', t)], t);
  assert.deepEqual(items.map((i) => [i.id, i.status]), [['new:a', 'open']]); assert.deepEqual(lifts, { open: 1, total: 1, mapped: 1 });
});

test('a list with a day but no time: its day goes along once it is over, and the connector judges its age', async () => {
  t = rome(10); const today = contextAt(t, SPEC.timeZone).localDate, before = new Date((t - 2 * 86400) * 1000).toISOString().slice(0, 10), items = board().items;
  const old = checkAnswer({ listDay: before, items }, SPEC, t);
  assert.equal(old.listDay, before); assert.equal(old.updatedAt, Date.parse(`${before}T12:00:00Z`) / 1000);
  const fresh = checkAnswer({ listDay: today, items }, SPEC, t);
  assert.equal(fresh.updatedAt, null); assert.ok(!('listDay' in fresh));
  assert.throws(() => checkAnswer({ listDay: 'yesterday', items }, SPEC, t), /listDay/);
});

test("Poiana Brașov's list of 2 days ago still counts and says its day, one of 4 days ago doesn't", async () => {
  const dir = new URL('../../live-status/resorts/ska-e057dafbfd/', import.meta.url), c = loadConnector(fileURLToPath(dir), 'ska-e057dafbfd');
  const body = JSON.parse(readFileSync(new URL('fixture.json', dir), 'utf8')).responses[0].body.replace(/\b\d\d-\d\d-20\d\d\b/g, '30-12-2026');
  const on = (day) => readBoard(c, { t: Date.parse(`${day}T12:16:00Z`) / 1000, get: async () => ({ url: c.spec.source, status: 200, type: 'text/html', body }) });
  const open = (a, kind) => a.items.filter((i) => i.kind === kind && i.status === 'open').length;
  const now = await on('2027-01-01'); assert.equal(now.listDay, '2026-12-30'); assert.ok(open(now, 'slope') > 0 && open(now, 'lift') > 0);
  const late = await on('2027-01-03'); assert.equal(open(late, 'slope') + open(late, 'lift'), 0);
});

test('Ski amadé is its parts put together: what we read there, and the routine for the others one by one', async () => {
  const AMADE = 'ska-53a8bb068a', [gastein, grossarl, graukogel, snow] = ['ska-8ebbe708c3', 'ska-fc89413ef2', 'ska-44685c4951', 'ska-ebc3833ff7'];
  const parts = [gastein, grossarl, graukogel, snow, 'ska-95848269aa'], hours = { [gastein]: { area: '08:30-16:00', until: '2027-01-31' }, [grossarl]: { area: '08:15-16:30', lifts: { a: '09:00-15:00' }, until: '2027-04-04' } };
  for (const p of parts) boxes.set(p, [46, 10, 46.1, 10.1]);
  for (const p of [gastein, grossarl]) connectors.set(p, { ...connector(), area: p, spec: { ...SPEC, area: p, source: `https://${p}.example/live`, hours: hours[p] } });
  try {
    const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
    const ask = async (more = '') => (await fetch(`${base}/api/live?area=${AMADE}${more}`, { headers: { authorization: `Bearer ${token}` } })).json();
    t = rome(10); answer = board();
    await app.live.dayStarted('google:1', { category: 'recording', event: 'start', area: AMADE, ts: t - 1930 });
    assert.ok((await area(AMADE)).here_at);
    const before = fetched; await app.live.tick();
    assert.equal(fetched, before + 2); assert.equal(calls.length, 1, 'one part at a time');
    await app.live.tick(); assert.equal(calls.length, 1);
    assert.equal((await ask('&here=1')).status.items.length, 4, 'what is on both maps is told once; lift B is on none');
    await pool.query(`UPDATE live_areas SET snapshot = replace(snapshot::text, 'osm-way-', 'osm-way-9')::jsonb WHERE area = $1`, [gastein]);
    const { area: id, read, status } = await ask('&here=1');
    assert.equal(id, AMADE); assert.equal(read, true);
    assert.equal(status.items.length, 6); assert.deepEqual(status.lifts, { open: 2, total: 4, mapped: 2 });
    assert.deepEqual(status.items.find((i) => i.id === `${grossarl}:a`), { id: `${grossarl}:a`, name: 'Lift A', kind: 'lift', status: 'open', ways: ['osm-way-1'] });
    assert.equal(status.hours.area, '08:15-16:30'); assert.equal(status.hours.until, '2027-01-31');
    assert.equal(status.hours.lifts[`${grossarl}:a`], '09:00-15:00'); assert.equal(status.hours.lifts[`${gastein}:a`], '08:30-16:00');
    // One part can't be read for hours: its lines aren't known, the other's stay.
    await pool.query(`UPDATE live_areas SET snapshot = jsonb_set(snapshot, '{checkedAt}', to_jsonb($2::float8)), closures = '{}' WHERE area = $1`, [gastein, t - 4 * 3600]);
    const later = (await ask('&here=1')).status;
    assert.equal(later.checkedAt, t); assert.equal(later.stale, false); assert.equal(later.source, `https://${grossarl}.example/live`);
    assert.equal(later.items.find((i) => i.id === `${gastein}:s`).status, 'unknown'); assert.equal(later.items.find((i) => i.id === `${grossarl}:s`).status, 'open');
  } finally { for (const p of parts) boxes.delete(p); await pool.query('DELETE FROM live_areas'); }
});

test('Courchevel is told by the board of Les 3 Vallées, only what is on its own map', async () => {
  const WHOLE = 'ska-68b126bc31', PART = 'ska-23365b5cea', OTHER = 'ska-13ba869607';
  for (const id of [WHOLE, PART, OTHER]) boxes.set(id, [46, 10, 46.1, 10.1]);
  connectors.set(WHOLE, { ...connector(), area: WHOLE, spec: { ...SPEC, area: WHOLE } });
  waysOn[PART] = new Map([[1, { aerialway: 'gondola' }]]); waysOn[OTHER] = new Map([[99, { aerialway: 'gondola' }]]);
  try {
    const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
    const ask = async (id, more = '') => (await fetch(`${base}/api/live?area=${id}${more}`, { headers: { authorization: `Bearer ${token}` } })).json();
    t = rome(10); answer = board();
    await ask(PART, '&here=1'); const before = fetched; await app.live.tick();
    assert.equal(fetched, before + 1); assert.equal(calls.length, 0, 'no routine for a part'); assert.ok((await area(WHOLE)).snapshot);
    const whole = await ask(WHOLE), part = await ask(PART);
    assert.ok(whole.status.items.length > 1);
    assert.equal(part.area, PART); assert.equal(part.read, true);
    assert.deepEqual(part.status.items.map((i) => i.ways), [['osm-way-1']]);
    assert.deepEqual(part.status.lifts, { open: 1, total: 1, mapped: 1 }); assert.deepEqual(part.status.slopes, { open: 0, total: 0, mapped: 0 });
    assert.equal((await ask(OTHER)).status, null, 'nothing of it on the board');
    assert.ok(app.live.known().includes(PART)); assert.deepEqual((await app.live.forPage(PART, t)).items.map((i) => [i.ways[0], i.was]), [['osm-way-1', 'open']]);
    t += 1900; assert.equal(await app.live.visit(PART, t), true, "its page has the whole's board read"); assert.equal(fetched, before + 2);
  } finally { for (const id of [WHOLE, PART, OTHER]) { boxes.delete(id); delete waysOn[id]; } await pool.query('DELETE FROM live_areas'); }
});

test('a skier nobody can see live starts the checks with the ski area alone, and is not written down', async () => {
  connectors.set('ska-x', connector());
  const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
  const ask = async (more) => (await fetch(`${base}/api/live?area=ska-x${more}`, { headers: { authorization: `Bearer ${token}` } })).json();
  t = rome(6); // before anyone's look has it read
  assert.deepEqual(await ask(''), { area: 'ska-x', now: t, read: true, status: null });
  await app.live.tick(); assert.equal(await area(), undefined);
  t = rome(10);
  await ask('&here=1'); await app.live.tick();
  const { status } = await ask('');
  assert.equal(status.lifts.open, 1); assert.equal(status.tz, 'Europe/Rome');
  assert.ok(!JSON.stringify((await pool.query('SELECT * FROM live_areas')).rows).includes('google'));
  assert.equal((await pool.query('SELECT count(*)::int AS n FROM locations')).rows[0].n, 0);
  // Half an hour without a word: nobody's there any more.
  const last = (await area()).last_try; t += 1900; await app.live.tick(); assert.equal((await area()).last_try, last);
});

test('a real ride opens a lift the board has closed, until the board says otherwise later', async () => {
  await skiing(); connectors.set('ska-x', connector()); answer = board('closed'); await app.live.tick();
  const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
  const lift = async () => (await (await fetch(`${base}/api/live?area=ska-x`, { headers: { authorization: `Bearer ${token}` } })).json()).status.items[0];
  assert.equal((await lift()).status, 'closed'); assert.ok((await lift()).closedUntil);
  const ride = (alone) => app.live.ridden('ska-x', [{ liftId: 'osm-way-1', measuredAt: t + 600, alone }]);
  await ride(false); assert.equal((await lift()).status, 'closed');
  await ride(true); t += 700;
  assert.equal((await lift()).status, 'open'); assert.equal((await lift()).closedUntil, undefined);
  await at(12, 0); assert.equal((await lift()).status, 'closed');
});

test('a board without numbers: the same name is the same, and two of ours by that name are never sure', () => {
  for (const [a, b] of [['Lăptici 1', '18 Lăptici 1'], ['Carp', '6 Carp'], ['6 Carp', '6 Carp'], ['Telegondola Carp', '4 Telegondola Carp']]) assert.equal(likeOurs(a, b), 'same', a);
  for (const [a, b] of [['5 Carp', '6 Carp'], ['Lăptici 2', '18 Lăptici 1'], ['18', '18 Lăptici 1'], ['Telescaun Valea Dorului', '12 Telescaun Dorului']]) assert.notEqual(likeOurs(a, b), 'same', a);
  const ours = [{ kind: 'slope', name: '6 Carp', ways: ['osm-way-1'] }, { kind: 'slope', name: 'Carp', ways: ['osm-way-2'] }], items = [{ id: 'c', name: 'Carp', kind: 'slope' }];
  assert.equal(proposeMatches(items, ours)[0].sure, null);
  assert.deepEqual(auditMatches(items, { c: ['osm-way-1'] }, ours).doubts, []);
});

test('a ski area with two ids has one board, whichever id the phone knows', async () => {
  const token = (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: '1' }) })).json()).token;
  for (const [folder, other] of [['ska-e057dafbfd', 'poiana-brasov'], ['madonna-di-campiglio', 'ska-fd830ae87b'], ['ska-e057dafbfd', 'osm-poiana-brașov-4558-2555']]) {
    connectors.set(folder, { ...connector(), spec: { ...connector().spec, area: folder } });
    const ask = async (id, q = '') => { const r = await fetch(`${base}/api/live?area=${id}${q}`, { headers: { authorization: `Bearer ${token}` } }); return { body: await r.json() }; };
    const before = fetched;
    await skiing('google:1', other); await skiing('google:2', folder);
    await app.live.tick();
    assert.equal(fetched, before + 1, 'read once for both');
    assert.deepEqual((await pool.query('SELECT area FROM live_areas WHERE area = ANY($1)', [[folder, other]])).rows.map((r) => r.area), [folder]);
    const a = await ask(folder), b = await ask(other);
    assert.equal(b.body.area, other);
    assert.ok(b.body.status.items.length);
    assert.deepEqual(b.body.status, a.body.status);
    await app.live.ridden(other, [{ liftId: 'osm-way-2', measuredAt: t, alone: true }]);
    await pool.query('DELETE FROM locations; UPDATE live_areas SET here_at = NULL, last_try = NULL');
    await ask(other, '&here=1');
    assert.equal(Number((await pool.query('SELECT here_at FROM live_areas WHERE area = $1', [folder])).rows[0].here_at), t);
    await app.live.tick();
    assert.equal(fetched, before + 2, 'someone there under the other id has it read');
    assert.equal(calls.length, 0, 'the routine is not called');
    await pool.query('DELETE FROM live_areas');
  }
});
