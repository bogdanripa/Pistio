// Runs against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createOverpass, mapQuery } from '../overpass.js';
import { createShakeMatcher } from '../shake.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base;
const revoked = [];
const upstreamCalls = [];
const apple = { refreshToken: async (code) => `rt-${code}`, revoke: async (t) => { revoked.push(t); } };

// Fake Google: the "ID token" is "<sub>|<name>".
const verify = async (t, provider) => {
  const [sub, name] = t.split('|');
  if (provider === 'apple') return { id: `apple:${sub}`, name: 'Skier' };
  if (!sub || !name) { const e = new Error('bad'); e.status = 401; throw Object.assign(e, { code: 'bad_id_token' }); }
  return { id: `google:${sub}`, name };
};

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  const overpass = createOverpass({ pool, log: { log() {}, error() {} }, fetchImpl: async (url, opts) => {
    upstreamCalls.push(new URLSearchParams(opts.body).get('data'));
    if (url.includes('overpass-api.de')) return new Response('busy', { status: 429 });
    return new Response('{"elements":[{"type":"way","id":1}]}', { status: 200 });
  } });
  server = http.createServer(createApp({ pool, verify, apple, overpass, shakes: createShakeMatcher({ waitMs: 1500, gatherMs: 100, pickWaitMs: 1500 }),
    env: { PISTIO_REVIEW_EMAIL: 'review@pistio.app', PISTIO_REVIEW_PASSWORD: 'test-only' } }));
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
const later = Date.now() / 1000 + 7 * 86400;

test('health and app links are open', async () => {
  assert.equal((await call('GET', '/api/health')).status, 200);
  const aasa = await call('GET', '/.well-known/apple-app-site-association');
  assert.deepEqual(aasa.body.applinks.details[0].appIDs, ['Y6SUP9Q5H2.app.pistio.ios']);
  assert.equal((await call('GET', '/api/social')).status, 401);
});

test('an opened invite makes friends on both sides and shares location', async () => {
  const bogdan = await signIn('1', 'Bogdan');
  const ana = await signIn('2', 'Ana');
  assert.equal((await call('POST', '/api/invites', bogdan, { id: 'inv-1', expiresAt: later })).status, 200);

  assert.equal((await call('POST', '/api/invites/inv-1/accept', bogdan)).body.error, 'own_invite');
  assert.equal((await call('POST', '/api/invites/nope/accept', ana)).status, 404);

  const acc = await call('POST', '/api/invites/inv-1/accept', ana);
  assert.equal(acc.status, 200);
  assert.equal(acc.body.joined, true);
  assert.equal(acc.body.friend.name, 'Bogdan');
  assert.deepEqual(acc.body.friends.map((f) => f.id), ['google:1']);
  assert.equal((await call('POST', '/api/invites/inv-1/accept', ana)).body.joined, false);

  // The inviter learns about it.
  assert.deepEqual((await call('GET', '/api/social', bogdan)).body.friends.map((f) => f.name), ['Ana']);

  // Locations go to friends only.
  const carol = await signIn('3', 'Carol');
  await call('PUT', '/api/location', bogdan, { lat: 46.2, lon: 10.8, activity: 'SKIING', way: 'Red 53', battery: 80 });
  // Ana hasn't shared a position yet: she sees nobody.
  assert.equal((await call('GET', '/api/locations', ana)).body.friends.length, 0);
  await call('PUT', '/api/location', ana, { lat: 46.21, lon: 10.81, activity: 'LIFT' });
  const seen = (await call('GET', '/api/locations', ana)).body.friends;
  assert.equal(seen.length, 1);
  assert.equal(seen[0].way, 'Red 53');
  assert.equal((await call('GET', '/api/locations', carol)).body.friends.length, 0);

  await call('PUT', '/api/location', bogdan, { paused: true });
  assert.equal((await call('GET', '/api/locations', ana)).body.friends[0].paused, true);
  assert.equal((await call('GET', '/api/locations', ana)).body.friends[0].lat, undefined);

  // Unfriend removes both sides.
  await call('DELETE', '/api/friends/google:1', ana);
  assert.equal((await call('GET', '/api/social', bogdan)).body.friends.length, 0);
});

test('group invites put everyone in the group; only the inviter becomes a friend (members see each other as members)', async () => {
  const a = await signIn('10', 'A'), b = await signIn('11', 'B'), c = await signIn('12', 'C');
  await call('POST', '/api/invites', a, { id: 'g-inv', groupId: 'grp', groupName: 'Poiana', expiresAt: later });
  await call('POST', '/api/invites/g-inv/accept', b);
  const r = await call('POST', '/api/invites/g-inv/accept', c);
  assert.deepEqual(r.body.group.memberIds.sort(), ['google:10', 'google:11', 'google:12']);
  const bs = (await call('GET', '/api/social', b)).body;
  assert.deepEqual(bs.friends.map((f) => f.name).sort(), ['A']);
  assert.deepEqual(bs.groups[0].members.map((m) => m.name).sort(), ['A', 'B', 'C']);
  // Someone else can't hijack the group or the invite id.
  const d = await signIn('13', 'D');
  assert.equal((await call('POST', '/api/invites', d, { id: 'g-inv', expiresAt: later })).status, 409);
  assert.equal((await call('POST', '/api/invites', d, { id: 'x', groupId: 'grp', expiresAt: later })).status, 403);
});

