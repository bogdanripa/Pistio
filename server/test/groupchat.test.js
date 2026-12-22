// Group chat and unread counts, against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { unreadCounts, badgeCount } from '../groupchat.js';
import { MAX_QUEUED_S, MESSAGE_RETENTION_S } from '../messages.js';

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
    messageLimit: createRateLimiter({ max: 40, windowMs: 3600 * 1000 }), env: {},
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
const mid = () => `gmsg-${Date.now().toString(36)}-${(n++).toString().padStart(4, '0')}`;
const q = (t, p) => pool.query(t, p);
const befriend = (a, b) => q(`INSERT INTO friendships (user_id, friend_id, since) VALUES ($1, $2, 0), ($2, $1, 0) ON CONFLICT DO NOTHING`, [a, b]);
const say = (token, groupId, more) => call('POST', '/api/group-messages', token, { id: mid(), groupId, code: 'text', text: 'Lunch at Baita Rosa?', ...more });
const social = async (token) => (await call('GET', '/api/social?chat=1', token)).body;

/** Ana made the group; Bob and Cora are her friends but not each other's; Dan is outside. */
async function crew(p) {
  const id = (x) => `google:${p}-${x}`;
  const t = {};
  for (const [k, name] of [['a', 'Ana'], ['b', 'Bob'], ['c', 'Cora'], ['d', 'Dan']]) t[k] = await signIn(`${p}-${k}`, name);
  await befriend(id('a'), id('b')); await befriend(id('a'), id('c'));
  const g = (await call('POST', '/api/groups', t.a, { name: 'Dolomites crew', memberIds: [id('b'), id('c')] })).body.group.id;
  for (const k of ['a', 'b', 'c']) await social(t[k]);
  pushes = [];
  return { id, t, g };
}
const phone = (token, who, more = {}) => call('PUT', '/api/push-token', token, { token: who.repeat(64).slice(0, 64), platform: 'ios', env: 'production', lang: 'en', texts: true, chat: true, ...more });

test('everyone in the group gets it, friends or not; outsiders can neither write nor read', async () => {
  const { t, g } = await crew('one');
  assert.equal((await say(t.b, g)).status, 200);
  assert.equal((await say(t.d, g)).status, 403);
  assert.equal((await call('POST', '/api/group-messages')).status, 401);
  assert.equal((await say(t.a, 'nope')).status, 403);
  const c = await social(t.c);
  assert.deepEqual(c.groupMessages.map((m) => [m.text, m.groupId, m.fromId]), [['Lunch at Baita Rosa?', g, 'google:one-b']]);
  assert.equal(typeof c.groupMessages[0].createdAt, 'number');
  assert.equal('toId' in c.groupMessages[0], false);
  assert.deepEqual((await social(t.d)).groupMessages, []);
  // Words stay out of the logs.
  assert.ok(logs.some((l) => l.includes('group message: sent')));
  assert.ok(!logs.some((l) => l.includes('Baita')));
});

test('a retry is one message; bad, refused, stopped and stale ones are turned down', async () => {
  const { id, t, g } = await crew('two');
  const m = { id: mid(), groupId: g, code: 'yes' };
  assert.equal((await call('POST', '/api/group-messages', t.a, m)).status, 200);
  assert.equal((await call('POST', '/api/group-messages', t.a, m)).status, 200);
  assert.equal((await call('POST', '/api/group-messages', t.b, m)).status, 409);
  assert.equal((await social(t.b)).groupMessages.length, 1);
  assert.equal((await say(t.a, g, { code: 'dance' })).status, 400);
  assert.equal((await say(t.a, g, { text: '  ' })).status, 400);
  assert.equal((await say(t.a, g, { text: 'x'.repeat(141) })).status, 400);
  assert.equal((await say(t.a, g, { text: 'kill yourself' })).status, 422);
  assert.equal((await say(t.a, g, { at: nowS() - MAX_QUEUED_S - 5 })).status, 410);
  await q('UPDATE users SET texts_stopped = true WHERE id = $1', [id('a')]);
  assert.equal((await say(t.a, g)).status, 403);
  assert.equal((await say(t.a, g, { code: 'need_help', text: undefined })).status, 200, 'one-tap ones still work');
});

