// Groups: members, links, who sees whom, notices. Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { noticeText, noticePush } from '../groups.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, app;
const pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens: tokens.map((t) => t.token), msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t, provider) => {
  const [sub, name] = t.split('|');
  return { id: `${provider === 'apple' ? 'apple' : 'google'}:${sub}`, name: name || 'Skier', email: null };
};

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  app = createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0, graceS: 0, batchS: 600 },
    versionTiming: { sweepMs: 0, quiet: () => false },
    env: { RELEASE_KEY: 'rk' },
  });
  server = http.createServer(app);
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
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const settle = () => new Promise((r) => setTimeout(r, 400));
const nowS = () => Date.now() / 1000;
const befriend = (a, b) => pool.query(
  `INSERT INTO friendships (user_id, friend_id, since, via_invite) VALUES ($1, $2, 0, 'x'), ($2, $1, 0, 'x') ON CONFLICT DO NOTHING`, [a, b]);
const at = (token, area, extra = {}) => call('PUT', '/api/location', token,
  { lat: 46.22, lon: 10.83, activity: 'STOPPED', area, ...extra });



const uid = (sub) => `google:${sub}`;
const sendQuick = (token, toId, code = 'need_help') => call('POST', '/api/messages', token,
  { id: `m-${Math.random().toString(36).slice(2)}-0000`, toId, code });

test('notice wording, in both languages', () => {
  const n = { group_name: 'Sinaia', who: 'Alin', by_name: 'Maria' };
  assert.equal(noticeText({ ...n, kind: 'joined_by' }, 'en'), "Alin joined the Sinaia group following Maria's invitation");
  assert.equal(noticeText({ ...n, group_name: 'Madonna', who: 'George', kind: 'joined_link' }, 'en'), 'George joined the Madonna group using the group link');
  assert.equal(noticeText({ ...n, kind: 'added_you' }, 'ro'), 'Maria te-a adăugat în grupul „Sinaia”');
  assert.equal(noticeText({ ...n, group_name: 'Madonna crew', kind: 'left' }, 'en'), 'Alin left the Madonna crew');
  const p = noticePush([1, 2, 3, 4].map((i) => ({ ...n, who: `P${i}`, kind: 'joined_link' })), 'en');
  assert.equal(p.title, 'Sinaia');
  assert.match(p.body, /and 1 more$/);
});

test('make a group from friends; members see each other at the same area even when not friends', async () => {
  const a = await signIn('g-a', 'Ana');
  const b = await signIn('g-b', 'Bob');
  const c = await signIn('g-c', 'Cat');
  const d = await signIn('g-d', 'Dan');
  await befriend(uid('g-a'), uid('g-b'));
  await befriend(uid('g-a'), uid('g-c'));
  // Dan isn't Ana's friend: he can't be put in.
  const made = await call('POST', '/api/groups', a, { id: 'grp-1', name: 'Madonna', memberIds: [uid('g-b'), uid('g-d')] });
  assert.equal(made.status, 200);
  assert.deepEqual(made.body.group.memberIds.sort(), [uid('g-a'), uid('g-b')].sort());
  assert.equal(made.body.group.expiresAt, undefined);
  assert.equal(made.body.group.members.length, 2);
  // Bob adds nobody he isn't friends with; Ana adds Cat. Bob and Cat aren't friends.
  assert.equal((await call('POST', '/api/groups/grp-1/members', b, { memberIds: [uid('g-c')] })).body.group.memberIds.length, 2);
  await call('POST', '/api/groups/grp-1/members', a, { memberIds: [uid('g-c')] });
  // Dan can't add himself or touch the group.
  assert.equal((await call('POST', '/api/groups/grp-1/members', d, { memberIds: [uid('g-d')] })).status, 403);

  await at(b, 'madonna'); await at(c, 'madonna'); await at(d, 'madonna');
  const seen = (await call('GET', '/api/locations?lat=46.22&lon=10.83&area=madonna', b)).body.friends;
  const cat = seen.find((f) => f.id === uid('g-c'));
  assert.ok(cat, 'Bob sees Cat through the group');
  assert.equal(cat.friend, false);
  assert.ok(!seen.find((f) => f.id === uid('g-d')), 'Dan is no one to Bob');
  // Elsewhere: nobody, group or not.
  assert.equal((await call('GET', '/api/locations?lat=45.35&lon=25.54&area=sinaia', b)).body.friends.length, 0);
  // Group-mates can send quick messages; strangers can't.
  assert.equal((await sendQuick(b, uid('g-c'))).status, 200);
  assert.equal((await sendQuick(d, uid('g-c'))).status, 403);
});