test('expired invites and account deletion', async () => {
  const a = await signIn('20', 'A'), b = await signIn('21', 'B');
  await call('POST', '/api/invites', a, { id: 'old', expiresAt: Date.now() / 1000 - 1 });
  assert.equal((await call('POST', '/api/invites/old/accept', b)).status, 410);
  await call('POST', '/api/invites', a, { id: 'new', expiresAt: later });
  await call('POST', '/api/invites/new/accept', b);
  await call('DELETE', '/api/me', a);
  assert.equal((await call('GET', '/api/social', a)).status, 401);
  assert.equal((await call('GET', '/api/social', b)).body.friends.length, 0);
});

test('Sign in with Apple uses the name the app sends', async () => {
  const r = await call('POST', '/api/session', null, { idToken: 'a1|x', provider: 'apple', name: 'Ioana' });
  assert.equal(r.body.user.id, 'apple:a1');
  assert.equal(r.body.user.name, 'Ioana');
});

test('signing in again keeps the name friends know; only PUT /api/me changes it', async () => {
  const first = await call('POST', '/api/session', null, { idToken: 'nm|Bogdan' });
  assert.deepEqual([first.body.user.name, first.body.user.known], ['Bogdan', undefined]);
  await call('PUT', '/api/me', first.body.token, { name: 'Skier One' });
  const again = await call('POST', '/api/session', null, { idToken: 'nm|Bogdan', name: 'Bogdan' });
  assert.deepEqual([again.body.user.name, again.body.user.known], ['Skier One', true]);
  assert.equal((await call('GET', '/api/me', again.body.token)).body.name, 'Skier One');
  // Signed up without a name: the first one that comes is taken, and the app still asks.
  const none = await call('POST', '/api/auth/apple', null, { identityToken: 'nm2|Skier' });
  assert.equal(none.body.user.known, undefined);
  const named = await call('POST', '/api/auth/apple', null, { identityToken: 'nm2|Skier' });
  assert.equal(named.body.user.known, undefined);
  const later = await call('POST', '/api/auth/apple', null, { identityToken: 'nm2|Skier', fullName: 'Ana Pop' });
  assert.equal(later.body.user.name, 'Ana');
});

test('/api/auth/apple: name from the first sign-in, kept later; deletion revokes Apple access', async () => {
  const first = await call('POST', '/api/auth/apple', null, { identityToken: 'a2|x', authorizationCode: 'c1', fullName: 'Mihai Pop' });
  assert.equal(first.status, 200);
  assert.equal(first.body.user.id, 'apple:a2');
  assert.equal(first.body.user.name, 'Mihai');
  const again = await call('POST', '/api/auth/apple', null, { identityToken: 'a2|x' });
  assert.equal(again.body.user.name, 'Mihai');
  await call('DELETE', '/api/me', again.body.token);
  assert.deepEqual(revoked, ['rt-c1']);
});

