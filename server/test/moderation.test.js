// Typed messages, and what keeps them safe: word filter, blocking, reporting, a moderator's stop. Against a real
// Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { cleanText, messageText, MAX_TEXT } from '../messages.js';
import { refused, moderationRoutes, CLOSED_REPORT_S } from '../moderation.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base;
const pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens: tokens.map((t) => t.token), msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t) => { const [sub, name, email] = t.split('|'); return { id: `google:${sub}`, name, email: email || null }; };
const logs = [];
const origLog = console.log;
const KEY = 'test-admin-key';

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  await migrate(pool); // twice: every deploy runs it again
  server = http.createServer(createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0 }, env: { RELEASE_KEY: KEY },
  }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
  console.log = (...a) => { logs.push(a.join(' ')); origLog(...a); };
});
after(async () => { console.log = origLog; server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, {
    method, headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}|${sub}@example.com` })).body.token;
const settle = () => new Promise((r) => setTimeout(r, 150));
const befriend = (a, b) => pool.query(
  `INSERT INTO friendships (user_id, friend_id, since, via_invite) VALUES ($1, $2, 0, 'x'), ($2, $1, 0, 'x') ON CONFLICT DO NOTHING`, [a, b]);
let n = 0;
const mid = () => `text-${(n++).toString().padStart(6, '0')}`;
const typed = (token, toId, text) => call('POST', '/api/messages', token, { id: mid(), toId, code: 'text', text });
/** Two friends skiing at the same area. */
async function pair(a, b) {
  const ta = await signIn(a, a); const tb = await signIn(b, b);
  await befriend(`google:${a}`, `google:${b}`);
  for (const t of [ta, tb]) await call('PUT', '/api/location', t, { lat: 46.22, lon: 10.83, activity: 'STOPPED', area: 'madonna' });
  return [ta, tb];
}

test('what was typed is cleaned: one line, no control or direction tricks, at most 140 as people count', () => {
  assert.equal(cleanText('  Got us\n\n a table\t☕ '), 'Got us a table ☕');
  assert.equal(cleanText('abc\u202Edef\u0000'), 'abcdef');
  assert.equal(cleanText('Așteaptă'), 'Așteaptă');
  assert.equal(cleanText('👨‍👩‍👧 hi'), '👨‍👩‍👧 hi');
  for (const v of ['', '   \n', null, 5, 'x'.repeat(MAX_TEXT + 1), `a${'\u0301'.repeat(5000)}`]) assert.equal(cleanText(v), null);
  assert.equal(cleanText('👍🏽'.repeat(MAX_TEXT)), '👍🏽'.repeat(MAX_TEXT));
  assert.equal(messageText({ code: 'text', text: 'Hi' }, 'ro'), 'Hi');
});

test('the word filter: slurs and threats, not ordinary words or friendly swearing', () => {
  for (const s of ['you FAGGOT', 'kill yourself!', 'k1ll y0urself', 'f@g', 'Jidanule', 'omoară-te']) assert.ok(refused(s), s);
  for (const s of ['Get your ass down here', 'Spicy soup at 12:30', 'Retarded lift again? No: delayed', 'This wait kills me', 'grape juice',
    'Piste 53!', 'La naiba, ce coadă', 'Scunthorpe', 'Ne vedem la 15']) assert.ok(!refused(s), s);
});

test('a typed message: delivered as written, apart from the one-tap ones, never in the logs', async () => {
  const [ana, dan] = await pair('t-ana', 't-dan');
  const old = 'o'.repeat(64), neu = 'n'.repeat(64), ios = 'i'.repeat(64);
  await call('PUT', '/api/push-token', dan, { token: old, platform: 'android', lang: 'en' });
  await call('PUT', '/api/push-token', dan, { token: neu, platform: 'android', lang: 'en', texts: true });
  await call('PUT', '/api/push-token', dan, { token: ios, platform: 'ios', lang: 'en' });
  pushes.length = 0; logs.length = 0;
  const r = await typed(ana, 'google:t-dan', ' Got us a table \n by the window ');
  assert.equal(r.status, 200);
  assert.equal(r.body.message.text, 'Got us a table by the window');
  await settle();
  // The app from before typed messages gets a plain notice it knows how to show.
  assert.equal(pushes.length, 2);
  const [now, before] = pushes;
  assert.deepEqual(now.tokens.sort(), [ios, neu]);
  assert.equal(now.msg.body, 'Got us a table by the window');
  assert.equal(now.msg.data.code, 'text');
  assert.equal(now.msg.data.text, 'Got us a table by the window');
  assert.deepEqual(before.tokens, [old]);
  assert.equal(before.msg.data.kind, 'friend_day');
  assert.equal(before.msg.body, 'Got us a table by the window');
  assert.ok(!logs.some((l) => l.includes('table')), 'the words are never logged');
  await call('POST', '/api/messages', ana, { id: mid(), toId: 'google:t-dan', code: 'eta', text: 'smuggled' });
  const s = (await call('GET', '/api/social', dan)).body;
  assert.deepEqual(s.messages.map((m) => [m.code, m.text]), [['eta', undefined]]);
  assert.deepEqual(s.texts.map((m) => m.text), ['Got us a table by the window']);
  assert.equal((await typed(ana, 'google:t-dan', '  ')).status, 400);
  assert.equal((await typed(ana, 'google:t-dan', 'x'.repeat(141))).status, 400);
  const no = await typed(ana, 'google:t-dan', 'kill yourself');
  assert.deepEqual([no.status, no.body.error], [422, 'refused_words']);
});

test('blocking: no messages, no location even in a shared group, no requests, no invite; and back', async () => {
  const [eva, ion] = await pair('b-eva', 'b-ion');
  const [E, I] = ['google:b-eva', 'google:b-ion'];
  const g = await call('POST', '/api/groups', eva, { id: 'group-block-1', name: 'Crew', memberIds: [I] });
  assert.equal(g.status, 200);
  const invite = { id: 'inv-block-1', expiresAt: Date.now() / 1000 + 86400 };
  await call('POST', '/api/invites', ion, invite);
  await call('POST', '/api/invites', eva, { ...invite, id: 'inv-block-2' });
  assert.equal((await typed(ion, E, 'hello')).status, 200);
  const sees = async (t) => (await call('GET', '/api/locations', t)).body.friends.map((f) => f.id);
  assert.deepEqual(await sees(eva), [I]);

  const b = await call('POST', '/api/blocks', eva, { userId: I });
  assert.deepEqual(b.body.blocked.map((x) => x.id), [I]);
  assert.equal((await call('POST', '/api/blocks', eva, { userId: I })).status, 200, 'sent again after a lost answer');
  for (const [t, other] of [[eva, I], [ion, E]]) {
    assert.deepEqual(await sees(t), []);
    assert.equal((await typed(t, other, 'still there?')).status, 403);
    assert.equal((await call('POST', '/api/messages', t, { id: mid(), toId: other, code: 'eta' })).status, 403);
    const s = (await call('GET', '/api/social', t)).body;
    assert.deepEqual(s.friends, []);
    assert.deepEqual(s.texts, []);
    assert.ok(!(await call('GET', '/api/friend-requests/people', t)).body.people.some((p) => p.id === other));
  }
  // The other side isn't told: their list is empty, a request "goes", an invite is just old.
  assert.deepEqual((await call('GET', '/api/social', ion)).body.blocked, []);
  const req = await call('POST', '/api/friend-requests', ion, { email: 'b-eva@example.com' });
  assert.equal(req.body.status, 'sent');
  assert.deepEqual((await call('GET', '/api/friend-requests', eva)).body.incoming, []);
  assert.equal((await call('POST', '/api/invites/inv-block-2/accept', ion)).status, 410);
  assert.equal((await call('POST', '/api/blocks', eva, { userId: E })).status, 400);
  assert.equal((await call('POST', '/api/blocks', eva, { userId: 'google:nobody' })).status, 404);

  // Unblocked: in the group together again, not friends by itself.
  assert.deepEqual((await call('DELETE', `/api/blocks/${encodeURIComponent(I)}`, eva)).body.blocked, []);
  assert.deepEqual(await sees(eva), [I]);
  assert.deepEqual((await call('GET', '/api/social', eva)).body.friends, []);
  // Blocked again, then I open their invite myself: that takes the block back.
  await call('POST', '/api/blocks', eva, { userId: I });
  assert.equal((await call('POST', '/api/invites/inv-block-1/accept', eva)).status, 200);
  const s = (await call('GET', '/api/social', eva)).body;
  assert.deepEqual([s.friends.map((f) => f.id), s.blocked], [[I], []]);
});

test('blocking: neither is in the list, the notices or the link of a group they share; the others see both', async () => {
  const [gia, hal] = await pair('g-gia', 'g-hal');
  const [G, H, K] = ['google:g-gia', 'google:g-hal', 'google:g-kai'];
  const kai = (await pair('g-gia', 'g-kai'))[1];
  // Hal makes the group and its link; everyone else is in it.
  await call('POST', '/api/groups', hal, { id: 'group-block-2', name: 'Crew', memberIds: [G] });
  await call('POST', '/api/groups/group-block-2/members', gia, { memberIds: [K] });
  const link = (await call('POST', '/api/groups/group-block-2/link', hal, {})).body.invite;
  const group = async (t) => (await call('GET', '/api/social', t)).body.groups.find((x) => x.id === 'group-block-2');
  const lists = async (t) => { const x = await group(t); return [x.memberIds.toSorted(), x.members.map((m) => m.id).toSorted()]; };
  const linkFrom = async (t) => { const i = (await call('POST', '/api/groups/group-block-2/link', t, {})).body.invite; return [i.id, i.fromId]; };
  const told = async (id) => (await pool.query(`SELECT kind FROM group_notices WHERE recipient_id = $1 AND group_id = 'group-block-2' ORDER BY id`, [id])).rows.map((r) => r.kind);
  assert.deepEqual(await lists(gia), [[G, H, K], [G, H, K]]);

  await call('POST', '/api/blocks', gia, { userId: H });
  assert.deepEqual(await lists(gia), [[G, K], [G, K]], 'who blocked');
  assert.deepEqual(await lists(hal), [[H, K], [H, K]], 'who was blocked');
  assert.deepEqual(await lists(kai), [[G, H, K], [G, H, K]], 'the others see both');
  // The same in what comes back from changing the group.
  const renamed = (await call('PUT', '/api/groups/group-block-2', hal, { name: 'Crew 2' })).body.groups.find((x) => x.id === 'group-block-2');
  assert.deepEqual([renamed.name, renamed.memberIds.toSorted()], ['Crew 2', [H, K]]);
  // One link for the group, without Hal's name on Gia's phone.
  assert.deepEqual([await linkFrom(gia), await linkFrom(kai)], [[link.id, G], [link.id, H]]);

  // Unblocked: there again, both ways.
  await call('DELETE', `/api/blocks/${encodeURIComponent(H)}`, gia);
  assert.deepEqual([(await lists(gia))[0], (await lists(hal))[0]], [[G, H, K], [G, H, K]]);

  // Blocked again: when Gia goes, comes back by the link and brings someone in, Kai hears, Hal doesn't.
  await call('POST', '/api/blocks', gia, { userId: H });
  await pool.query(`DELETE FROM group_notices WHERE group_id = 'group-block-2'`);
  await call('POST', '/api/groups/group-block-2/leave', gia);
  await call('POST', `/api/invites/${link.id}/accept`, gia);
  await pair('g-gia', 'g-lou');
  await call('POST', '/api/groups/group-block-2/members', gia, { memberIds: ['google:g-lou'] });
  assert.deepEqual(await told(K), ['left', 'joined_link', 'joined_by']);
  assert.deepEqual(await told(H), []);
});

test('a waiting request goes when I block; asking someone I blocked takes the block back', async () => {
  const ada = await signIn('r-ada', 'Ada'); const bob = await signIn('r-bob', 'Bob');
  await call('POST', '/api/friend-requests', bob, { email: 'r-ada@example.com' });
  const id = (await call('GET', '/api/friend-requests', ada)).body.incoming[0].id;
  await call('POST', '/api/blocks', ada, { userId: 'google:r-bob' });
  assert.deepEqual((await call('GET', '/api/friend-requests', ada)).body.incoming, []);
  assert.equal((await call('POST', `/api/friend-requests/${id}/accept`, ada)).status, 404);
  const r = await call('POST', '/api/friend-requests', ada, { email: 'r-bob@example.com' });
  assert.equal(r.body.status, 'sent');
  assert.equal((await call('GET', '/api/friend-requests', bob)).body.incoming.length, 1);
  assert.deepEqual((await call('GET', '/api/social', ada)).body.blocked, []);
});

test('reporting copies only what they typed to me; a moderator reads it, and can stop their typed messages', async () => {
  const [kim, leo] = await pair('m-kim', 'm-leo');
  assert.equal((await call('POST', '/api/message-reports', kim, { id: 'report-0001', userId: 'google:m-leo' })).status, 404, 'nothing typed yet');
  await typed(leo, 'google:m-kim', 'something nasty');
  await typed(kim, 'google:m-leo', 'please stop');
  const report = { id: 'report-0002', userId: 'google:m-leo' };
  assert.equal((await call('POST', '/api/message-reports', kim, report)).status, 200);
  assert.equal((await call('POST', '/api/message-reports', kim, report)).status, 200, 'a retry is the same report');
  assert.equal((await pool.query('SELECT count(*)::int AS n FROM message_reports')).rows[0].n, 1);
  // Blocked and the originals gone: the report keeps its copy.
  await call('POST', '/api/blocks', kim, { userId: 'google:m-leo' });
  await pool.query('DELETE FROM quick_messages');
  for (const t of [null, kim, 'wrong']) assert.equal((await call('GET', '/api/message-reports/report-0002', t)).status, 401);
  assert.equal((await call('PUT', '/api/message-reports/report-0002', leo, { action: 'dismiss' })).status, 401);
  const r = (await call('GET', '/api/message-reports/report-0002', KEY)).body;
  assert.deepEqual(r.messages.map((m) => m.text), ['something nasty']);
  assert.equal(r.reported.id, 'google:m-leo');
  assert.equal((await call('PUT', '/api/message-reports/report-0002', KEY, { action: 'nope' })).status, 400);
  assert.equal((await call('PUT', '/api/message-reports/report-0002', KEY, { action: 'stop_texts' })).status, 200);

  // Leo can't type to anyone, but one-tap messages ("Need help") still go.
  await signIn('m-max', 'Max'); await befriend('google:m-leo', 'google:m-max');
  assert.deepEqual([(await typed(leo, 'google:m-max', 'hi')).body.error], ['texts_stopped']);
  assert.equal((await call('POST', '/api/messages', leo, { id: mid(), toId: 'google:m-max', code: 'need_help' })).status, 200);
  await call('PUT', '/api/message-reports/report-0002', KEY, { action: 'allow_texts' });
  assert.equal((await typed(leo, 'google:m-max', 'hi')).status, 200);

  // A closed report goes after a month.
  const t = Date.now() / 1000;
  const m = moderationRoutes({ q: (a, b) => pool.query(a, b), now: () => t });
  assert.equal(await m.purge(t + CLOSED_REPORT_S - 60), 0);
  assert.equal(await m.purge(t + CLOSED_REPORT_S + 60), 1);
});

test('deleting an account takes its messages and blocks along', async () => {
  const [pia] = await pair('d-pia', 'd-qui');
  await typed(pia, 'google:d-qui', 'bye');
  await call('POST', '/api/blocks', pia, { userId: 'google:d-qui' });
  assert.equal((await call('DELETE', '/api/me', pia)).status, 200);
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM quick_messages WHERE from_id = 'google:d-pia'`)).rows[0].n, 0);
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM blocks WHERE user_id = 'google:d-pia'`)).rows[0].n, 0);
});