test('group link joins the group without friendship; only the creator removes, resets, turns it off', async () => {
  const a = await signIn('l-a', 'Ana');
  const b = await signIn('l-b', 'Bob');
  const g = await signIn('l-g', 'George');
  await befriend(uid('l-a'), uid('l-b'));
  await call('POST', '/api/groups', a, { id: 'grp-2', name: 'Madonna', memberIds: [uid('l-b')] });
  const link = (await call('POST', '/api/groups/grp-2/link', b, {})).body.invite;
  assert.equal(link.groupId, 'grp-2');
  assert.ok(link.expiresAt > nowS() + 365 * 86400, 'lasts as long as the group');
  assert.equal((await call('POST', '/api/groups/grp-2/link', b, {})).body.invite.id, link.id, 'one link per group');
  assert.equal((await call('POST', '/api/groups/grp-2/link', b, { reset: true })).status, 403);

  const joined = await call('POST', `/api/invites/${link.id}/accept`, g);
  assert.equal(joined.status, 200);
  assert.equal(joined.body.groupLink, true);
  assert.equal(joined.body.friends.length, 0, 'no friendship from a group link');
  assert.equal(joined.body.group.memberIds.length, 3);

  // Notices: Ana and Bob hear George joined; batching waits BATCH_S.
  await pool.query('UPDATE group_notices SET created_at = created_at - 1000');
  pushes.length = 0;
  await call('PUT', '/api/push-token', a, { token: 'tok-a', platform: 'ios', lang: 'en' });
  // Ana is mid-run: held.
  await at(a, 'madonna', { activity: 'SKIING' });
  await app.groups.flush(nowS());
  assert.equal(pushes.filter((p) => p.tokens.includes('tok-a')).length, 0, 'held during a run');
  await at(a, 'madonna', { activity: 'STOPPED', at: nowS() + 1 });
  await app.groups.flush(nowS());
  const toAna = pushes.filter((p) => p.tokens.includes('tok-a'));
  assert.equal(toAna.length, 1);
  assert.match(toAna[0].msg.body, /George joined the Madonna group using the group link/);

  // Only Ana removes; George is told.
  assert.equal((await call('DELETE', `/api/groups/grp-2/members/${uid('l-g')}`, b)).status, 403);
  assert.equal((await call('DELETE', `/api/groups/grp-2/members/${uid('l-g')}`, a)).status, 200);
  const notices = (await pool.query('SELECT kind FROM group_notices WHERE recipient_id = $1', [uid('l-g')])).rows.map((r) => r.kind);
  assert.ok(notices.includes('removed_you'));
  // Reset: the old link stops working.
  const fresh = (await call('POST', '/api/groups/grp-2/link', a, { reset: true })).body.invite;
  assert.notEqual(fresh.id, link.id);
  assert.equal((await call('POST', `/api/invites/${link.id}/accept`, g)).status, 404);
  assert.equal((await call('DELETE', '/api/groups/grp-2/link', a)).status, 200);
  assert.equal((await call('POST', `/api/invites/${fresh.id}/accept`, g)).status, 404);
});

test('a person invite with a group befriends only the inviter; leaving hands the group on', async () => {
  const m = await signIn('p-m', 'Maria');
  const x = await signIn('p-x', 'Xena');
  const al = await signIn('p-al', 'Alin');
  await befriend(uid('p-m'), uid('p-x'));
  await call('POST', '/api/groups', m, { id: 'grp-3', name: 'Sinaia', memberIds: [uid('p-x')] });
  // Older apps register a per-person invite carrying the group.
  await call('POST', '/api/invites', m, { id: 'inv-3', expiresAt: nowS() + 3600, groupId: 'grp-3', groupName: 'Sinaia' });
  const r = await call('POST', '/api/invites/inv-3/accept', al);
  assert.deepEqual(r.body.friends.map((f) => f.id), [uid('p-m')]);
  assert.equal(r.body.group.memberIds.length, 3);
  const toX = (await pool.query('SELECT kind, who, by_name FROM group_notices WHERE recipient_id = $1', [uid('p-x')])).rows;
  assert.ok(toX.some((n) => n.kind === 'joined_by' && n.who === 'Alin' && n.by_name === 'Maria'));
  // Maria leaves: Xena (first in) now runs it, everyone left is told.
  await call('POST', '/api/groups/grp-3/leave', m);
  assert.equal((await pool.query('SELECT owner_id FROM ski_groups WHERE id = $1', ['grp-3'])).rows[0].owner_id, uid('p-x'));
  assert.ok((await pool.query(`SELECT 1 FROM group_notices WHERE recipient_id = $1 AND kind = 'left'`, [uid('p-al')])).rowCount);
});

test('friends at home never see me, nor get my day-start push', async () => {
  const s = await signIn('h-s', 'Skier');
  const h = await signIn('h-h', 'Home');
  await befriend(uid('h-s'), uid('h-h'));
  await call('PUT', '/api/location', h, { lat: 44.43, lon: 26.10, activity: 'STOPPED' });
  await at(s, 'madonna', { dayStart: nowS() - 60 });
  assert.equal((await call('GET', '/api/locations', h)).body.friends.length, 0);
  assert.equal((await pool.query('SELECT 1 FROM day_start_notices WHERE recipient_id = $1', [uid('h-h')])).rowCount, 0);
});