test('/api/area builds the query from bbox, falls through busy mirrors and caches', async () => {
  const box = [46.15, 10.72, 46.33, 10.92];
  const body = { id: 'madonna-di-campiglio', name: 'Madonna di Campiglio', bbox: box, query: 'out everything;' };
  const first = await fetch(base + '/api/area', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
  assert.equal(first.status, 200);
  assert.equal(first.headers.get('x-pistio-cache'), 'miss');
  assert.deepEqual(await first.json(), { elements: [{ type: 'way', id: 1 }] });
  assert.equal(upstreamCalls.at(-1), mapQuery(box));
  const n = upstreamCalls.length;
  const second = await fetch(base + '/api/area', { method: 'POST', headers: { 'content-type': 'application/json', 'accept-encoding': 'gzip' }, body: JSON.stringify(body) });
  assert.equal(second.headers.get('x-pistio-cache'), 'hit');
  assert.equal((await second.json()).elements.length, 1);
  assert.equal(upstreamCalls.length, n);
  const huge = await call('POST', '/api/area', null, { bbox: [40, 5, 48, 15] });
  assert.equal(huge.status, 400);
});

test('shake: both see each other, friends only once both confirm (Apple and Google alike)', async () => {
  const ios = (await call('POST', '/api/session', null, { idToken: 'shake-ios', provider: 'apple' })).body.token;
  const android = await signIn('shake-android', 'Dan');
  const [a, b] = await Promise.all([
    call('POST', '/api/shake', ios, { lat: 46.2000, lon: 10.8000, accuracy: 20 }),
    new Promise((r) => setTimeout(r, 300)).then(() => call('POST', '/api/shake', android, { lat: 46.2003, lon: 10.8002, accuracy: 15 })),
  ]);
  assert.deepEqual(a.body.people.map((p) => p.id), ['google:shake-android']);
  assert.deepEqual(b.body.people.map((p) => p.id), ['apple:shake-ios']);
  assert.equal(b.body.people[0].name, 'Skier');

  // Picking someone who wasn't in my shake is refused.
  assert.equal((await call('POST', '/api/shake/pick', ios, { id: 'google:1' })).status, 409);

  // Not friends until both confirm.
  const first = call('POST', '/api/shake/pick', ios, { id: 'google:shake-android' });
  await new Promise((r) => setTimeout(r, 200));
  assert.equal((await call('GET', '/api/social', ios)).body.friends.length, 0);
  const second = await call('POST', '/api/shake/pick', android, { id: 'apple:shake-ios' });
  assert.equal(second.body.matched, true);
  assert.equal((await first).body.matched, true);
  assert.deepEqual(second.body.friends.map((f) => f.id), ['apple:shake-ios']);
  assert.deepEqual((await call('GET', '/api/social', ios)).body.friends.map((f) => f.id), ['google:shake-android']);

  // The answer got lost and the phone asks again: still friends.
  assert.equal((await call('POST', '/api/shake/pick', ios, { id: 'google:shake-android', wait: 2 })).body.matched, true);

  // Far apart: nobody found.
  const far = await signIn('shake-far', 'Far');
  const [c, d] = await Promise.all([
    call('POST', '/api/shake', android, { lat: 46.2, lon: 10.8 }),
    call('POST', '/api/shake', far, { lat: 45.6, lon: 25.5 }),
  ]);
  assert.deepEqual(c.body.people, []);
  assert.deepEqual(d.body.people, []);

  // How each shake went is in the logs, without where it was.
  const logged = async () => (await pool.query("SELECT event, data FROM logs WHERE user_id = 'google:shake-android' ORDER BY id")).rows;
  while ((await logged()).length < 3) await new Promise((r) => setTimeout(r, 20));
  assert.deepEqual((await logged()).map((l) => [l.event, l.data.found ?? l.data.matched, l.data.position]),
    [['shake', 1, true], ['shake_pick', true, undefined], ['shake', 0, true]]);
  assert.ok(!JSON.stringify(await logged()).includes('46.2'));
});

test('photos: Google picture by default, my upload wins, friends see it, delete goes back', async () => {
  const pool2 = pool;
  const a = await signIn('photo-a', 'Ana');
  const b = await signIn('photo-b', 'Ben');
  await pool2.query("UPDATE users SET picture = 'https://lh3.googleusercontent.com/a/x' WHERE id = 'google:photo-a'");
  await call('POST', '/api/invites', a, { id: 'inv-photo', expiresAt: later });
  await call('POST', '/api/invites/inv-photo/accept', b);
  const seen = async () => (await call('GET', '/api/social', b)).body.friends.find((f) => f.id === 'google:photo-a').picture;
  assert.equal(await seen(), 'https://lh3.googleusercontent.com/a/x');

  const jpeg = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(200, 7)]);
  assert.equal((await call('PUT', '/api/me/photo', a, { image: 'nope' })).status, 400);
  const up = await call('PUT', '/api/me/photo', a, { image: jpeg.toString('base64') });
  assert.equal(up.status, 200);
  assert.match(up.body.picture, /^\/api\/photos\/google:photo-a\?v=\d+$/);
  assert.equal(await seen(), up.body.picture);
  assert.equal((await call('GET', '/api/me', a)).body.customPhoto, true);

  const img = await fetch(base + up.body.picture);
  assert.equal(img.headers.get('content-type'), 'image/jpeg');
  assert.equal(Buffer.from(await img.arrayBuffer()).length, jpeg.length);

  // Signing in again keeps my upload.
  await signIn('photo-a', 'Ana');
  assert.equal(await seen(), up.body.picture);

  assert.equal((await call('DELETE', '/api/me/photo', a)).body.picture, 'https://lh3.googleusercontent.com/a/x');
  assert.equal(await seen(), 'https://lh3.googleusercontent.com/a/x');
  assert.equal((await fetch(base + up.body.picture)).status, 404);
});

