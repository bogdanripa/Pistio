// Meet-ups, against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { MEETUP_GRACE_S, MEETUP_MAX_QUEUED_S, MEETUP_RETENTION_S, MEETUP_TTL_S } from '../meetups.js';

let pool, server, base, handle;
let pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens, msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name, email: null }; };
const logs = [];
const origLog = console.log;

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool); // twice: a restart keeps everything
  handle = createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} }, dayStartTiming: { sweepMs: 0 },
    messageLimit: createRateLimiter({ max: 3, windowMs: 3600 * 1000 }), env: {},
  });
  server = http.createServer(handle);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
  console.log = (...a) => { logs.push(a.join(' ')); };
});
after(async () => { console.log = origLog; server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, { method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const settle = () => new Promise((r) => setTimeout(r, 200));
const nowS = () => Date.now() / 1000;
let n = 0;
const mid = () => `meet-${Date.now().toString(36)}-${(n++).toString().padStart(4, '0')}`;
const q = (t, p) => pool.query(t, p);
const befriend = (a, b) => q(`INSERT INTO friendships (user_id, friend_id, since) VALUES ($1, $2, 0), ($2, $1, 0) ON CONFLICT DO NOTHING`, [a, b]);
const at = (who, more = {}) => {
  const l = { lat: 46.23, lon: 10.82, area: 'madonna-di-campiglio', paused: false, activity: 'STOPPED', updated_at: nowS() - 20, ...more };
  return q(`INSERT INTO locations (user_id, lat, lon, area, paused, activity, updated_at) VALUES ($1, $2, $3, $4, $5, $6, $7)
            ON CONFLICT (user_id) DO UPDATE SET lat = $2, lon = $3, area = $4, paused = $5, activity = $6, updated_at = $7`,
  [who, l.lat, l.lon, l.area, l.paused, l.activity, l.updated_at]);
};
const graffer = { lat: 46.2305, lon: 10.8735, name: 'Rifugio Graffer', kind: 'poi', ref: 'n123' };
const make = (token, people, more = {}) => call('POST', '/api/meetups', token, { id: mid(), destination: graffer, area: 'madonna-di-campiglio', people, at: nowS(), ...more });
const mine = async (token) => (await call('GET', '/api/shares', token)).body.meetUps;
const answer = (token, id, status) => call('POST', `/api/meetups/${id}/answer`, token, { status });
const phone = (token, who, more = {}) => call('PUT', '/api/push-token', token, { token: who.repeat(64).slice(0, 64), platform: 'ios', env: 'production', lang: 'en', ...more });

/** Ana's friends are Bob and Cora, who share a group with her; Dan is nobody's. All but Dan are at Madonna. */
async function crew(p) {
  const id = (x) => `google:${p}-${x}`;
  const t = {};
  for (const [k, name] of [['a', 'Ana Pop'], ['b', 'Bob'], ['c', 'Cora'], ['d', 'Dan']]) t[k] = await signIn(`${p}-${k}`, name);
  await befriend(id('a'), id('b')); await befriend(id('a'), id('c'));
  for (const k of ['a', 'b', 'c', 'd']) await at(id(k));
  pushes = [];
  return { id, t };
}

test('everyone asked gets the place, answers, and it ends once all who come are there', async () => {
  const { id, t } = await crew('one');
  const mId = mid();
  const r = await make(t.a, [id('b'), id('c'), id('d')], { id: mId });
  assert.deepEqual(r.body, { ok: true, people: 2 }); // Dan isn't her friend
  const [b] = await mine(t.b);
  assert.deepEqual([b.id, b.owner.name, b.mine, b.status, b.ended, b.destination], [mId, 'Ana Pop', false, 'asked', false, graffer]);
  // Bob and Cora aren't friends, so he doesn't learn that she's asked.
  assert.deepEqual(b.people.map((p) => [p.name, p.status]), [['Ana Pop', 'going']]);
  assert.deepEqual(await mine(t.d), []);
  assert.equal((await answer(t.d, mId, 'going')).status, 404);
  assert.equal((await answer(t.b, mId, 'dance')).status, 400);

  await answer(t.b, mId, 'going'); await answer(t.c, mId, 'declined');
  const [a] = await mine(t.a);
  assert.deepEqual([a.mine, a.status], [true, 'going']);
  assert.deepEqual(a.people.map((p) => [p.name, p.status]), [['Bob', 'going'], ['Cora', 'declined']]);
  await answer(t.a, mId, 'here');
  assert.equal((await mine(t.a))[0].ended, false);
  await answer(t.b, mId, 'here');
  assert.equal((await mine(t.a))[0].ended, true); // Cora said no: nobody waits for her
  assert.equal((await answer(t.c, mId, 'going')).status, 404);

  await q('UPDATE meet_ups SET ended_at = ended_at - $2 WHERE id = $1', [mId, MEETUP_GRACE_S + 5]);
  assert.deepEqual(await mine(t.a), []);
  assert.ok(logs.some((l) => l.includes('meet-up: made')));
  assert.ok(!logs.some((l) => /Graffer|Ana|Bob/.test(l)));
});

test('only people at the same ski area are asked, also with their location off', async () => {
  const { id, t } = await crew('two');
  await at(id('b'), { paused: true });
  await at(id('c'), { lat: 45.5, lon: 25.5, area: 'sinaia' });
  assert.equal((await make(t.a, [id('b'), id('c')])).body.people, 1);
  assert.equal((await mine(t.b)).length, 1);
  assert.deepEqual(await mine(t.c), []);
  assert.equal((await make(t.a, [id('c')])).status, 403);
  await at(id('b'), { updated_at: nowS() - 13 * 3600 });
  assert.equal((await make(t.a, [id('b')])).status, 403);
});

test('a retry is one meet-up; a new one replaces the old; bad, stale and too many are turned down', async () => {
  const { id, t } = await crew('three');
  const first = { id: mid() };
  await make(t.a, [id('b')], first);
  assert.deepEqual((await make(t.a, [id('b')], first)).body, { ok: true, people: 1 });
  assert.equal((await make(t.b, [id('a')], first)).status, 409);
  assert.equal((await make(t.a, [])).status, 400);
  assert.equal((await make(t.a, [id('a')])).status, 400);
  assert.equal((await make(t.a, [id('b')], { destination: { name: 'x' } })).status, 400);
  assert.equal((await make(t.a, [id('b')], { destination: { ...graffer, name: 'kill yourself' } })).status, 422);
  assert.equal((await make(t.a, [id('b')], { at: nowS() - MEETUP_MAX_QUEUED_S - 5 })).status, 410);
  const second = { id: mid() };
  await make(t.a, [id('b')], second);
  assert.deepEqual((await mine(t.b)).map((m) => [m.id, m.ended]), [[second.id, false], [first.id, true]]);
  await make(t.a, [id('b')]);
  assert.equal((await make(t.a, [id('b')])).status, 429);
});

test('only its owner calls it off; blocking hides it; old ones are deleted', async () => {
  const { id, t } = await crew('four');
  const m = { id: mid() };
  await make(t.a, [id('b'), id('c')], m);
  assert.equal((await call('POST', `/api/meetups/${m.id}/end`, t.b)).status, 404);
  await q('INSERT INTO blocks (user_id, blocked_id, at) VALUES ($1, $2, 0)', [id('c'), id('a')]);
  assert.deepEqual(await mine(t.c), []);
  assert.deepEqual((await mine(t.a))[0].people.map((p) => p.name), ['Bob']);
  assert.equal((await call('POST', `/api/meetups/${m.id}/end`, t.a)).status, 200);
  assert.equal((await mine(t.b))[0].ended, true);
  assert.equal(await handle.meetUps.purge(nowS()), 0);
  assert.ok(await handle.meetUps.purge(nowS() + MEETUP_TTL_S + MEETUP_RETENTION_S + 5) >= 1);
  assert.equal((await q('SELECT 1 FROM meet_up_people')).rowCount, 0);
});

test('they hear it in their language, without a sound on a run, and not with messages off', async () => {
  const { id, t } = await crew('five');
  await phone(t.b, 'b', { lang: 'ro' }); await phone(t.c, 'c');
  await at(id('c'), { activity: 'SKIING' });
  await make(t.a, [id('b'), id('c')]);
  await settle();
  const to = (k) => pushes.find((p) => p.tokens[0].user_id === id(k) || p.tokens[0].token.startsWith(k)).msg;
  assert.equal(to('b').title, 'Loc de întâlnire: Rifugio Graffer');
  assert.ok(to('b').body.startsWith('Ana Pop '));
  assert.equal(to('b').quiet, false);
  assert.equal(to('b').data.kind, 'meet_up');
  assert.equal(to('c').title, 'Meeting point: Rifugio Graffer');
  assert.equal(to('c').quiet, true);
  pushes = [];
  await call('PUT', '/api/notifications', t.b, { messages: false });
  await make(t.a, [id('b')]);
  await settle();
  assert.deepEqual(pushes, []);
});

test("a group's meet-up is in the group's chat, for everyone in it, without a second push", async () => {
  const { id, t } = await crew('six');
  await phone(t.b, 'b');
  const g = (await call('POST', '/api/groups', t.a, { name: 'Crew', memberIds: [id('b'), id('c')] })).body;
  const groupId = g.id || g.group?.id;
  assert.ok(groupId, JSON.stringify(g));
  await at(id('c'), { lat: 45.5, lon: 25.5, area: 'sinaia' }); // elsewhere: not asked, but reads the chat
  await settle(); pushes = [];
  const first = { id: mid(), groupId };
  await make(t.a, [id('b'), id('c')], first);
  await make(t.a, [id('b'), id('c')], first);
  await settle();
  assert.deepEqual(pushes.map((p) => p.msg.data), [{ kind: 'meet_up', id: first.id, groupId }]);
  for (const k of ['a', 'b', 'c']) {
    const lines = (await call('GET', '/api/social?chat=1', t[k])).body.groupMessages;
    assert.deepEqual(lines.map((m) => [m.id, m.fromId, m.groupId, m.code, m.place, m.placeKind, m.lat, m.lon]),
      [[`mu_${first.id}`, id('a'), groupId, 'meet_at', 'Rifugio Graffer', 'hut', graffer.lat, graffer.lon]], k);
  }
  // A group I'm not in: the meet-up goes out, the chat stays as it was.
  assert.equal((await make(t.d, [id('a')], { groupId })).status, 403);
  await befriend(id('d'), id('b'));
  assert.equal((await make(t.d, [id('b')], { groupId })).body.ok, true);
  assert.equal((await q('SELECT 1 FROM group_messages')).rowCount, 1);
});