test('unread counts per chat, one-to-one too; opening a chat clears only that one, on every phone', async () => {
  const { id, t, g } = await crew('three');
  for (let i = 0; i < 3; i++) await say(i ? t.b : t.c, g);
  await call('POST', '/api/messages', t.b, { id: mid(), toId: id('a'), code: 'eta' });
  const chat = { [`g:${g}`]: 3, [`u:${id('b')}`]: 1 };
  assert.deepEqual(await unreadCounts(q, id('a'), nowS()), chat);
  // My own messages don't count for me.
  assert.deepEqual(await unreadCounts(q, id('b'), nowS()), { [`g:${g}`]: 1 });
  const s = await social(t.a);
  const last = s.groupMessages.at(-1).createdAt;
  assert.equal((await call('POST', '/api/chat-reads', t.a, { chat: `g:${g}`, at: last })).status, 200);
  assert.deepEqual(await unreadCounts(q, id('a'), nowS()), { [`u:${id('b')}`]: 1 });
  assert.equal((await social(t.a)).reads[`g:${g}`], last);
  // An older mark (another phone, late) changes nothing; one from the future only reaches now.
  await call('POST', '/api/chat-reads', t.a, { chat: `g:${g}`, at: last - 100 });
  assert.equal((await social(t.a)).reads[`g:${g}`], last);
  await call('POST', '/api/chat-reads', t.a, { chat: `g:${g}`, at: nowS() + 9999 });
  await new Promise((r) => setTimeout(r, 20));
  await say(t.b, g);
  assert.equal((await unreadCounts(q, id('a'), nowS()))[`g:${g}`], 1);
  assert.equal((await call('POST', '/api/chat-reads', t.a, { chat: 'x', at: 1 })).status, 400);
  // Someone else's group: accepted quietly, nothing stored.
  await call('POST', '/api/chat-reads', t.d, { chat: `g:${g}`, at: last });
  assert.deepEqual((await social(t.d)).reads, {});
});

test('a message sent offline counts as unread even when it was written before I last looked', async () => {
  const { id, t, g } = await crew('late');
  await say(t.b, g);
  const at = (await social(t.a)).groupMessages.at(-1).createdAt;
  await call('POST', '/api/chat-reads', t.a, { chat: `g:${g}`, at });
  await say(t.c, g, { at: nowS() - 600 });
  assert.equal((await unreadCounts(q, id('a'), nowS()))[`g:${g}`], 1);
});

test('what came before the first app with chats never counts', async () => {
  const [a, b] = [await signIn('old-a', 'Ana'), await signIn('old-b', 'Bob')];
  await befriend('google:old-a', 'google:old-b');
  await call('POST', '/api/messages', b, { id: mid(), toId: 'google:old-a', code: 'eta' });
  assert.deepEqual(await unreadCounts(q, 'google:old-a', nowS()), {});
  const s = await social(a);
  assert.equal(s.messages.length, 1);
  assert.ok(s.unreadFrom >= s.messages[0].createdAt);
  assert.deepEqual(await unreadCounts(q, 'google:old-a', nowS()), {});
  assert.equal((await social(a)).unreadFrom, s.unreadFrom, 'set once');
});

test('unread ones older than the usual three days still come along; read ones do not', async () => {
  const { id, t, g } = await crew('five');
  await say(t.b, g);
  await call('POST', '/api/messages', t.b, { id: mid(), toId: id('a'), code: 'eta' });
  const back = 5 * 86400;
  await q('UPDATE group_messages SET created_at = created_at - $1, at = at - $1 WHERE group_id = $2', [back, g]);
  await q('UPDATE quick_messages SET created_at = created_at - $1, at = at - $1 WHERE to_id = $2', [back, id('a')]);
  await q('UPDATE users SET unread_from = unread_from - 864000 WHERE id = $1', [id('a')]);
  await q('UPDATE group_members SET joined_at = joined_at - 864000 WHERE group_id = $1', [g]);
  let s = await social(t.a);
  assert.deepEqual([s.groupMessages.length, s.messages.length], [1, 1]);
  await call('POST', '/api/chat-reads', t.a, { chat: `g:${g}`, at: s.groupMessages[0].createdAt });
  await call('POST', '/api/chat-reads', t.a, { chat: `u:${id('b')}`, at: s.messages[0].createdAt });
  s = await social(t.a);
  assert.deepEqual([s.groupMessages.length, s.messages.length], [0, 0]);
});

test('newcomers see only what is written after they join; whoever leaves sees nothing', async () => {
  const { id, t, g } = await crew('six');
  await say(t.b, g, { text: 'before Dan' });
  await befriend(id('a'), id('d'));
  await new Promise((r) => setTimeout(r, 20));
  await call('POST', `/api/groups/${g}/members`, t.a, { memberIds: [id('d')] });
  await say(t.b, g, { text: 'after Dan' });
  assert.deepEqual((await social(t.d)).groupMessages.map((m) => m.text), ['after Dan']);
  await call('POST', `/api/groups/${g}/leave`, t.d);
  assert.deepEqual((await social(t.d)).groupMessages, []);
  assert.deepEqual(await unreadCounts(q, id('d'), nowS()), {});
  assert.equal((await say(t.d, g)).status, 403);
});

test('blocking hides both from each other in the group, in the list, the count and the pushes', async () => {
  const { id, t, g } = await crew('seven');
  await phone(t.b, 'b7'); await phone(t.c, 'c7'); await phone(t.a, 'a7');
  await call('POST', '/api/blocks', t.b, { userId: id('c') });
  await say(t.c, g, { text: 'from Cora' });
  await say(t.b, g, { text: 'from Bob' });
  await settle();
  assert.deepEqual((await social(t.b)).groupMessages.map((m) => m.text), ['from Bob']);
  assert.deepEqual((await social(t.c)).groupMessages.map((m) => m.text), ['from Cora']);
  assert.deepEqual((await social(t.a)).groupMessages.map((m) => m.text), ['from Cora', 'from Bob']);
  assert.deepEqual(await unreadCounts(q, id('b'), nowS()), {});
  assert.deepEqual([...new Set(pushes.map((p) => p.tokens[0].token.slice(0, 2)))], ['a7']);
});