test('locations: before my day starts, where I am now finds friends already skiing', async () => {
  const me = await signIn('early-me', 'Dora');
  const sergiu = await signIn('early-s', 'Sergiu');
  const daniel = await signIn('early-d', 'Daniel');
  const elsewhere = await signIn('early-e', 'Emil');
  for (const [inv, who] of [['inv-early-s', sergiu], ['inv-early-d', daniel], ['inv-early-e', elsewhere]]) {
    await call('POST', '/api/invites', me, { id: inv, expiresAt: later });
    await call('POST', '/api/invites/' + inv + '/accept', who);
  }
  await call('PUT', '/api/location', sergiu, { lat: 46.23, lon: 10.83, area: 'madonna-di-campiglio', activity: 'SKIING' });
  await call('PUT', '/api/location', daniel, { lat: 46.22, lon: 10.82, area: 'madonna-di-campiglio', activity: 'LIFT' });
  await call('PUT', '/api/location', elsewhere, { lat: 45.93, lon: 6.87, area: 'chamonix' });
  // Daniel finished an hour ago: still on the map for a while, but not skiing.
  await pool.query(`UPDATE locations SET updated_at = updated_at - 3600 WHERE user_id = 'google:early-d'`);

  // Nothing shared today and no place given: nobody, as before.
  assert.deepEqual((await call('GET', '/api/locations', me)).body.friends, []);
  // At Campiglio now (not stored, not shown to anyone).
  const at = '/api/locations?lat=46.24&lon=10.84&area=madonna-di-campiglio';
  const seen = (await call('GET', at, me)).body.friends;
  assert.deepEqual(seen.map((f) => [f.name, f.skiing]).sort(), [['Daniel', false], ['Sergiu', true]]);
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM locations WHERE user_id = 'google:early-me'`)).rows[0].n, 0);
  // The other way round: my friends don't see me.
  assert.deepEqual((await call('GET', '/api/locations', sergiu)).body.friends, []);
  // A place at another ski area, or nonsense, finds nobody from here.
  assert.deepEqual((await call('GET', '/api/locations?lat=45.92&lon=6.86&area=chamonix', me)).body.friends.map((f) => f.name), ['Emil']);
  assert.deepEqual((await call('GET', '/api/locations?lat=abc&lon=10.84', me)).body.friends, []);
  assert.deepEqual((await call('GET', '/api/locations?lat=0&lon=0', me)).body.friends, []);
  // Sharing paused: no friends, whatever place the app sends.
  await call('PUT', '/api/location', me, { paused: true });
  assert.deepEqual((await call('GET', at, me)).body.friends, []);
});

test('locations: only friends at the same ski area see each other', async () => {
  const a = await signIn('area-a', 'Andrei');
  const b = await signIn('area-b', 'Bianca');
  await call('POST', '/api/invites', a, { id: 'inv-area', expiresAt: later });
  await call('POST', '/api/invites/inv-area/accept', b);
  const seenBy = async (t) => (await call('GET', '/api/locations', t)).body.friends.map((f) => f.name);

  // Andrei at Campiglio, Bianca at home in Bucharest: neither sees the other.
  await call('PUT', '/api/location', a, { lat: 46.23, lon: 10.83 });
  await call('PUT', '/api/location', b, { lat: 44.43, lon: 26.10 });
  assert.deepEqual(await seenBy(a), []);
  assert.deepEqual(await seenBy(b), []);

  // Both at Campiglio (old apps send no area id: distance decides).
  await call('PUT', '/api/location', b, { lat: 46.20, lon: 10.78 });
  assert.deepEqual(await seenBy(a), ['Bianca']);
  assert.deepEqual(await seenBy(b), ['Andrei']);

  // With area ids on both sides, the id decides: next valley over, a different ski area.
  await call('PUT', '/api/location', a, { lat: 46.23, lon: 10.83, area: 'madonna-di-campiglio' });
  await call('PUT', '/api/location', b, { lat: 46.25, lon: 10.86, area: 'pinzolo' });
  assert.deepEqual(await seenBy(a), []);
  await call('PUT', '/api/location', b, { lat: 46.21, lon: 10.80, area: 'madonna-di-campiglio' });
  assert.deepEqual(await seenBy(a), ['Bianca']);

  // Paused shows as paused only to friends at the same area.
  await call('PUT', '/api/location', b, { paused: true });
  assert.equal((await call('GET', '/api/locations', a)).body.friends[0].paused, true);
  await call('PUT', '/api/location', a, { lat: 44.43, lon: 26.10 });
  assert.deepEqual(await seenBy(a), []);
});

test('lift waits: measured queues come back as live waits at the same area only', async () => {
  const a = await signIn('q1', 'Queuer');
  const b = await signIn('q2', 'Other');
  const t = Date.now() / 1000;
  assert.equal((await call('POST', '/api/queues', null, { area: 'x', samples: [] })).status, 401);
  const r = await call('POST', '/api/queues', a, { area: 'madonna', samples: [
    { liftId: 'w1', wait: 300, measuredAt: t - 60, ride: 420 }, { liftId: 'w1', wait: -1, measuredAt: t, ride: 420 },
    { liftId: 'w1', wait: 300, measuredAt: t - 60 }] });
  assert.equal(r.body.stored, 1);
  await call('POST', '/api/queues', b, { area: 'madonna', samples: [{ liftId: 'w1', wait: 240, measuredAt: t - 30, ride: 400 }] });
  const live = await call('GET', '/api/queues?area=madonna', b);
  assert.equal(live.body.lifts.length, 1);
  assert.equal(live.body.lifts[0].samples, 2);
  assert.equal((await call('GET', '/api/queues?area=elsewhere', b)).body.lifts.length, 0);
});

test('lift waits: a measurement sent again (older apps, on every launch) is stored once, with the whole ride', async () => {
  const a = await signIn('q3', 'Relauncher');
  const t = Date.now() / 1000;
  const at = t - 900.0002277;
  const post = (ride, extra = {}) => call('POST', '/api/queues', a, { area: 'campiglio', samples: [
    { liftId: 'osm-way-47405266', wait: 0, measuredAt: at, ride, slot: 23, dayType: 'wd', ...extra }] });
  // First sent ~30 s into the ride, then again after each relaunch with the ride as recomputed.
  assert.equal((await post(31)).body.stored, 1);
  for (const ride of [572, 572, 587, 587]) {
    const r = await post(ride);
    assert.equal(r.status, 200);
    assert.equal(r.body.stored, 0);
  }
  const rows = async () => (await pool.query("SELECT wait_s, ride_s FROM queue_samples WHERE user_id = 'google:q3'")).rows;
  assert.deepEqual(await rows(), [{ wait_s: 0, ride_s: 587 }]);
  // A shorter or implausible re-send never shortens it.
  await post(100, { liftLength: 2271 });
  await post(450);
  assert.deepEqual(await rows(), [{ wait_s: 0, ride_s: 587 }]);
  // From apps that send the lift length: a ride faster than any lift is not kept as a ride, the wait still is.
  const r = await call('POST', '/api/queues', a, { area: 'campiglio', samples: [
    { liftId: 'osm-way-47405315', wait: 55, measuredAt: t - 300, ride: 94, liftLength: 1329 },
    { liftId: 'osm-way-47405315', wait: 55, measuredAt: t - 300, ride: 94, liftLength: 1329 }] });
  assert.equal(r.body.stored, 1);
  assert.deepEqual((await pool.query("SELECT wait_s, ride_s FROM queue_samples WHERE user_id = 'google:q3' AND lift_id = 'osm-way-47405315'")).rows,
    [{ wait_s: 55, ride_s: null }]);
  const live = await call('GET', '/api/queues?area=campiglio', a);
  assert.equal(live.status, 200);
  assert.deepEqual(live.body.lifts.map((l) => [l.liftId, l.samples]), [['osm-way-47405266', 1], ['osm-way-47405315', 1]]);
});

test('lift waits: the one-off cleanup backs up duplicates, keeps the whole ride, and is safe to run again', async () => {
  // As production was before this migration: no unique index, the same measurement stored several times.
  await pool.query('DROP INDEX queue_samples_user_lift_at');
  const ins = (user, lift, at, ride) => pool.query(
    "INSERT INTO queue_samples (area, lift_id, wait_s, measured_at, user_id, ride_s, slot, day_type) VALUES ('dd', $1, 22, $2, $3, $4, 24, 'wd')",
    [lift, at, user, ride]);
  for (const ride of [101, 106, 428, 436, 436]) await ins('u:1', 'L1', 1797592155.000248, ride);
  for (const ride of [94, 348, 348]) await ins('u:1', 'L2', 1797583577.0001874, ride);
  for (const ride of [33, 145]) await ins('u:2', 'L1', 1797589731.0005026, ride);
  await ins('u:2', 'L1', 1797593629.0001893, 93); // no duplicate: untouched
  await ins('u:2', 'L3', 1797593000, null); // no ride at all
  await ins('u:2', 'L3', 1797593000, null);
  const before = (await pool.query("SELECT count(*)::int AS n FROM queue_samples WHERE area = 'dd'")).rows[0].n;
  await migrate(pool);
  await migrate(pool); // a second deploy: nothing more happens
  const kept = (await pool.query("SELECT user_id, lift_id, ride_s FROM queue_samples WHERE area = 'dd' ORDER BY user_id, lift_id, measured_at")).rows;
  assert.deepEqual(kept.map((r) => `${r.user_id} ${r.lift_id} ${r.ride_s}`),
    ['u:1 L1 436', 'u:1 L2 348', 'u:2 L1 145', 'u:2 L1 93', 'u:2 L3 null']);
  const backup = (await pool.query("SELECT count(*)::int AS n FROM queue_samples_dupes_20261218 WHERE area = 'dd'")).rows[0].n;
  assert.equal(backup + kept.length, before); // every row is in one place or the other
  assert.equal(backup, 4 + 2 + 1 + 1);
  // Now the index guards it.
  await assert.rejects(ins('u:1', 'L1', 1797592155.000248, 436));
});

test('logs: stored with or without a session', async () => {
  const a = await signIn('l1', 'Logger');
  const body = { deviceId: 'dev-1', platform: 'android', appVersion: '1.0.1', build: '6',
    events: [{ ts: Date.now() / 1000, category: 'routing', event: 'route', data: { eta: 300 } }] };
  assert.equal((await call('POST', '/api/logs', a, body)).body.stored, 1);
  assert.equal((await call('POST', '/api/logs', null, body)).body.stored, 1);
  const rows = (await pool.query("SELECT user_id FROM logs WHERE device_id = 'dev-1' ORDER BY id")).rows;
  assert.deepEqual(rows.map((r) => r.user_id), ['google:l1', null]);
  // Resent with the same event id (a retry after a lost reply): stored once.
  const again = { ...body, events: [{ ...body.events[0], id: 'e-1' }] };
  assert.equal((await call('POST', '/api/logs', null, again)).body.stored, 1);
  assert.equal((await call('POST', '/api/logs', null, again)).body.stored, 0);
});

test('store reviewer sign-in: a session with two demo friends at Campiglio, refreshed each time', async () => {
  assert.equal((await call('POST', '/api/auth/review', null, { email: 'review@pistio.app', password: 'nope' })).status, 401);
  const r = await call('POST', '/api/auth/review', null, { email: 'Review@pistio.app', password: 'test-only' });
  assert.equal(r.status, 200);
  assert.deepEqual(r.body.user, { id: 'review:play', name: 'Play Reviewer' });
  const token = r.body.token;
  const social = await call('GET', '/api/social', token);
  assert.deepEqual(social.body.friends.map((f) => f.name).sort(), ['Elena', 'Marco']);
  const back = await pool.query(`SELECT user_id FROM friendships WHERE friend_id = 'review:play' ORDER BY user_id`);
  assert.deepEqual(back.rows.map((x) => x.user_id), ['review:friend-1', 'review:friend-2']);
  // The reviewer is placed at Campiglio until the phone shares, so the friends show on the map.
  const locs = await call('GET', '/api/locations', token);
  assert.deepEqual(locs.body.friends.map((f) => f.name).sort(), ['Elena', 'Marco']);
  const marco = locs.body.friends.find((f) => f.name === 'Marco');
  assert.equal(marco.heading.name, 'Elena');
  assert.ok(marco.heading.etaAt > Date.now() / 1000);
  await pool.query(`UPDATE locations SET updated_at = 1 WHERE user_id LIKE 'review:friend-%'`);
  const again = await call('POST', '/api/auth/review', null, { email: 'review@pistio.app', password: 'test-only' });
  assert.equal(again.status, 200);
  const fresh = await pool.query(`SELECT count(*)::int AS n FROM locations WHERE user_id LIKE 'review:friend-%' AND updated_at > $1`,
    [Date.now() / 1000 - 60]);
  assert.equal(fresh.rows[0].n, 2);
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM friendships WHERE user_id = 'review:play'`)).rows[0].n, 2);
});

