// Sent, delivered, read: against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { createPush } from '../push.js';
import { generateKeyPairSync } from 'node:crypto';
import { MESSAGE_RETENTION_S } from '../messages.js';

let pool, server, base, handle;
let pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens, msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name, email: null }; };

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool);
  handle = createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} }, dayStartTiming: { sweepMs: 0 },
    messageLimit: createRateLimiter({ max: 40, windowMs: 3600 * 1000 }), env: {},
  });
  server = http.createServer(handle);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, { method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const settle = () => new Promise((r) => setTimeout(r, 200));
let n = 0;
const mid = () => `rcpt-${Date.now().toString(36)}-${(n++).toString().padStart(4, '0')}`;
const q = (t, p) => pool.query(t, p);
const befriend = (a, b) => q(`INSERT INTO friendships (user_id, friend_id, since) VALUES ($1, $2, 0), ($2, $1, 0) ON CONFLICT DO NOTHING`, [a, b]);
const social = async (token) => (await call('GET', '/api/social?chat=1', token)).body;
const marks = async (token, chat) => (await call('GET', `/api/message-receipts?chat=${encodeURIComponent(chat)}`, token)).body.receipts;
const got = (token, ...ids) => call('POST', '/api/message-receipts', token, { ids });
const text = async (token, toId, more) => {
  const id = mid();
  const r = await call('POST', '/api/messages', token, { id, toId, code: 'text', text: 'Lunch?', ...more });
  assert.equal(r.status, 200);
  return r.body.message;
};
const read = (token, chat, at) => call('POST', '/api/chat-reads', token, { chat, at });

async function people(p) {
  const id = (x) => `google:${p}-${x}`;
  const t = {};
  for (const [k, name] of [['a', 'Ana'], ['b', 'Bob'], ['c', 'Cora'], ['d', 'Dan']]) t[k] = await signIn(`${p}-${k}`, name);
  for (const k of ['b', 'c', 'd']) await befriend(id('a'), id(k));
  return { id, t };
}

test('one to one: sent, then delivered when their phone gets it, then read when they open the chat', async () => {
  const { id, t } = await people('one');
  const m = await text(t.a, id('b'));
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), {});
  const theirs = await social(t.b);
  assert.deepEqual(theirs.texts.map((x) => x.id), [m.id]);
  assert.deepEqual(theirs.receipts, {}, 'only who wrote it sees its marks');
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), { [m.id]: 'delivered' });
  await read(t.b, `u:${id('a')}`, theirs.texts[0].createdAt);
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), { [m.id]: 'read' });
  assert.deepEqual((await social(t.a)).receipts, { [m.id]: 'read' });
  // A newer one is only sent, and another chat says nothing about it.
  const m2 = await text(t.a, id('b'));
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), { [m.id]: 'read' });
  assert.equal((await marks(t.a, `u:${id('c')}`))[m2.id], undefined);
});

test('a push confirms only the messages it brought, and only to the person they are for', async () => {
  const { id, t } = await people('two');
  const lost = await text(t.a, id('b')); const here = await text(t.a, id('b'));
  assert.equal((await got(t.c, here.id)).status, 200);
  assert.equal((await got(t.a, here.id)).status, 200);
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), {});
  await got(t.b, here.id, 'unknown-id-1'); await got(t.b, here.id);
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), { [here.id]: 'delivered' });
  assert.ok(lost.id);
  for (const ids of [undefined, [], ['x'], [5], Array(51).fill(here.id)]) assert.equal((await call('POST', '/api/message-receipts', t.b, { ids })).status, 400);
  assert.equal((await call('GET', '/api/message-receipts?chat=nope', t.a)).status, 400);
  assert.equal((await call('GET', '/api/message-receipts?chat=u:x')).status, 401);
});

test('older apps: one-tap messages count as delivered, typed ones they cannot show do not', async () => {
  const { id, t } = await people('old');
  const tap = await text(t.a, id('b'), { code: 'yes', text: undefined }); await text(t.a, id('b'));
  const r = (await call('GET', '/api/social', t.b)).body;
  assert.equal('receipts' in r, false);
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), { [tap.id]: 'delivered' });
});