test('pushes: the group as title, who wrote it, the icon number; quiet on a run; older apps get a plain group notice', async () => {
  const { id, t, g } = await crew('eight');
  await phone(t.b, 'b8', { lang: 'ro' });
  await phone(t.c, 'c8', { platform: 'android', chat: undefined, texts: undefined });
  await q(`INSERT INTO locations (user_id, lat, lon, activity, updated_at) VALUES ($1, 46.2, 10.8, 'SKIING', $2)`, [id('b'), nowS()]);
  await q(`INSERT INTO friend_requests (id, from_id, to_id, status, created_at) VALUES ('ask-8', $1, $2, 'pending', $3)`, [id('d'), id('b'), nowS()]);
  await call('POST', '/api/group-messages', t.a, { id: mid(), groupId: g, code: 'yes' });
  await settle();
  const of = (x) => pushes.filter((p) => p.tokens[0].token.startsWith(x));
  const [bob] = of('b8'); const [cora] = of('c8');
  assert.deepEqual([bob.msg.title, bob.msg.body, bob.msg.quiet, bob.msg.badge], ['Dolomites crew', 'Ana: Da', true, 2], 'one message + one friend request');
  assert.deepEqual([bob.msg.data.kind, bob.msg.data.groupId, bob.msg.data.name, bob.msg.data.groupName], ['group_message', g, 'Ana', 'Dolomites crew']);
  assert.ok(Object.values(bob.msg.data).every((v) => typeof v === 'string'));
  assert.deepEqual([cora.msg.body, cora.msg.quiet, cora.msg.badge], ['Ana: Yes', false, undefined]);
  assert.deepEqual(cora.msg.data, { kind: 'group', groupId: g });
  assert.equal(of('a8').length, 0, 'not to myself');
  // "Need help" rings on a run and with quick messages turned off.
  pushes = [];
  await q(`UPDATE users SET notify_prefs = '{"messages": false}' WHERE id = ANY($1)`, [[id('b'), id('c')]]);
  await say(t.a, g);
  await call('POST', '/api/group-messages', t.a, { id: mid(), groupId: g, code: 'need_help' });
  await settle();
  assert.deepEqual(pushes.map((p) => [p.msg.body, p.msg.quiet]).sort(), [['Ana: Am nevoie de ajutor', false], ['Ana: Need help', false]]);
});

test('one-to-one pushes carry the icon number too, only for apps that clear it', async () => {
  const { id, t } = await crew('nine');
  await phone(t.a, 'a9');
  await call('POST', '/api/messages', t.b, { id: mid(), toId: id('a'), code: 'eta' });
  await settle();
  assert.equal(pushes[0].msg.badge, 1);
  await phone(t.a, 'a9', { chat: undefined });
  await call('POST', '/api/messages', t.b, { id: mid(), toId: id('a'), code: 'eta' });
  await settle();
  assert.equal(pushes[1].msg.badge, undefined);
});

test('apps from before group chat get the same reply as always', async () => {
  const { t, g } = await crew('ten');
  await say(t.b, g);
  const s = (await call('GET', '/api/social', t.a)).body;
  for (const k of ['groupMessages', 'reads', 'unreadFrom']) assert.equal(k in s, false, k);
  for (const k of ['friends', 'groups', 'incoming', 'outgoing', 'messages']) assert.ok(k in s, k);
});

test('reports copy what they typed in our groups; old messages, groups and accounts go', async () => {
  await handle.groupChat.purge(nowS() + MESSAGE_RETENTION_S - 3600); // what earlier tests made old
  const { id, t, g } = await crew('eleven');
  await say(t.b, g, { text: 'rude words' });
  assert.equal((await call('POST', '/api/message-reports', t.c, { id: mid(), userId: id('b') })).status, 200);
  assert.deepEqual((await q('SELECT messages FROM message_reports WHERE reported_id = $1', [id('b')])).rows[0].messages.map((m) => m.text), ['rude words']);
  assert.equal((await call('POST', '/api/message-reports', t.d, { id: mid(), userId: id('b') })).status, 404, 'Dan is not in the group');
  await say(t.a, g);
  assert.equal(await handle.groupChat.purge(nowS() + MESSAGE_RETENTION_S - 3600), 0);
  await call('DELETE', '/api/me', t.b);
  assert.equal((await q('SELECT 1 FROM group_messages WHERE group_id = $1', [g])).rowCount, 1);
  assert.ok(await handle.groupChat.purge(nowS() + MESSAGE_RETENTION_S + 60) >= 1);
  assert.equal(await badgeCount(q, id('c'), nowS()), 0);
});