test('locations: heading to and late fixes from a phone that was offline', async () => {
  const a = await signIn('head-a', 'Alina');
  const b = await signIn('head-b', 'Bogdan');
  await call('POST', '/api/invites', a, { id: 'inv-head', expiresAt: later });
  await call('POST', '/api/invites/inv-head/accept', b);
  const t = Date.now() / 1000;
  const friend = async () => (await call('GET', '/api/locations', a)).body.friends[0];
  await call('PUT', '/api/location', a, { lat: 46.23, lon: 10.83, area: 'madonna-di-campiglio' });

  // Navigating: friends see where to and when.
  const heading = { name: 'Rifugio Graffer', lat: 46.2369, lon: 10.8344, kind: 'poi', ref: 'n42', etaAt: t + 420 };
  const put = await call('PUT', '/api/location', b, { lat: 46.22, lon: 10.82, area: 'madonna-di-campiglio', activity: 'SKIING', heading, battery: 41, charging: true });
  assert.equal(put.body.stored, true);
  let f = await friend();
  assert.deepEqual(f.heading, { ...heading, etaAt: Math.round(t + 420) });
  assert.equal(f.battery, 41);
  assert.equal(f.charging, true, 'charging travels with the battery reading');

  // Offline for a while: the fix that arrives late keeps its real time, so it shows as "5 min ago".
  await call('PUT', '/api/location', b, { lat: 46.225, lon: 10.825, area: 'madonna-di-campiglio', at: t + 30, heading });
  const late = await call('PUT', '/api/location', b, { lat: 46.2, lon: 10.8, area: 'madonna-di-campiglio', at: t - 300 });
  assert.equal(late.body.stored, false, 'an older fix never replaces a newer one');
  f = await friend();
  assert.equal(f.lat, 46.225);
  assert.ok(Math.abs(f.updatedAt - Math.min(t + 30, Date.now() / 1000)) < 2);

  // Arrived or stopped navigating: the heading goes. A future time is clamped to now.
  await call('PUT', '/api/location', b, { lat: 46.2369, lon: 10.8344, area: 'madonna-di-campiglio', at: t + 3600 });
  f = await friend();
  assert.equal(f.heading, undefined);
  assert.ok(f.updatedAt <= Date.now() / 1000 + 1);

  // Paused: no position and no destination.
  await call('PUT', '/api/location', b, { lat: 46.23, lon: 10.83, area: 'madonna-di-campiglio', heading });
  await call('PUT', '/api/location', b, { paused: true });
  f = await friend();
  assert.equal(f.paused, true);
  assert.equal(f.heading, undefined);

  // Privacy as before: a friend at another ski area sees neither.
  await call('PUT', '/api/location', b, { lat: 46.23, lon: 10.83, area: 'madonna-di-campiglio', heading });
  await call('PUT', '/api/location', a, { lat: 44.43, lon: 26.10, area: 'bucharest' });
  assert.deepEqual((await call('GET', '/api/locations', a)).body.friends, []);
});

