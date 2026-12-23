// Organizers at /partners against a real Postgres (TEST_DATABASE_URL): whose event is whose, what waits for staff, and the
// messages to everyone going. A made-up clock, and pushes that go nowhere.
import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';

const CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
const at = (s) => Date.parse(s) / 1000;
let pool, server, base, app, t; const pushes = []; const told = [];
const env = { EVENTS_STAFF: 'staff@example.com' };
const push = { send: async (tokens, msg) => { pushes.push({ to: tokens.map((x) => x.token), ...msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (x) => { if (x === 'bad') throw Error('bad'); return { id: `google:${x}`, name: x, email: x === 'nomail' ? null : `${x}@Example.com`, emailVerified: x !== 'unverified', audience: x === 'phone' ? 'other-client' : CLIENT }; };
const quiet = { log() {}, error() {} };

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;'); await migrate(pool);
  app = createApp({ pool, verify, push, overpass: {}, env, maps: { prepare: async () => {} }, eventOptions: { sweepMs: 0, now: () => t, log: quiet, limit: () => true, notifyAdmin: async (s) => { told.push(s); } },
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 }, briefingTiming: { sweepMs: 0 } });
  server = http.createServer(app); await new Promise((r) => server.listen(0, '127.0.0.1', r)); base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });
beforeEach(async () => {
  t = at('2026-12-24T10:00:00Z'); pushes.length = 0; told.length = 0; delete env.EVENTS_APPROVAL;
  for (const x of ['events', 'event_submissions', 'users']) await pool.query(`DELETE FROM ${x}`);
});

const page = (api, cookie) => async (path, body, who, { origin = 'https://pistioapp.com', method = body === undefined ? 'GET' : 'POST' } = {}) => {
  const r = await fetch(`${base}${api}/${path}`, { method, headers: { 'content-type': 'application/json', origin, cookie: `${cookie}=${who}` }, body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: /json/.test(r.headers.get('content-type')) ? await r.json() : null };
};
const ana = (path, body, who = 'ana', o) => page('/api/partners/events', '__Secure-pistioPartner')(path, body, who, o);
const staff = (path, body, who = 'staff') => page('/api/admin/events', '__Secure-pistioStaff')(path, body, who);
async function app1(method, path, token, body) {
  const r = await fetch(base + path, { method, headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
async function skier(sub, lang = 'en') {
  const s = (await app1('POST', '/api/session', null, { idToken: sub })).body.token;
  await app1('PUT', '/api/push-token', s, { token: `${sub}-0`, platform: 'ios', lang, tz: 'Europe/Bucharest' });
  return s;
}
const race = (x = {}) => ({ title: { ro: 'Cursa de noapte' }, description: { en: 'Two runs under the lights.' }, organizer: 'Club', category: 'race', locality: 'Sinaia', country: 'RO', startDate: '2026-12-27', startTime: '19:00', show: 'everyone', ...x });
const JPEG = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3]).toString('base64');
/** An event of ana's that people can see. */
async function live(x = {}, who = 'ana') {
  assert.deepEqual((await ana('send', { data: race(x) }, who)).body, { ok: true, live: false });
  const s = (await staff('list')).body.submissions.at(-1); const { event } = (await staff('submission', { id: s.id })).body;
  const r = await staff('save', { id: event.id, version: event.version, action: 'publish', data: { ...event.data, title: { en: 'Night race', ro: 'Cursa de noapte' }, description: { en: 'Two runs.', ro: 'Două manșe.' }, audience: { everyone: true } } });
  assert.equal(r.status, 200, JSON.stringify(r.body)); pushes.length = 0; told.length = 0;
  return r.body.event;
}
const mine = async (who = 'ana') => (await ana('list', undefined, who)).body;

test('anyone with a Google account gets in, only from our page, and never into the staff pages', async () => {
  assert.equal((await ana('list')).status, 200);
  assert.equal((await ana('list', undefined, 'bad')).status, 401);
  for (const who of ['unverified', 'nomail', 'phone']) assert.equal((await ana('list', undefined, who)).status, 403, who);
  assert.equal((await ana('send', {}, 'ana', { origin: 'https://evil.example' })).status, 403);
  for (const x of ['constructor', 'cover', 'list/00000000-0000-4000-8000-000000000001', 'cover/x', 'cover/00000000-0000-4000-8000-000000000001/x']) assert.equal((await ana(x)).status, 404, x);
  assert.equal((await staff('list', undefined, 'ana')).status, 403);
  const r = await fetch(`${base}/api/admin/events/list`, { headers: { cookie: '__Secure-pistioPartner=staff' } }); assert.equal(r.status, 401);
  const to = await fetch(`${base}/partners`, { redirect: 'manual' }); assert.equal(to.headers.get('location'), '/partners/');
  const session = await fetch(`${base}/api/partners/session`, { method: 'POST', headers: { origin: 'https://pistioapp.com' }, body: JSON.stringify({ credential: 'ana' }) });
  assert.match(session.headers.get('set-cookie'), /^__Secure-pistioPartner=ana; Path=\/api\/partners; Max-Age=3600; Secure; HttpOnly; SameSite=Strict$/);
  const site = new URL('../../site/', import.meta.url); const html = readFileSync(new URL('partners/index.html', site), 'utf8');
  assert.doesNotMatch(html, /<script>/); for (const [, f] of html.matchAll(/(?:src|href)="(\/[^"]+\.(?:css|js))"/g)) assert.ok(existsSync(new URL(f.slice(1), site)), f);
});

test('a new event waits for staff, can be changed or taken back, and is its organizer’s once it is a draft', async () => {
  assert.deepEqual(Object.keys((await ana('send', { data: {} })).body.problems).sort(), ['country', 'description', 'locality', 'organizer', 'show', 'startDate', 'title']);
  assert.deepEqual(Object.keys((await ana('send', { data: race({ startDate: '2026-12-01', url: 'javascript:x', startTime: '25:00' }), photo: JPEG })).body.problems).sort(), ['rights', 'startDate', 'startTime', 'url']);
  assert.deepEqual((await ana('send', { data: race({ audience: { any: [{ within: 9 }] }, owner: 'x', availability: 'soldOut', pin: { lat: 1, lon: 1 } }), notes: 'Hi', photo: JPEG, rights: true })).body, { ok: true, live: false });
  assert.match(told[0], /^New event from a partner: Cursa de noapte\n/);
  let [s] = (await mine()).sent; assert.equal(s.photo, true); assert.equal(s.notes, 'Hi'); assert.deepEqual(Object.keys(s.data).sort(), Object.keys(race()).map((k) => (k === 'show' ? 'audience' : k)).sort(), 'only what is theirs to say');
  assert.deepEqual((await mine('dan')).sent, []); assert.equal((await ana(`photo/${s.id}`)).status, 200); assert.equal((await ana(`photo/${s.id}`, undefined, 'dan')).status, 404);
  assert.equal((await ana('withdraw', { id: s.id }, 'dan')).status, 409); assert.equal((await ana('send', { id: s.id, data: race() }, 'dan')).status, 409);
  await ana('send', { id: s.id, data: race({ price: '50 lei' }) }); assert.equal((await mine()).sent.length, 1); [s] = (await mine()).sent; assert.equal(s.data.price, '50 lei'); assert.equal(s.photo, true, 'the photo stays');
  const seen = (await staff('list')).body.submissions[0]; assert.equal(seen.owner, 'ana@example.com'); assert.deepEqual(seen.data.title, { en: 'Cursa de noapte', ro: 'Cursa de noapte' }); assert.equal(seen.notes, undefined); assert.deepEqual(seen.problems, {});
  const { event } = (await staff('submission', { id: s.id })).body;
  assert.equal(event.owner, 'ana@example.com'); assert.equal(event.data.tz, 'Europe/Bucharest'); assert.ok(event.data.pin); assert.deepEqual(event.data.audience, { everyone: true }); assert.match(event.slug, /^cursa-de-noapte/); assert.ok(event.cover);
  assert.equal((await ana('send', { id: s.id, data: race() })).status, 409, 'staff have it now');
  assert.equal((await mine()).events[0].status, 'draft'); assert.equal((await mine('dan')).events.length, 0);
  await ana('send', { data: race({ title: { en: 'B' } }) }); await ana('withdraw', { id: (await mine()).sent[0].id }); assert.equal((await mine()).sent.length, 0);
});

test('a festival for a country and a concert for whoever is at the resort; a rule staff made stays until they choose another', async () => {
  const problems = async (x) => (await ana('send', { data: race(x) })).body.problems;
  assert.deepEqual(Object.keys(await problems({ show: undefined })), ['show']); assert.deepEqual(Object.keys(await problems({ show: 'same' })), ['show'], 'nothing to keep yet');
  assert.deepEqual(Object.keys(await problems({ show: 'country', showFrom: 'xx' })), ['showFrom']); assert.match((await problems({ show: 'resort', locality: 'Nowhere at all' })).show, /Pick a resort/);
  await ana('send', { data: race({ title: { en: 'Festival' }, category: 'festival', startTime: '', endDate: '2027-01-03', show: 'country', showFrom: 'RO' }) });
  await ana('send', { data: race({ title: { en: 'Concert' }, category: 'concert', show: 'resort' }) });
  const { sent } = await mine(); const of = (t) => sent.find((s) => s.data.title.en === t);
  assert.deepEqual(of('Festival').who, { show: 'country', showFrom: 'RO' }); assert.deepEqual(of('Concert').who, { show: 'resort' });
  assert.deepEqual((await staff('list')).body.submissions.map((s) => s.who).sort(), ['Home country is Romania, or in Romania when opening Pistio', 'Less than 25 km from the venue']);
  const { event } = (await staff('submission', { id: of('Concert').id })).body; assert.deepEqual(event.data.audience, { any: [{ within: 25 }] }); assert.ok(event.data.pin);

  const e = await live({ show: 'resort' }); const rule = { any: [{ home: ['RO', 'MD'] }] }; const own = async () => (await mine()).events.find((x) => x.id === e.id);
  const now = (await staff('list')).body.events.find((x) => x.id === e.id); await staff('save', { id: e.id, version: now.version, data: { ...now.data, audience: rule }, action: 'save' });
  assert.deepEqual((await own()).who, { show: 'same', showNow: 'Home country is Romania or Moldova' });
  const same = race({ title: e.data.title, description: e.data.description, show: 'same' });
  assert.deepEqual(Object.keys((await ana('send', { event: e.id, data: same })).body.problems), ['nothing']);
  await ana('send', { event: e.id, data: { ...same, show: 'resort' } }); assert.deepEqual((await own()).change.who, { show: 'resort' });
  assert.deepEqual((await staff('list')).body.submissions.find((s) => s.change).change.fields, [['audience', 'Home country is Romania or Moldova', 'Less than 25 km from the venue']]);
});

test('nobody touches somebody else’s event', async () => {
  const e = await live();
  for (const [path, body] of [['message', { event: e.id, text: 'x' }], ['soldout', { event: e.id, soldOut: true }], ['cancel', { event: e.id }], ['send', { event: e.id, data: race() }], ['unmessage', { event: e.id, message: 1 }]]) {
    assert.equal((await ana(path, body, 'dan')).status, 404, path); assert.equal((await ana(path, { ...body, event: 'x' })).status, 404, path);
  }
  const list = await staff('list'); const now = list.body.events[0];
  assert.equal((await staff('save', { id: e.id, version: now.version, data: now.data, action: 'save', owner: 'nonsense' })).body.error, 'bad_owner');
  assert.equal((await staff('save', { id: e.id, version: now.version, data: now.data, action: 'save', owner: ' Dan@example.com ' })).body.event.owner, 'dan@example.com');
  assert.equal((await ana('message', { event: e.id, text: 'x' })).status, 404); assert.equal((await ana('message', { event: e.id, text: 'x' }, 'dan')).status, 200);
  assert.doesNotMatch(JSON.stringify((await app1('GET', '/api/events')).body), /example\.com|owner/i);
});

test('a change waits for staff, and only what the organizer changed is changed', async () => {
  const e = await live(); const same = { title: e.data.title, description: e.data.description };
  assert.deepEqual(Object.keys((await ana('send', { event: e.id, data: race(same) })).body.problems), ['nothing']);
  assert.equal((await ana('send', { event: e.id, data: race({ ...same, startTime: '18:00', locality: 'Predeal' }), photo: JPEG, rights: true })).body.ok, true);
  assert.equal((await app1('GET', '/api/events')).body.events[0].startTime, '19:00');
  // Staff correct something else meanwhile.
  let now = (await staff('list')).body.events[0]; await staff('save', { id: e.id, version: now.version, data: { ...now.data, price: '10 lei' }, action: 'save' });
  const { submissions: [s], events: [x] } = (await staff('list')).body;
  assert.deepEqual(s.change.fields, [['startTime', '19:00', '18:00'], ['locality', 'Sinaia', 'Predeal']].sort((a, b) => s.change.fields.findIndex((f) => f[0] === a[0]) - s.change.fields.findIndex((f) => f[0] === b[0])));
  assert.equal(s.data.price, '10 lei'); assert.ok(Math.abs(s.data.pin.lat - 45.5) < 0.1, 'the pin moves with the town');
  assert.equal((await staff('submission', { id: s.id })).status, 409, 'a change never becomes an event of its own');
  const own = (await mine()).events[0]; assert.equal(own.change.data.startTime, '18:00'); assert.equal(own.data.startTime, '19:00');
  const saved = (await staff('save', { id: e.id, version: x.version, data: s.data, action: 'save', submission: s.id })).body.event;
  assert.equal(saved.data.startTime, '18:00'); assert.ok(saved.cover, 'with its photo'); assert.equal((await staff('list')).body.submissions.length, 0); assert.equal((await mine()).events[0].change, null);
  await ana('send', { event: e.id, data: race({ ...same, startTime: '17:00', locality: 'Predeal', price: '10 lei' }) }); const [again] = (await staff('list')).body.submissions;
  await staff('sendback', { id: again.id, at: again.at, reason: 'Too late' }); assert.equal((await mine()).events[0].change.reason, 'Too late');
});

test('sold out and cancelled need nobody else; everyone going is told it is off', async () => {
  const e = await live(); const s = await skier('eva'); await app1('PUT', `/api/event-saves/${e.id}`, s);
  await ana('soldout', { event: e.id, soldOut: true }); assert.equal((await app1('GET', '/api/events')).body.events[0].availability, 'soldOut'); assert.equal((await mine()).events[0].soldOut, true);
  await app.events.flush(t); assert.equal(pushes.length, 0);
  assert.equal((await ana('cancel', { event: e.id })).status, 200); await app.events.flush(t); assert.deepEqual(pushes.map((p) => p.title), ['Night race is cancelled']);
  assert.equal((await ana('soldout', { event: e.id, soldOut: false })).status, 400); assert.equal((await ana('message', { event: e.id, text: 'Money back on Monday.' })).status, 200);
});

test('a message reaches everyone going, once, and is on their event; at most one an hour', async () => {
  const e = await live(); const eva = await skier('eva', 'ro'); const off = await skier('off'); const no = await skier('no');
  for (const s of [eva, off]) await app1('PUT', `/api/event-saves/${e.id}`, s);
  await app1('PUT', '/api/notifications', off, { eventMessages: false });
  for (const [text, error] of [['  ', 'empty'], ['x'.repeat(301), 'too_long'], [{}, 'empty']]) assert.equal((await ana('message', { event: e.id, text })).body.error, error);
  assert.equal((await ana('message', { event: e.id, text: ' Start moved to gate 2. ' })).status, 200);
  assert.match(told[0], /wrote to everyone going: Night race\n“Start moved to gate 2.”/);
  const both = await Promise.all([1, 2].map(() => ana('message', { event: e.id, text: 'Again' }))); assert.deepEqual(both.map((r) => r.body.error), ['one_an_hour', 'one_an_hour']);
  t += 60; await app1('PUT', `/api/event-saves/${e.id}`, no); await app.events.flush(t); await app.events.flush(t + 60);
  assert.deepEqual(pushes.map((p) => [p.to, p.title, p.body, p.data, p.quiet]), [[['eva-0'], 'Cursa de noapte', 'Start moved to gate 2.', { kind: 'event', what: 'message', slug: e.slug }, undefined]]);
  for (const s of [eva, off, no]) assert.deepEqual((await app1('GET', '/api/event-saves', s)).body.events[0].messages.map((m) => [typeof m.id, m.at, m.text]), [['string', t - 60, 'Start moved to gate 2.']]);
  assert.doesNotMatch(JSON.stringify([(await app1('GET', '/api/events')).body, (await app1('GET', `/api/events/${e.slug}`)).body]), /gate 2/, 'only for people going');
  const x = (await mine()).events[0]; assert.equal(x.going, 3); assert.equal(x.messages[0].notified, 1); assert.equal(x.nextMessageAt, t - 60 + 3600); assert.doesNotMatch(JSON.stringify(x), /eva|google:/);
  // Taking one back doesn't make room for another.
  assert.equal((await ana('unmessage', { event: e.id, message: x.messages[0].id })).status, 200); assert.equal((await ana('message', { event: e.id, text: 'Again' })).status, 429);
  assert.equal((await app1('GET', '/api/event-saves', eva)).body.events[0].messages, undefined);
  t += 3600; assert.equal((await ana('message', { event: e.id, text: 'Second' })).status, 200); await app.events.flush(t); assert.deepEqual(pushes.slice(1).map((p) => p.to[0]), ['eva-0', 'no-0'].sort((a, b) => pushes.slice(1).findIndex((p) => p.to[0] === a) - pushes.slice(1).findIndex((p) => p.to[0] === b)));
  // Reported by someone who is going; nobody else can.
  told.length = 0; const id = (await app1('GET', '/api/event-saves', eva)).body.events[0].messages[0].id;
  assert.equal((await app1('POST', `/api/event-messages/${id}/report`, eva)).status, 200); assert.match(told[0], /“Second”/);
  assert.equal((await app1('POST', `/api/event-messages/${id}/report`, await skier('out'))).status, 404);
  const h = (await staff(`history/${e.id}`)).body; assert.deepEqual(h.messages.map((m) => [m.text, m.removed]), [['Second', false], ['Start moved to gate 2.', true]]);
  assert.equal((await staff('unmessage', { event: e.id, message: Number(id) })).status, 200); assert.equal((await mine()).events[0].messages.length, 0);
});

test('two messages at the same moment: one goes', async () => {
  const e = await live(); const r = await Promise.all([1, 2, 3].map((n) => ana('message', { event: e.id, text: `m${n}` })));
  assert.deepEqual(r.map((x) => x.status).sort(), [200, 429, 429]);
});

test('messages wait for the morning and for the end of a ski day; the newest is pushed; close to the event they come without sound', async () => {
  const e = await live(); const eva = await skier('eva'); const ski = await skier('ski'); for (const s of [eva, ski]) await app1('PUT', `/api/event-saves/${e.id}`, s);
  t = at('2026-12-24T19:30:00Z'); await ana('message', { event: e.id, text: 'one' }); await app.events.flush(t); // 21:30
  t += 3700; await ana('message', { event: e.id, text: 'two' }); await app.events.flush(t); assert.equal(pushes.length, 0);
  t = at('2026-12-25T07:00:00Z'); await pool.query("INSERT INTO locations (user_id, lat, lon, updated_at) VALUES ('google:ski', 45, 25, $1)", [t]);
  await app.events.flush(t); await app.events.flush(t + 60); assert.deepEqual(pushes.map((p) => [p.to[0], p.body]), [['eva-0', 'two']]);
  t = at('2026-12-27T15:00:00Z'); await pool.query('UPDATE locations SET updated_at = $1', [t]); await ana('message', { event: e.id, text: 'three' }); await app.events.flush(t);
  assert.deepEqual(pushes.slice(1).map((p) => [p.to[0], p.body, p.quiet]).sort(), [['eva-0', 'three', undefined], ['ski-0', 'three', true]]);
  t = at('2026-12-27T19:30:00Z'); await ana('message', { event: e.id, text: 'four' }); await app.events.flush(t); assert.deepEqual(pushes.slice(3).map((p) => p.quiet), [true, true], 'it is on tonight');
  t = at('2026-12-31T10:00:00Z'); assert.equal((await ana('message', { event: e.id, text: 'late' })).body.error, 'over'); assert.equal((await mine()).events[0].canMessage, false);
  await app.events.purge(t + 40 * 86400); assert.equal((await pool.query('SELECT 1 FROM event_messages')).rowCount, 0);
});

test('staff approve in one step, and only what they looked at', async () => {
  await ana('send', { data: race({ show: 'country', showFrom: 'RO' }), photo: JPEG, rights: true }); let [s] = (await staff('list')).body.submissions;
  t += 60; await ana('send', { id: s.id, data: race({ show: 'country', showFrom: 'RO', price: '5 lei' }) }); assert.equal((await staff('approve', { id: s.id, at: s.at })).status, 409, 'it changed since');
  [s] = (await staff('list')).body.submissions; const { event } = (await staff('approve', { id: s.id, at: s.at })).body;
  assert.equal(event.status, 'published'); assert.equal(event.owner, 'ana@example.com'); assert.equal(event.data.title.en, 'Cursa de noapte'); assert.ok(event.cover); assert.equal(event.data.price, '5 lei');
  assert.equal((await staff('approve', { id: s.id, at: s.at })).status, 409, 'once'); assert.equal((await ana('approve', { id: s.id, at: s.at })).status, 404);
  await ana('send', { event: event.id, data: race({ ...event.data, show: 'country', showFrom: 'RO', startTime: '18:00' }) });
  [s] = (await staff('list')).body.submissions; assert.deepEqual(s.change.fields, [['startTime', '19:00', '18:00']]); assert.equal((await staff('approve', { id: s.id, at: s.at })).status, 200);
  assert.equal((await mine()).events[0].data.startTime, '18:00'); assert.equal((await mine()).events[0].change, null); assert.equal((await staff('list')).body.submissions.length, 0);
  await ana('send', { data: race({ locality: 'Aspen', country: 'US' }) }); [s] = (await staff('list')).body.submissions; assert.deepEqual(Object.keys(s.problems), ['tz']);
  assert.equal((await staff('approve', { id: s.id, at: s.at })).body.error, 'incomplete'); assert.equal((await staff('list')).body.submissions.length, 1, 'nothing happened');
  t = at('2026-12-28T10:00:00Z'); await pool.query("UPDATE event_submissions SET data = jsonb_set(data, '{event,country}', '\"RO\"')"); assert.equal((await staff('approve', { id: s.id, at: s.at })).body.error, 'already_started');
});

test('what staff send back says why, and can be fixed and sent again', async () => {
  await ana('send', { data: race(), photo: JPEG, rights: true }); let [s] = (await staff('list')).body.submissions;
  assert.equal((await staff('sendback', { id: s.id, at: s.at, reason: ' ' })).body.error, 'no_reason'); assert.equal((await staff('sendback', { id: s.id, at: 1, reason: 'x' })).status, 409);
  assert.equal((await staff('sendback', { id: s.id, at: s.at, reason: 'Which bar?' })).status, 200); assert.equal((await staff('list')).body.submissions.length, 0);
  let [b] = (await mine()).sent; assert.equal(b.status, 'dismissed'); assert.equal(b.reason, 'Which bar?');
  t += 60; assert.equal((await ana('send', { id: b.id, data: race({ venue: 'Bar 2000' }) })).body.ok, true); [b] = (await mine()).sent; assert.equal(b.status, 'new'); assert.equal(b.reason, null); assert.equal(b.photo, true, 'the photo stays');
  [s] = (await staff('list')).body.submissions; const { event } = (await staff('approve', { id: s.id, at: s.at })).body; const own = async () => (await mine()).events[0];
  // A change that came back, and the one that replaces it.
  const again = (x) => ana('send', { event: event.id, data: race({ ...event.data, ...x }) });
  await again({ startTime: '18:00' }); [s] = (await staff('list')).body.submissions; await staff('sendback', { id: s.id, at: s.at, reason: 'Sure?' });
  assert.equal((await own()).change.reason, 'Sure?'); assert.equal((await own()).change.data.startTime, '18:00'); assert.equal((await own()).data.startTime, '19:00');
  t += 60; await again({ startTime: '17:00' }); [s] = (await staff('list')).body.submissions; await staff('approve', { id: s.id, at: s.at }); assert.equal((await own()).change, null); assert.equal((await own()).data.startTime, '17:00');
  await again({ startTime: '16:00' }); [s] = (await staff('list')).body.submissions; await staff('sendback', { id: s.id, at: s.at, reason: 'No' }); assert.equal((await ana('withdraw', { id: s.id }, 'dan')).status, 409); await ana('withdraw', { id: s.id }); assert.equal((await own()).change, null);
});

test('without approval, what an organizer sends is live at once', async () => {
  env.EVENTS_APPROVAL = 'off'; assert.equal((await mine()).approval, false);
  assert.deepEqual((await ana('send', { data: race(), photo: JPEG, rights: true })).body, { ok: true, live: true });
  const [e] = (await app1('GET', '/api/events')).body.events; assert.equal(e.title.en, 'Cursa de noapte'); assert.equal(e.description.ro, 'Two runs under the lights.'); assert.ok(e.cover); assert.deepEqual(e.audience, { everyone: true });
  assert.deepEqual((await ana('send', { event: e.id, data: race({ title: e.title, description: e.description, startTime: '18:00' }) })).body, { ok: true, live: true });
  assert.equal((await app1('GET', '/api/events')).body.events[0].startTime, '18:00'); assert.equal((await staff('list')).body.submissions.length, 0);
  assert.deepEqual((await ana('send', { data: race({ locality: 'Aspen', country: 'US' }) })).body, { ok: true, live: false }, 'which time zone is for staff to say');
});

test('events from before belong to whoever made them', async () => {
  const { event } = (await staff('save', { data: { title: { en: 'Old' } }, action: 'save' })).body;
  await pool.query('UPDATE events SET owner = NULL'); await migrate(pool);
  assert.equal((await mine('staff')).events[0].id, event.id);
});
