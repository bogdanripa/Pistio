// One-tap messages between friends, against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { messageText, stillSince, CODES, MAX_QUEUED_S, MESSAGE_RETENTION_S, messageRoutes } from '../messages.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base;
const pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens: tokens.map((t) => t.token), msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t, provider) => {
  const [sub, name] = t.split('|');
  return { id: `${provider === 'apple' ? 'apple' : 'google'}:${sub}`, name: name || 'Skier', email: null };
};
const logs = [];
const origLog = console.log;

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  server = http.createServer(createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0 },
    messageLimit: createRateLimiter({ max: 6, windowMs: 3600 * 1000 }),
    env: { PISTIO_REVIEW_EMAIL: 'review@pistio.app', PISTIO_REVIEW_PASSWORD: 'test-only' },
  }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
  console.log = (...a) => { logs.push(a.join(' ')); origLog(...a); };
});
after(async () => { console.log = origLog; server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, {
    method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const settle = () => new Promise((r) => setTimeout(r, 150));
const nowS = () => Date.now() / 1000;
const befriend = (a, b) => pool.query(
  `INSERT INTO friendships (user_id, friend_id, since, via_invite) VALUES ($1, $2, 0, 'x'), ($2, $1, 0, 'x') ON CONFLICT DO NOTHING`, [a, b]);
let n = 0;
const mid = () => `msg-${Date.now().toString(36)}-${(n++).toString().padStart(4, '0')}`;

test('words in both languages, with places and ETAs; every code has words', () => {
  assert.equal(messageText({ code: 'you_ok' }, 'en'), 'You OK? 🙂');
  assert.equal(messageText({ code: 'you_ok' }, 'ro'), 'Ești OK? 🙂');
  assert.equal(messageText({ code: 'wait_for_me', place: 'Fortini', placeKind: 'lift_bottom' }, 'en'), 'Wait for me at the bottom of Fortini');
  assert.equal(messageText({ code: 'wait_for_me', place: 'Fortini', placeKind: 'lift_bottom' }, 'ro'), 'Așteaptă-mă jos la Fortini');
  // A hut whose name already starts with "la" (same rule as the apps).
  assert.equal(messageText({ code: 'wait_for_me', place: "La ceaunu' crăpat", placeKind: 'hut' }, 'ro'), "Așteaptă-mă La ceaunu' crăpat");
  assert.equal(messageText({ code: 'wait_for_me', place: 'Lacul Bâlea', placeKind: 'hut' }, 'ro'), 'Așteaptă-mă la Lacul Bâlea');
  assert.equal(messageText({ code: 'ill_wait', place: 'Cabana', placeKind: 'hut' }, 'en'), "I'll wait for you at Cabana");
  assert.equal(messageText({ code: 'on_my_way', etaMin: 6 }, 'en'), 'On my way · ~6 min');
  assert.equal(messageText({ code: 'eta_min', eta_min: 4 }, 'ro'), 'În ~4 min');
  assert.equal(messageText({ code: 'meet_at', place: 'Fortini', placeKind: 'lift_top' }, 'en'), 'Meet at the top of Fortini?');
  assert.equal(messageText({ code: 'lunch', place: 'Cabana', placeKind: 'hut' }, 'ro'), 'Mâncăm la Cabana?');
  for (const c of CODES) for (const l of ['en', 'ro']) assert.ok(messageText({ code: c }, l), `${c}/${l}`);
});

test('still since: kept while stopped on the spot, reset when moving or after a pause', () => {
  const p = { lat: 46.2, lon: 10.8, activity: 'STOPPED', paused: false, still_since: 1000 };
  assert.equal(stillSince(p, { lat: 46.2001, lon: 10.8, activity: 'STOPPED', at: 1200 }), 1000);
  assert.equal(stillSince(p, { lat: 46.21, lon: 10.8, activity: 'STOPPED', at: 1200 }), 1200);
  assert.equal(stillSince(p, { lat: 46.2, lon: 10.8, activity: 'SKIING', at: 1200 }), null);
  assert.equal(stillSince({ ...p, paused: true }, { lat: 46.2, lon: 10.8, activity: 'STOPPED', at: 1200 }), 1200);
  assert.equal(stillSince(undefined, { lat: 46.2, lon: 10.8, activity: 'STOPPED', at: 1200 }), 1200);
});

test('friends only; delivered by push (quiet mid-run, "Need help" rings); in /api/social; idempotent; no GPS in logs', async () => {
  const bogdan = await signIn('qm-b', 'Bogdan');
  const sergiu = await signIn('qm-s', 'Sergiu');
  const stranger = await signIn('qm-x', 'Stranger');
  await befriend('google:qm-b', 'google:qm-s');
  await call('PUT', '/api/push-token', sergiu, { token: 's'.repeat(64), platform: 'ios', env: 'production', lang: 'ro' });
  await call('PUT', '/api/push-token', bogdan, { token: 'b'.repeat(64), platform: 'android', lang: 'en' });

  // Not friends: refused (the phone drops it, 403 isn't retried).
  assert.equal((await call('POST', '/api/messages', stranger, { id: mid(), toId: 'google:qm-s', code: 'you_ok' })).status, 403);
  // Unknown code or bad id.
  assert.equal((await call('POST', '/api/messages', bogdan, { id: mid(), toId: 'google:qm-s', code: 'hello there' })).status, 400);
  assert.equal((await call('POST', '/api/messages', bogdan, { id: 'x', toId: 'google:qm-s', code: 'you_ok' })).status, 400);
  assert.equal((await call('POST', '/api/messages')).status, 401);

  // Sergiu is skiing: "You OK?" lands quietly, in Romanian.
  await call('PUT', '/api/location', sergiu, { lat: 46.22, lon: 10.83, activity: 'SKIING', area: 'madonna' });
  pushes.length = 0; logs.length = 0;
  const id = mid();
  const sent = await call('POST', '/api/messages', bogdan, { id, toId: 'google:qm-s', code: 'you_ok', lat: 46.2201, lon: 10.8302, at: nowS() - 30 });
  assert.equal(sent.status, 200);
  assert.equal(sent.body.message.code, 'you_ok');
  await settle();
  assert.equal(pushes.length, 1);
  assert.deepEqual(pushes[0].tokens, ['s'.repeat(64)]);
  assert.equal(pushes[0].msg.title, 'Bogdan');
  assert.equal(pushes[0].msg.body, 'Ești OK? 🙂');
  assert.equal(pushes[0].msg.quiet, true);
  assert.equal(pushes[0].msg.data.kind, 'friend_message');
  assert.equal(pushes[0].msg.data.id, id);
  assert.equal(pushes[0].msg.data.fromId, 'google:qm-b');
  assert.ok(Object.values(pushes[0].msg.data).every((v) => typeof v === 'string'), 'push data is strings only (FCM)');
  // How many phones it was for and how many took it: that's how we see that notifications work.
  assert.ok(logs.some((l) => l.startsWith('push: message') && l.includes('"phones":1,"sent":1,"gone":0,"failed":0')), logs.join(' '));
  // Nothing about where in the logs.
  const mine = logs.filter((l) => l.includes('message:'));
  assert.equal(mine.length, 1);
  assert.ok(!/46\.22|10\.83|lat|lon/.test(mine.join(' ')), mine.join(' '));

  // A retry of the same id (the answer was lost) is not a second message.
  pushes.length = 0;
  assert.equal((await call('POST', '/api/messages', bogdan, { id, toId: 'google:qm-s', code: 'you_ok' })).status, 200);
  await settle();
  assert.equal(pushes.length, 0);
  // …and nobody else can reuse it.
  assert.equal((await call('POST', '/api/messages', sergiu, { id, toId: 'google:qm-b', code: 'ok' })).status, 409);

  // "Need help" always rings, even while I'm skiing.
  await call('PUT', '/api/location', bogdan, { lat: 46.22, lon: 10.83, activity: 'LIFT', area: 'madonna' });
  const help = await call('POST', '/api/messages', sergiu, { id: mid(), toId: 'google:qm-b', code: 'need_help', replyTo: id, place: 'Red 53', placeKind: 'way' });
  assert.equal(help.status, 200);
  await settle();
  assert.equal(pushes.length, 1);
  assert.equal(pushes[0].msg.quiet, false);
  assert.equal(pushes[0].msg.body, 'Need help');
  assert.equal(pushes[0].msg.data.urgent, '1');
  assert.equal(pushes[0].msg.data.replyTo, id);

  // Both phones see the conversation on the next sync.
  for (const t of [bogdan, sergiu]) {
    const s = await call('GET', '/api/social', t);
    assert.deepEqual(s.body.messages.map((m) => m.code), ['you_ok', 'need_help']);
    assert.equal(s.body.messages[0].lat, 46.2201);
    assert.equal(s.body.messages[1].placeKind, 'way');
  }
  // The stranger sees none of it.
  assert.deepEqual((await call('GET', '/api/social', stranger)).body.messages, []);

  // Unfriended: old messages leave the sync, new ones are refused.
  await pool.query(`DELETE FROM friendships WHERE user_id IN ('google:qm-b', 'google:qm-s')`);
  assert.deepEqual((await call('GET', '/api/social', bogdan)).body.messages, []);
  assert.equal((await call('POST', '/api/messages', bogdan, { id: mid(), toId: 'google:qm-s', code: 'eta' })).status, 403);
});

test('queued offline too long: refused; rate limit; retention purge', async () => {
  const a = await signIn('qm-a', 'Ana');
  await signIn('qm-m', 'Mihai');
  await befriend('google:qm-a', 'google:qm-m');
  const old = await call('POST', '/api/messages', a, { id: mid(), toId: 'google:qm-m', code: 'eta', at: nowS() - MAX_QUEUED_S - 60 });
  assert.equal(old.status, 410);
  // A message queued a while: kept with the time it was tapped.
  const late = await call('POST', '/api/messages', a, { id: mid(), toId: 'google:qm-m', code: 'eta', at: nowS() - 1200 });
  assert.equal(late.status, 200);
  assert.ok(Math.abs(late.body.message.at - (nowS() - 1200)) < 5);
  // A time in the future is "now".
  const future = await call('POST', '/api/messages', a, { id: mid(), toId: 'google:qm-m', code: 'ok', at: nowS() + 3600 });
  assert.ok(future.body.message.at <= nowS() + 1);
  let last = 200;
  for (let i = 0; i < 6; i++) last = (await call('POST', '/api/messages', a, { id: mid(), toId: 'google:qm-m', code: 'ok' })).status;
  assert.equal(last, 429);

  await pool.query(`UPDATE quick_messages SET created_at = created_at - $1 WHERE from_id = 'google:qm-a'`, [MESSAGE_RETENTION_S + 10]);
  const routes = messageRoutes({ q: (t, p) => pool.query(t, p), now: nowS, push, limit: () => true });
  assert.ok(await routes.purge() >= 3);
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM quick_messages WHERE from_id = 'google:qm-a'`)).rows[0].n, 0);
});

test('friends see how long someone has stood still', async () => {
  const a = await signIn('qm-st-a', 'Ana');
  const b = await signIn('qm-st-b', 'Bogdan');
  await befriend('google:qm-st-a', 'google:qm-st-b');
  const t0 = nowS();
  await call('PUT', '/api/location', a, { lat: 46.22, lon: 10.83, activity: 'STOPPED', area: 'madonna', at: t0 - 200 });
  await call('PUT', '/api/location', a, { lat: 46.2201, lon: 10.8301, activity: 'STOPPED', area: 'madonna', at: t0 - 20 });
  await call('PUT', '/api/location', b, { lat: 46.22, lon: 10.83, activity: 'SKIING', area: 'madonna' });
  const f = (await call('GET', '/api/locations', b)).body.friends.find((x) => x.id === 'google:qm-st-a');
  assert.ok(Math.abs(f.stillSince - (t0 - 200)) < 2, `stillSince ${f.stillSince}`);
  await call('PUT', '/api/location', a, { lat: 46.21, lon: 10.83, activity: 'SKIING', area: 'madonna' });
  const g = (await call('GET', '/api/locations', b)).body.friends.find((x) => x.id === 'google:qm-st-a');
  assert.equal(g.stillSince, undefined);
});