test('shared rides: friends at the same area see, follow and get told it ended', async () => {
  const bogdan = await signIn('ride-1', 'Bogdan');
  const ana = await signIn('ride-2', 'Ana');
  const stranger = await signIn('ride-3', 'Stranger');
  await call('POST', '/api/invites', bogdan, { id: 'inv-ride', expiresAt: later });
  await call('POST', '/api/invites/inv-ride/accept', ana);
  const graffer = { lat: 46.2465, lon: 10.8530, name: 'Rifugio Graffer', kind: 'poi', ref: 'n42' };
  for (const [tok, lat] of [[bogdan, 46.2305], [ana, 46.2290], [stranger, 46.2280]]) {
    await call('PUT', '/api/location', tok, { lat, lon: 10.8235, area: 'madonna-di-campiglio' });
  }

  assert.equal((await call('POST', '/api/shares', null, { destination: graffer })).status, 401);
  assert.equal((await call('POST', '/api/shares', bogdan, { destination: { name: 'nowhere' } })).body.error, 'bad_destination');
  const made = await call('POST', '/api/shares', bogdan, { destination: graffer });
  assert.equal(made.status, 200);
  const id = made.body.share.id;
  assert.equal(made.body.share.destination.name, 'Rifugio Graffer');
  assert.equal(made.body.share.area, 'madonna-di-campiglio');
  assert.deepEqual(made.body.share.followers, []);

  // A friend at the same area sees it; a stranger next to us doesn't.
  const seen = await call('GET', '/api/shares', ana);
  assert.deepEqual(seen.body.shares.map((s) => [s.id, s.owner.name, s.following, s.ended]), [[id, 'Bogdan', false, false]]);
  assert.equal(seen.body.mine, null);
  assert.deepEqual((await call('GET', '/api/shares', stranger)).body.shares, []);
  assert.equal((await call('POST', `/api/shares/${id}/follow`, stranger)).status, 404);

  // Ana goes home: gone for her.
  await call('PUT', '/api/location', ana, { lat: 44.43, lon: 26.10, area: 'bucharest' });
  assert.deepEqual((await call('GET', '/api/shares', ana)).body.shares, []);
  await call('PUT', '/api/location', ana, { lat: 46.2290, lon: 10.8235, area: 'madonna-di-campiglio' });

  // Follow: the sharer sees who.
  const f = await call('POST', `/api/shares/${id}/follow`, ana);
  assert.equal(f.status, 200);
  assert.equal(f.body.share.following, true);
  assert.equal(f.body.share.followerCount, 1);
  const mine = (await call('GET', '/api/shares', bogdan)).body.mine;
  assert.deepEqual(mine.followers.map((x) => x.name), ['Ana']);

  // Only the sharer ends it; the follower then sees it as ended.
  assert.equal((await call('POST', `/api/shares/${id}/end`, ana)).status, 404);
  assert.equal((await call('POST', `/api/shares/${id}/end`, bogdan)).status, 200);
  const after = (await call('GET', '/api/shares', ana)).body.shares;
  assert.deepEqual(after.map((s) => [s.id, s.ended, s.following]), [[id, true, true]]);
  assert.equal((await call('GET', '/api/shares', bogdan)).body.mine, null);
  assert.equal((await call('POST', `/api/shares/${id}/follow`, ana)).status, 410);

  // A new share ends the old one; unfollowing works; 30 minutes end it too.
  const two = (await call('POST', '/api/shares', bogdan, { destination: graffer })).body.share.id;
  const three = (await call('POST', '/api/shares', bogdan, { destination: { ...graffer, name: 'Top of Spinale' } })).body.share.id;
  assert.equal((await pool.query('SELECT ended FROM ride_shares WHERE id = $1', [two])).rows[0].ended, true);
  await call('POST', `/api/shares/${three}/follow`, ana);
  assert.equal((await call('DELETE', `/api/shares/${three}/follow`, ana)).status, 200);
  assert.equal((await call('GET', '/api/shares', bogdan)).body.mine.followers.length, 0);
  await pool.query('UPDATE ride_shares SET ends_at = $2 WHERE id = $1', [three, Date.now() / 1000 - 1]);
  assert.deepEqual((await call('GET', '/api/shares', ana)).body.shares, []);

  // Deleting the account removes its shares.
  await call('DELETE', '/api/me', bogdan);
  assert.equal((await pool.query(`SELECT count(*)::int AS n FROM ride_shares WHERE owner_id = 'google:ride-1'`)).rows[0].n, 0);
});