test('a group: once everyone has it, once everyone has read it', async () => {
  const { id, t } = await people('grp');
  const g = (await call('POST', '/api/groups', t.a, { name: 'Crew', memberIds: [id('b'), id('c')] })).body.group.id;
  const chat = `g:${g}`;
  const mId = mid();
  const m = (await call('POST', '/api/group-messages', t.a, { id: mId, groupId: g, code: 'yes' })).body.message;
  await social(t.b);
  assert.deepEqual(await marks(t.a, chat), {});
  await got(t.c, mId);
  assert.deepEqual(await marks(t.a, chat), { [mId]: 'delivered' });
  await read(t.b, chat, m.createdAt);
  assert.deepEqual(await marks(t.a, chat), { [mId]: 'delivered' });
  // Someone who joins later doesn't take it back.
  await call('POST', `/api/groups/${g}/members`, t.a, { memberIds: [id('d')] });
  await read(t.c, chat, m.createdAt);
  assert.deepEqual(await marks(t.a, chat), { [mId]: 'read' });
  assert.deepEqual(await marks(t.b, chat), {}, "not Bob's message");
  // Someone blocked doesn't hold the next one back (nor give the block away).
  await q('INSERT INTO blocks (user_id, blocked_id, at) VALUES ($1, $2, 1)', [id('d'), id('a')]);
  const m2 = (await call('POST', '/api/group-messages', t.a, { id: mid(), groupId: g, code: 'ok' })).body.message;
  await got(t.b, m2.id); await got(t.c, m2.id);
  assert.equal((await marks(t.a, chat))[m2.id], 'delivered');
  // Alone in it: nobody has it.
  const own = (await call('POST', '/api/groups', t.a, { name: 'Just me', memberIds: [] })).body.group?.id;
  if (own) {
    await call('POST', '/api/group-messages', t.a, { id: mid(), groupId: own, code: 'ok' });
    assert.deepEqual(await marks(t.a, `g:${own}`), {});
  }
});

test('blocked: no more marks', async () => {
  const { id, t } = await people('blk');
  const m = await text(t.a, id('b')); await got(t.b, m.id);
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), { [m.id]: 'delivered' });
  assert.ok((await call('POST', '/api/blocks', t.b, { userId: id('a') })).status === 200);
  assert.deepEqual(await marks(t.a, `u:${id('b')}`), {});
});

test('only phones that confirm are woken for a message', async () => {
  const { id, t } = await people('psh');
  const reg = (token, c, receipts) => call('PUT', '/api/push-token', token, { token: c.repeat(64), platform: 'ios', env: 'production', lang: 'en', texts: true, chat: true, ...(receipts ? { receipts } : {}) });
  await reg(t.b, 'b', true); await reg(t.c, 'c', false);
  pushes = [];
  await text(t.a, id('b')); await text(t.a, id('c')); await settle();
  assert.deepEqual(pushes.map((p) => [p.msg.wake, p.tokens[0].receipts]).sort(), [[true, false], [true, true]]);
  // What Apple gets.
  const { privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
  const sent = [];
  const real = createPush({ env: { APNS_KEY_ID: 'k', APNS_PRIVATE_KEY: privateKey.export({ type: 'pkcs8', format: 'pem' }) }, log: { log() {} },
    apnsRequest: async (_h, _p, headers, body) => { sent.push([headers['apns-push-type'], JSON.parse(body).aps]); return { status: 200, body: '' }; } });
  const to = (receipts) => real.send([{ token: 'x', platform: 'ios', receipts }], { title: 'Ana', body: 'Lunch?', wake: true });
  await to(true); await to(false);
  await real.send([{ token: 'x', platform: 'ios', receipts: true }], { title: 'Ana', body: 'started skiing' });
  assert.deepEqual(sent.map(([type, aps]) => [type, aps['content-available'], aps.alert.title]), [['alert', 1, 'Ana'], ['alert', undefined, 'Ana'], ['alert', undefined, 'Ana']]);
});

test('kept as long as the messages', async () => {
  const { id, t } = await people('prg');
  const m = await text(t.a, id('b')); await got(t.b, m.id);
  await q('UPDATE message_receipts SET at = at - $2 WHERE message_id = $1', [m.id, MESSAGE_RETENTION_S + 10]);
  assert.equal(await handle.receipts.purge(), 1);
});
