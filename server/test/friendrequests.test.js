// Friend requests, against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { emailHash, pushText, isSkiing, looksLikeEmail } from '../friendrequests.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base;
const pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens: tokens.map((t) => t.token), msg }); return { sent: tokens.length, gone: tokens.filter((t) => t.token.startsWith('dead')).map((t) => t.token), skipped: 0 }; } };

// Fake identity: the "ID token" is "<sub>|<name>|<email>".
const verify = async (t, provider) => {
  const [sub, name, email] = t.split('|');
  return { id: `${provider === 'apple' ? 'apple' : 'google'}:${sub}`, name: name || 'Skier', email: email || null };
};

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  server = http.createServer(createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    emailLookupLimit: createRateLimiter({ max: 4, windowMs: 3600 * 1000 }),
    env: { PISTIO_REVIEW_EMAIL: 'review@pistio.app', PISTIO_REVIEW_PASSWORD: 'test-only' },
  }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, {
    method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name, email) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}|${email || ''}` })).body.token;
const settle = () => new Promise((r) => setTimeout(r, 50));
/** Pushes go out after the answer: waits for what they leave behind, however slow the machine (5 s at most). */
const until = async (done) => { for (const end = Date.now() + 5000; !(await done()) && Date.now() < end;) await settle(); };
/** They skied at [area] today. */
const skiedAt = (id, area) => pool.query(
  `INSERT INTO ski_visits (user_id, area, lat, lon, day, season, first_at)
   VALUES ($1, $2, 46, 10, $3, 's', extract(epoch from now())) ON CONFLICT DO NOTHING`, [id, area, new Date().toISOString().slice(0, 10)]);

test('helpers: email check, hash, push words, quiet while skiing', () => {
  assert.ok(looksLikeEmail(' Sergiu@Example.com '));
  assert.ok(!looksLikeEmail('sergiu'));
  assert.equal(emailHash('A@B.co'), emailHash(' a@b.co'));
  assert.notEqual(emailHash('a@b.co'), emailHash('a@b.co', 'salt'));
  assert.equal(emailHash('nope'), null);
  assert.equal(pushText('request', 'Bogdan', 'ro').title, 'Bogdan vrea să fiți prieteni');
  assert.equal(pushText('request', 'Bogdan', 'en').title, 'Bogdan wants to be your friend');
  assert.equal(pushText('accepted', 'Sergiu', 'en').title, 'Sergiu accepted your friend request');
  assert.equal(pushText('accepted', 'Sergiu', 'ro').title, 'Sergiu ți-a acceptat cererea de prietenie');
  assert.ok(isSkiing({ activity: 'SKIING', paused: false, updated_at: 1000 }, 1100));
  assert.ok(!isSkiing({ activity: 'STOPPED', paused: false, updated_at: 1000 }, 1100));
  assert.ok(!isSkiing({ activity: 'LIFT', paused: false, updated_at: 1000 }, 5000));
});

test('people you skied near: same area, same day; not strangers elsewhere, not friends', async () => {
  const bogdan = await signIn('b1', 'Bogdan', 'bogdan@example.com');
  const sergiu = await signIn('s1', 'Sergiu', 'sergiu@example.com');
  await signIn('x1', 'Stranger');
  await skiedAt('google:b1', 'campiglio');
  await skiedAt('google:s1', 'campiglio');
  await skiedAt('google:x1', 'poiana');
  const all = await call('GET', '/api/friend-requests/people', bogdan);
  assert.equal(all.status, 200);
  assert.deepEqual(all.body.people.map((p) => p.name), ['Sergiu']);
  assert.equal(all.body.people[0].requested, false);
  assert.deepEqual((await call('GET', '/api/friend-requests/people?q=ser', bogdan)).body.people.map((p) => p.id), ['google:s1']);
  assert.deepEqual((await call('GET', '/api/friend-requests/people?q=zzz', bogdan)).body.people, []);
  // Someone not near me can't be asked by id.
  assert.equal((await call('POST', '/api/friend-requests', bogdan, { toId: 'google:x1' })).status, 404);
  assert.equal((await call('GET', '/api/friend-requests/people')).status, 401);
  assert.ok(sergiu);
});

test('request, push, in-app list on both sides, accept makes friends both ways', async () => {
  const bogdan = await signIn('b1', 'Bogdan');
  const sergiu = await signIn('s1', 'Sergiu');
  await call('PUT', '/api/push-token', sergiu, { token: 'sergiu-phone', platform: 'ios', env: 'sandbox', lang: 'ro' });
  await call('PUT', '/api/push-token', bogdan, { token: 'bogdan-phone', platform: 'android' });
  pushes.length = 0;
  const sent = await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' });
  assert.equal(sent.body.status, 'sent');
  assert.equal(sent.body.request.to.name, 'Sergiu');
  // Asking twice is the same request.
  const again = await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' });
  assert.equal(again.body.request.id, sent.body.request.id);
  await settle();
  assert.equal(pushes.length, 1);
  assert.deepEqual(pushes[0].tokens, ['sergiu-phone']);
  assert.equal(pushes[0].msg.title, 'Bogdan vrea să fiți prieteni');
  assert.equal(pushes[0].msg.data.kind, 'friend_request');

  // Sergiu sees it whenever he opens the app (no push needed): in /api/social and /api/friend-requests.
  const social = (await call('GET', '/api/social', sergiu)).body;
  assert.deepEqual(social.incoming.map((r) => r.from.name), ['Bogdan']);
  assert.deepEqual(social.outgoing, []);
  assert.deepEqual(social.friends, []);
  const mine = (await call('GET', '/api/friend-requests', bogdan)).body;
  assert.deepEqual(mine.outgoing.map((r) => r.to.name), ['Sergiu']);
  assert.equal((await call('GET', '/api/friend-requests/people', bogdan)).body.people[0].requested, true);

  // Only Sergiu can answer it.
  assert.equal((await call('POST', `/api/friend-requests/${sent.body.request.id}/accept`, bogdan)).status, 404);
  pushes.length = 0;
  const ok = await call('POST', `/api/friend-requests/${sent.body.request.id}/accept`, sergiu);
  assert.equal(ok.status, 200);
  assert.equal(ok.body.friend.name, 'Bogdan');
  assert.deepEqual(ok.body.friends.map((f) => f.name), ['Bogdan']);
  assert.deepEqual(ok.body.incoming, []);
  assert.deepEqual((await call('GET', '/api/social', bogdan)).body.friends.map((f) => f.name), ['Sergiu']);
  assert.deepEqual((await call('GET', '/api/social', bogdan)).body.outgoing, []);
  await settle();
  assert.deepEqual(pushes.map((p) => [p.tokens[0], p.msg.data.kind]), [['bogdan-phone', 'friend_accepted']]);
  assert.equal(pushes[0].msg.title, 'Sergiu accepted your friend request');
  // In-app too (the push may never arrive): Bogdan's app shows it once, then marks it seen.
  const after = (await call('GET', '/api/social', bogdan)).body;
  assert.deepEqual(after.accepted.map((r) => [r.id, r.to.name]), [[sent.body.request.id, 'Sergiu']]);
  assert.deepEqual((await call('GET', '/api/social', sergiu)).body.accepted, []);
  await call('POST', `/api/friend-requests/${sent.body.request.id}/seen`, sergiu); // not his: no effect
  assert.equal((await call('GET', '/api/social', bogdan)).body.accepted.length, 1);
  const seen = await call('POST', `/api/friend-requests/${sent.body.request.id}/seen`, bogdan);
  assert.deepEqual(seen.body.accepted, []);
  assert.deepEqual((await call('GET', '/api/social', bogdan)).body.accepted, []);
  // Answered: can't be answered again; asking a friend says so.
  assert.equal((await call('POST', `/api/friend-requests/${sent.body.request.id}/decline`, sergiu)).status, 404);
  assert.equal((await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' })).body.status, 'already_friends');
  await call('DELETE', '/api/friends/google:s1', bogdan);
});

test('decline: gone for both, and asking again within a week is quiet', async () => {
  const bogdan = await signIn('b1', 'Bogdan');
  const sergiu = await signIn('s1', 'Sergiu');
  const sent = (await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' })).body;
  const no = await call('POST', `/api/friend-requests/${sent.request.id}/decline`, sergiu);
  assert.equal(no.status, 200);
  assert.deepEqual((await call('GET', '/api/friend-requests', bogdan)).body.outgoing, []);
  assert.deepEqual((await call('GET', '/api/social', sergiu)).body.friends, []);
  await settle();
  pushes.length = 0;
  const quiet = await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' });
  assert.equal(quiet.body.status, 'sent');
  await settle();
  assert.equal(pushes.length, 0);
  assert.deepEqual((await call('GET', '/api/friend-requests', sergiu)).body.incoming, []);
  await pool.query(`DELETE FROM friend_requests`);
});

test('cancel by the sender; asking someone who asked me makes friends', async () => {
  const bogdan = await signIn('b1', 'Bogdan');
  const sergiu = await signIn('s1', 'Sergiu');
  const sent = (await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' })).body;
  assert.equal((await call('DELETE', `/api/friend-requests/${sent.request.id}`, sergiu)).body.ok, true); // not his: no effect
  assert.equal((await call('GET', '/api/friend-requests', sergiu)).body.incoming.length, 1);
  const c = await call('DELETE', `/api/friend-requests/${sent.request.id}`, bogdan);
  assert.deepEqual(c.body.outgoing, []);
  assert.deepEqual((await call('GET', '/api/friend-requests', sergiu)).body.incoming, []);

  await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' });
  const both = await call('POST', '/api/friend-requests', sergiu, { toId: 'google:b1' });
  assert.equal(both.body.status, 'accepted');
  assert.deepEqual(both.body.friends.map((f) => f.name), ['Bogdan']);
  assert.deepEqual((await call('GET', '/api/friend-requests', bogdan)).body.outgoing, []);
  await call('DELETE', '/api/friends/google:s1', bogdan);
  await pool.query(`DELETE FROM friend_requests`);
});

test('by email: exact match only, no address stored, rate-limited', async () => {
  const ana = await signIn('a1', 'Ana', 'ana@example.com');
  await signIn('d1', 'Dan', 'Dan.Popescu@Example.com');
  const stored = await pool.query(`SELECT email_hash FROM users WHERE id = 'google:d1'`);
  assert.match(stored.rows[0].email_hash, /^[0-9a-f]{64}$/);
  const cols = (await pool.query(`SELECT column_name FROM information_schema.columns WHERE table_name = 'users'`)).rows.map((r) => r.column_name);
  assert.ok(!cols.includes('email'));
  assert.equal((await call('POST', '/api/friend-requests', ana, { email: 'nobody@example.com' })).body.status, 'no_match');
  const r = await call('POST', '/api/friend-requests', ana, { email: ' dan.popescu@example.com ' });
  assert.equal(r.body.status, 'sent');
  assert.equal(r.body.request.to.name, 'Dan');
  assert.equal((await call('POST', '/api/friend-requests', ana, { email: 'not-an-email' })).status, 400);
  assert.equal((await call('POST', '/api/friend-requests', ana, { email: 'x@example.com' })).body.status, 'no_match');
  assert.equal((await call('POST', '/api/friend-requests', ana, { email: 'y@example.com' })).status, 429);
  // My own address finds nobody.
  const dan = await signIn('d1', 'Dan', 'dan.popescu@example.com');
  assert.equal((await call('POST', '/api/friend-requests', dan, { email: 'dan.popescu@example.com' })).body.status, 'no_match');
});

test('store reviewer: never found, never reached, never pushed', async () => {
  const review = (await call('POST', '/api/auth/review', null, { email: 'review@pistio.app', password: 'test-only' })).body.token;
  const bogdan = await signIn('b1', 'Bogdan');
  await skiedAt('review:play', 'campiglio');
  await call('PUT', '/api/push-token', review, { token: 'review-phone', platform: 'android' });
  assert.ok(!(await call('GET', '/api/friend-requests/people', bogdan)).body.people.some((p) => p.id.startsWith('review:')));
  assert.ok(!(await call('GET', '/api/friend-requests/people', review)).body.people.some((p) => !p.id.startsWith('review:')));
  assert.equal((await call('POST', '/api/friend-requests', bogdan, { toId: 'review:play' })).status, 404);
  assert.equal((await call('POST', '/api/friend-requests', review, { toId: 'google:b1' })).status, 404);
  // Its demo friends are already friends; its own social reply still works.
  const s = (await call('GET', '/api/social', review)).body;
  assert.deepEqual(s.incoming, []);
  assert.ok(s.friends.length >= 2);
  // Even a request row written by hand would not push to it.
  pushes.length = 0;
  await pool.query(`INSERT INTO users (id, name) VALUES ('review:friend-x', 'X') ON CONFLICT DO NOTHING`);
  await skiedAt('review:friend-x', 'campiglio');
  const r = await call('POST', '/api/friend-requests', review, { toId: 'review:friend-x' });
  assert.equal(r.body.status, 'sent');
  await settle();
  assert.equal(pushes.length, 0);
});

test('push tokens: registered, moved on re-sign-in, dead ones dropped, bad ones refused', async () => {
  const bogdan = await signIn('b1', 'Bogdan');
  const sergiu = await signIn('s1', 'Sergiu');
  assert.equal((await call('PUT', '/api/push-token', sergiu, { token: 'x y', platform: 'ios' })).status, 400);
  assert.equal((await call('PUT', '/api/push-token', sergiu, { token: 'abc', platform: 'web' })).status, 400);
  await call('PUT', '/api/push-token', sergiu, { token: 'dead-token', platform: 'android' });
  await call('PUT', '/api/push-token', bogdan, { token: 'shared-phone', platform: 'ios' });
  await call('PUT', '/api/push-token', sergiu, { token: 'shared-phone', platform: 'ios' });
  const owner = await pool.query(`SELECT user_id, env FROM push_tokens WHERE token = 'shared-phone'`);
  assert.deepEqual(owner.rows[0], { user_id: 'google:s1', env: 'production' });
  await call('POST', '/api/friend-requests', bogdan, { toId: 'google:s1' });
  const dead = async () => (await pool.query(`SELECT 1 FROM push_tokens WHERE token = 'dead-token'`)).rowCount;
  await until(async () => (await dead()) === 0);
  assert.equal(await dead(), 0);
  await call('DELETE', '/api/push-token', sergiu, { token: 'shared-phone' });
  assert.equal((await pool.query(`SELECT 1 FROM push_tokens WHERE token = 'shared-phone'`)).rowCount, 0);
});

test('one position per ski day is enough: "skied near", and a request lands quietly', async () => {
  const t = Date.now() / 1000;
  const una = await signIn('solo-una', 'Una', 'una@example.com');
  const dan = await signIn('solo-dan', 'Dan', 'dan@example.com');
  // One each, an hour ago; nothing live since.
  for (const tok of [una, dan]) {
    const r = await call('PUT', '/api/location', tok, { lat: 45.6, lon: 25.55, area: 'solo-area', activity: 'SKIING', dayStart: t - 3700, at: t - 3600 });
    assert.equal(r.status, 200);
  }
  const people = async () => (await call('GET', '/api/friend-requests/people', una)).body.people.map((p) => p.name);
  assert.deepEqual(await people(), ['Dan']);
  // Left the ski area: the position is gone, the ski day still counts.
  await call('PUT', '/api/location', una, { away: true });
  await call('PUT', '/api/location', dan, { away: true });
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM locations WHERE user_id LIKE 'google:solo-%' AND (lat <> 0 OR area IS NOT NULL)`)).rows[0].n, 0);
  assert.deepEqual(await people(), ['Dan']);
});