test('shared rides: the store reviewer and real people never see each other', async () => {
  const r = await call('POST', '/api/auth/review', null, { email: 'review@pistio.app', password: 'test-only' });
  const reviewer = r.body.token;
  const real = await signIn('ride-real', 'Real');
  // Even if a real person befriended the reviewer, shares stay apart.
  await call('POST', '/api/invites', real, { id: 'inv-ride-review', expiresAt: later });
  await call('POST', '/api/invites/inv-ride-review/accept', reviewer);
  await call('PUT', '/api/location', real, { lat: 46.2300, lon: 10.8240, area: 'madonna-di-campiglio' });
  await call('PUT', '/api/location', reviewer, { lat: 46.2290, lon: 10.8270, area: 'madonna-di-campiglio' });
  const dest = { lat: 46.2465, lon: 10.8530, name: 'Rifugio Graffer' };
  const realShare = (await call('POST', '/api/shares', real, { destination: dest })).body.share.id;
  const reviewShare = (await call('POST', '/api/shares', reviewer, { destination: dest })).body.share.id;
  assert.deepEqual((await call('GET', '/api/shares', reviewer)).body.shares, []);
  assert.deepEqual((await call('GET', '/api/shares', real)).body.shares, []);
  assert.equal((await call('POST', `/api/shares/${realShare}/follow`, reviewer)).status, 404);
  assert.equal((await call('POST', `/api/shares/${reviewShare}/follow`, real)).status, 404);
});

test('locations: leaving the ski area ends seeing each other, and an earlier fix does not bring it back', async () => {
  const a = await signIn('away-a', 'Ana');
  const b = await signIn('away-b', 'Bogdan');
  await pool.query(`INSERT INTO friendships (user_id, friend_id, since, via_invite)
    VALUES ('google:away-a', 'google:away-b', 0, 'x'), ('google:away-b', 'google:away-a', 0, 'x')`);
  const t = Date.now() / 1000;
  const here = { lat: 46.23, lon: 10.83, area: 'madonna-di-campiglio', activity: 'SKIING', dayStart: t - 600 };
  const seenBy = async (tok) => (await call('GET', '/api/locations', tok)).body.friends.map((f) => f.name);
  await call('PUT', '/api/location', a, here);
  await call('PUT', '/api/location', b, here);
  assert.deepEqual(await seenBy(a), ['Bogdan']);
  assert.equal((await call('PUT', '/api/location', b, { away: true })).status, 200);
  assert.deepEqual(await seenBy(a), []);
  assert.deepEqual(await seenBy(b), []);
  assert.equal((await call('POST', '/api/conditions/reports', b, { kind: 'icy' })).status, 403);
  await call('PUT', '/api/location', b, { ...here, at: t - 300 });
  assert.deepEqual(await seenBy(a), []);
  // Back the next morning.
  await call('PUT', '/api/location', b, { ...here, at: t + 30 });
  assert.deepEqual(await seenBy(a), ['Bogdan']);
});

test('the invite page signs someone up and makes friends before they have the app', async () => {
  const from = await signIn('web-1', 'Bogdan');
  await call('POST', '/api/invites', from, { id: 'web-inv', expiresAt: later });
  const r = await call('POST', '/api/invites/web-inv/web', null, { credential: 'web-2|Anca' });
  assert.equal(r.status, 200);
  assert.deepEqual(r.body, { joined: true, name: 'Anca', friend: 'Bogdan' });
  // The page learns nothing else, and the app (same Google account) finds the friend already there.
  const anca = await signIn('web-2', 'Anca');
  const s = await call('GET', '/api/social', anca);
  assert.deepEqual(s.body.friends.map((f) => f.name), ['Bogdan']);
  assert.equal((await call('POST', '/api/invites/web-inv/web', null, { credential: 'web-2|Anca' })).body.joined, false);
  assert.equal((await call('POST', '/api/invites/web-inv/web', null, {})).status, 400);
  assert.equal((await call('POST', '/api/invites/web-inv/web', null, { credential: 'broken' })).status, 401);
  assert.equal((await call('POST', '/api/invites/nope/web', null, { credential: 'web-3|Dan' })).status, 404);
});

test('locations: a phone on a break is "seen" when it checks in, and nothing about its position changes', async () => {
  const a = await signIn('seen-a', 'Ana'), b = await signIn('seen-b', 'Bogdan');
  await call('POST', '/api/invites', a, { id: 'inv-seen', expiresAt: later });
  await call('POST', '/api/invites/inv-seen/accept', b);
  const t = Date.now() / 1000, id = 'google:seen-b', hour = t - 3600;
  const place = { lat: 46.23, lon: 10.83, area: 'madonna-di-campiglio' };
  const bogdan = async () => (await call('GET', '/api/locations', a)).body.friends[0];
  const seenAt = async () => (await pool.query('SELECT seen_at FROM locations WHERE user_id = $1', [id])).rows[0]?.seen_at ?? null;
  const checkIn = () => call('GET', '/api/locations?live=1', b);
  await call('PUT', '/api/location', a, { ...place, activity: 'SKIING' });

  // No position of mine: nothing to note, no row made.
  assert.equal((await checkIn()).status, 200);
  assert.equal((await pool.query('SELECT 1 FROM locations WHERE user_id = $1', [id])).rowCount, 0);

  await call('PUT', '/api/location', b, { ...place, activity: 'STOPPED', at: hour });
  const before = await bogdan();
  assert.equal(before.seenAt, undefined);
  // An app that doesn't say it's live (older, or no day running) isn't seen by asking.
  await call('GET', '/api/locations', b);
  await call('GET', '/api/locations?lat=46.23&lon=10.83&area=madonna-di-campiglio', b);
  assert.equal(await seenAt(), null);

  assert.deepEqual((await checkIn()).body.friends.map((f) => f.name), ['Ana']);
  const { seenAt: seen, ...rest } = await bogdan();
  assert.ok(Math.abs(seen - Date.now() / 1000) < 5);
  assert.deepEqual(rest, before, 'same position, same age, not "skiing", still since the same time');
  assert.equal(before.skiing, false);
  // Told again too soon: not written again. Later: it is.
  await checkIn();
  assert.equal(await seenAt(), seen);
  await pool.query('UPDATE locations SET seen_at = seen_at - 60 WHERE user_id = $1', [id]);
  await checkIn();
  assert.ok(await seenAt() > seen);
  // The old fix sent again (every 5 min while paused) changes neither; a newer one makes the check-in old news.
  await call('PUT', '/api/location', b, { ...place, activity: 'STOPPED', at: hour });
  assert.equal((await bogdan()).updatedAt, before.updatedAt);
  assert.ok((await bogdan()).seenAt > seen);
  await pool.query('UPDATE locations SET seen_at = $2 WHERE user_id = $1', [id, t - 600]);
  await call('PUT', '/api/location', b, { ...place, activity: 'SKIING' });
  assert.equal((await bogdan()).seenAt, undefined);

  // Sharing off, and gone from the area: forgotten, and a late check-in brings nothing back.
  for (const gone of [{ paused: true }, { away: true }]) {
    await call('PUT', '/api/location', b, { ...place, activity: 'STOPPED' });
    await pool.query('UPDATE locations SET seen_at = $2 WHERE user_id = $1', [id, t + 60]);
    await call('PUT', '/api/location', b, gone);
    assert.equal(await seenAt(), null);
    await checkIn();
    assert.equal(await seenAt(), null);
    assert.equal((await bogdan())?.seenAt, undefined);
  }
  // A check-in doesn't keep an old position on the map.
  await call('PUT', '/api/location', b, { ...place, activity: 'STOPPED' });
  await pool.query('UPDATE locations SET updated_at = $2 WHERE user_id = $1', [id, t - 13 * 3600]);
  await checkIn();
  assert.equal(await seenAt(), null);
  assert.equal(await bogdan(), undefined);

  // Someone who isn't a friend, or whom I blocked, sees none of it (the same rule as the position).
  await call('PUT', '/api/location', b, { ...place, activity: 'STOPPED' });
  await call('DELETE', '/api/friends/google:seen-b', a);
  await checkIn();
  assert.equal(await bogdan(), undefined);
});
