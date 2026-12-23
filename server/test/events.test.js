// Events against a real Postgres (TEST_DATABASE_URL), with a made-up clock and pushes that go nowhere.
import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';

const url = process.env.TEST_DATABASE_URL;
const ADMIN = '/api/admin/events';
let pool, server, base, app, t, fail = false;
const prepared = []; const pushes = []; const logged = [];
const push = { send: async (tokens, msg) => { if (fail) return { sent: 0, gone: [], skipped: 0 }; pushes.push({ to: tokens.map((x) => x.token), ...msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
const verify = async (x) => { if (x === 'bad') throw Error('bad'); return { id: `google:${x}`, name: x, email: `${x}@example.com`, emailVerified: true, audience: CLIENT }; };
const at = (s) => Date.parse(s) / 1000;
const log = { log: (m) => logged.push(m), error: (...m) => logged.push(m.join(' ')) };
const env = { EVENTS_STAFF: 'staff@example.com, other@example.com' };
const turnstile = async (_url, o) => { const { response } = JSON.parse(o.body); if (response === 'down') throw Error('down'); return { json: async () => ({ success: response !== 'robot', action: response === 'other-form' ? 'login' : 'add-event' }) }; };

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  app = createApp({ pool, verify, push, overpass: {}, env, maps: { prepare: async (spot) => { prepared.push(spot); } }, eventOptions: { sweepMs: 0, now: () => t, log, fetcher: turnstile },
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 }, briefingTiming: { sweepMs: 0 } });
  server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });
beforeEach(async () => {
  t = at('2026-12-24T10:00:00Z'); fail = false; pushes.length = 0; logged.length = 0;
  await pool.query('DELETE FROM events'); await pool.query('DELETE FROM event_submissions'); await pool.query('DELETE FROM users');
});

async function call(method, path, token, body) {
  const r = await fetch(base + path, { method, headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
async function skier(sub, { home, tz = 'Europe/Bucharest', lang = 'en', phones = 1 } = {}) {
  const s = (await call('POST', '/api/session', null, { idToken: sub })).body.token;
  for (let i = 0; i < phones; i++) await call('PUT', '/api/push-token', s, { token: `${sub}-${i}`, platform: 'ios', lang, ...(tz ? { tz } : {}) });
  if (home) assert.equal((await call('PUT', '/api/home-country', s, { country: home })).status, 200);
  return s;
}
async function staff(path, body, { who = 'staff', origin = 'https://pistioapp.com' } = {}) {
  const r = await fetch(`${base}${ADMIN}/${path}`, { method: body === undefined ? 'GET' : 'POST', headers: { 'content-type': 'application/json', origin, cookie: `__Secure-pistioStaff=${who}` }, body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
const RO = { any: [{ home: ['RO'] }, { current: ['RO'] }] };
const listing = (x = {}) => ({ title: { en: 'Snow Week', ro: 'Săptămâna Albă' }, description: { en: 'Skiing.', ro: 'Schi.' }, organizer: 'Club', locality: 'Val Thorens', country: 'FR', tz: 'Europe/Paris',
  startDate: '2027-03-13', endDate: '2027-03-20', audience: RO, ...x });
const concert = (x = {}) => listing({ title: { en: 'The concert', ro: 'Concertul' }, venue: 'Bradul', locality: undefined, country: 'RO', tz: 'Europe/Bucharest', startDate: '2026-12-26', endDate: undefined, startTime: '19:00', ...x });
async function publish(data) {
  const r = await staff('save', { data, action: 'publish' });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  return r.body.event;
}
const edit = (e, action, data = e.data) => staff('save', { id: e.id, version: e.version, data, action });
const feed = async () => (await call('GET', '/api/events')).body.events;

test('only staff get in, only from our own page', async () => {
  assert.equal((await staff('list', undefined, { who: 'stranger' })).status, 403);
  assert.equal((await staff('list', undefined, { who: 'bad' })).status, 401);
  assert.equal((await staff('save', { data: {}, action: 'save' }, { origin: 'https://evil.example' })).status, 403);
  assert.equal((await staff('list')).status, 200);
  assert.equal((await staff('constructor')).status, 404);
  // Reports are for others; signed out is an answer, not an error.
  const get = async (path, who) => { const r = await fetch(`${base}/api/admin/${path}`, { headers: { cookie: `__Secure-pistioStaff=${who}` } }); return { status: r.status, cache: r.headers.get('cache-control'), body: await r.json() }; };
  assert.equal((await get('analytics', 'staff')).status, 403);
  assert.deepEqual(await get('session', 'staff'), { status: 200, cache: 'no-store', body: { email: 'staff@example.com', roles: { events: true, analytics: false, moderation: false } } });
  assert.deepEqual((await get('session', 'stranger')).body, { email: null, roles: {} });
});

test('the staff pages are files of the website; without the slash you get there too', async () => {
  for (const [from, to] of [['/admin', '/admin/'], ['/admin/events', '/admin/events/'], ['/admin/analytics', '/admin/analytics/']]) {
    const r = await fetch(base + from, { redirect: 'manual' }); assert.equal(r.status, 302, from); assert.equal(r.headers.get('location'), to);
  }
  const site = new URL('../../site/', import.meta.url); const script = readFileSync(new URL('admin/staff.js', site), 'utf8');
  assert.ok(script.includes(CLIENT), 'the sign-in asks for the client the server accepts');
  for (const page of ['admin/index.html', 'admin/events/index.html', 'admin/analytics/index.html']) {
    const html = readFileSync(new URL(page, site), 'utf8'); assert.match(html, /noindex/); assert.doesNotMatch(html, /@gmail|<script>/);
    for (const [, file] of html.matchAll(/(?:src|href)="(\/[^"]+\.(?:css|js|png))"/g)) assert.ok(existsSync(new URL(file.slice(1), site)) || file.startsWith('/assets/'), file);
  }
});

test('a draft is nowhere to be seen; an incomplete one cannot be published', async () => {
  const d = (await staff('save', { data: { title: { en: 'Later' } }, action: 'save' })).body;
  assert.ok(d.problems.startDate); assert.equal((await feed()).length, 0);
  assert.equal((await call('GET', `/api/events/${d.event.slug}`)).status, 404);
  assert.equal((await fetch(`${base}/events/${d.event.slug}`)).status, 404);
  assert.equal((await edit(d.event, 'publish')).body.error, 'incomplete');
  assert.equal((await staff('save', { data: listing({ audience: undefined }), action: 'publish' })).body.error, 'incomplete');
  assert.equal((await staff('save', { data: listing({ startDate: '2026-12-01', endDate: undefined }), action: 'publish' })).body.error, 'already_started');
  assert.equal((await feed()).length, 0);
});

test('the feed drops an event when it starts; its page and saves stay, and say when it is over', async () => {
  const e = await publish(concert({ url: 'https://example.com/x' }));
  assert.equal((await feed())[0].slug, 'the-concert-2026'); assert.deepEqual((await feed())[0].audience, RO);
  const s = await skier('ana'); assert.equal((await call('PUT', `/api/event-saves/${e.id}`, s)).status, 200);
  assert.equal((await call('GET', '/api/event-saves')).status, 401);
  t = at('2026-12-26T17:00:00Z');
  assert.equal((await feed()).length, 0);
  assert.equal((await call('GET', '/api/event-saves', s)).body.events.length, 1);
  assert.doesNotMatch(await (await fetch(`${base}/events/${e.slug}`)).text(), /has ended/);
  t = at('2026-12-26T22:00:00Z');
  assert.match(await (await fetch(`${base}/events/${e.slug}`)).text(), /has ended/);
  await app.events.purge(t + 31 * 86400);
  assert.equal((await call('GET', '/api/event-saves', s)).body.events.length, 0);
});

test('friends see who said "I\'m going", and nobody else does', async () => {
  const [ana, dan, eva] = [await skier('ana'), await skier('dan'), await skier('eva')]; const e = await publish(concert()); const path = `/api/event-saves/${e.id}`;
  const seen = async (s) => (await call('GET', '/api/event-saves', s)).body.friends;
  await pool.query("INSERT INTO friendships (user_id, friend_id, since) VALUES ('google:ana', 'google:dan', 1), ('google:dan', 'google:ana', 1)");
  await call('PUT', path, ana); assert.deepEqual(await seen(dan), {}, 'saved in an app from before: private');
  assert.equal((await call('GET', '/api/event-saves', ana)).body.events[0].shown, undefined);
  await call('PUT', path, ana, { friends: true }); assert.deepEqual(await seen(dan), { [e.id]: ['google:ana'] }); assert.deepEqual(await seen(eva), {}); assert.deepEqual(await seen(ana), {});
  assert.equal((await call('GET', '/api/event-saves', ana)).body.events[0].shown, true);
  await call('POST', '/api/blocks', dan, { userId: 'google:ana' }); assert.deepEqual(await seen(dan), {});
  await pool.query("DELETE FROM blocks"); await pool.query("INSERT INTO friendships (user_id, friend_id, since) VALUES ('google:dan', 'google:ana', 1) ON CONFLICT DO NOTHING");
  assert.deepEqual(await seen(dan), { [e.id]: ['google:ana'] }); await pool.query("INSERT INTO blocks (user_id, blocked_id, at) VALUES ('google:ana', 'google:dan', 1)"); assert.deepEqual(await seen(dan), {});
  await pool.query('DELETE FROM blocks'); await call('DELETE', path, ana); assert.deepEqual(await seen(dan), {});
  await call('PUT', path, ana, { friends: true }); t = at('2026-12-28T10:00:00Z'); assert.deepEqual(await seen(dan), {}, 'over');
});

test('the page of an event is safe with anything typed into it', async () => {
  const e = await publish(listing({ title: { en: '<script>x</script>', ro: 'x' } }));
  const p = await (await fetch(`${base}/events/${e.slug}`)).text();
  assert.doesNotMatch(p, /<script>x/); assert.match(p, new RegExp(`pistio://events/${e.slug}`));
});

test('new listings: one notice for all of them, only to those they match, once', async () => {
  await skier('home', { home: 'RO', phones: 2 }); await skier('german', { home: 'DE' }); await skier('unknown'); await skier('oldapp', { home: 'RO', tz: null });
  await publish(listing()); await publish(listing({ title: { en: 'B', ro: 'B' } }));
  await app.events.flush(t); assert.equal(pushes.length, 0, 'waits until nothing more is being published');
  t += 1900; await app.events.flush(t); await app.events.flush(t + 60);
  assert.equal(pushes.length, 1); assert.deepEqual(pushes[0].to.sort(), ['home-0', 'home-1']);
  assert.equal(pushes[0].title, '2 new events'); assert.equal(pushes[0].data.slug, undefined);
  await publish(listing({ title: { en: 'C', ro: 'C' } }));
  t += 1900; await app.events.flush(t); assert.equal(pushes.length, 1, 'one a day');
  t += 86400; await app.events.flush(t); assert.equal(pushes.length, 2); assert.equal(pushes[1].title, 'C · 13–20 March 2027'); assert.equal(pushes[1].body, 'Val Thorens, France');
});

test('new listings: not at night, not when seen, not when switched off, not while skiing, not after a week', async () => {
  const seen = await skier('seen', { home: 'RO' }); const off = await skier('off', { home: 'RO' }); await skier('skis', { home: 'RO' }); await skier('far', { home: 'RO', tz: 'America/Denver', lang: 'ro' });
  const e = await publish(listing());
  await call('POST', '/api/events/seen', seen, { ids: [e.id, 'nonsense'] });
  await call('PUT', '/api/notifications', off, { events: false });
  t += 1900;
  await pool.query("INSERT INTO locations (user_id, lat, lon, updated_at) VALUES ('google:skis', 45, 25, $1)", [t]);
  await app.events.flush(t); assert.equal(pushes.length, 0, 'it is 3:30 in Denver');
  t = at('2026-12-24T17:00:00Z'); await app.events.flush(t);
  assert.deepEqual(pushes.map((p) => p.to[0]).sort(), ['far-0', 'skis-0']); assert.match(pushes.find((p) => p.to[0] === 'far-0').title, /Săptămâna Albă · 13–20 martie/);
  await skier('late', { home: 'RO' }); t += 8 * 86400 - (t % 86400) + 10 * 3600; await app.events.flush(t); assert.equal(pushes.length, 2);
});

test('a notice that could not be sent is tried again, a few times', async () => {
  await skier('ana', { home: 'RO' }); await publish(listing()); t += 1900; fail = true;
  await app.events.flush(t); fail = false; await app.events.flush(t + 60); assert.equal(pushes.length, 0);
  await app.events.flush(t + 700); assert.equal(pushes.length, 1); await app.events.flush(t + 9000); assert.equal(pushes.length, 1);
});

test('reminders: a week, a day or an hour before, once on all phones; not when saved too late or removed', async () => {
  const s = await skier('ana', { phones: 2 }); const gone = await skier('dan'); const off = await skier('off');
  await call('PUT', '/api/notifications', off, { eventReminders: false });
  const week = await publish(listing()); const band = await publish(concert()); const dated = await publish(concert({ title: { en: 'Fair', ro: 'Târg' }, startTime: undefined }));
  for (const e of [week, band, dated]) for (const x of [s, gone, off]) await call('PUT', `/api/event-saves/${e.id}`, x);
  for (const e of [week, band, dated]) await call('DELETE', `/api/event-saves/${e.id}`, gone);
  const said = async (when) => { pushes.length = 0; await app.events.flush(at(when)); await app.events.flush(at(when) + 300); return pushes.map((p) => `${p.to.length} ${p.title}`); };
  assert.deepEqual(await said('2026-12-25T07:50:00Z'), []);
  assert.deepEqual(await said('2026-12-25T08:01:00Z'), ['2 Fair is tomorrow']);
  assert.deepEqual(await said('2026-12-26T16:02:00Z'), ['2 The concert starts in an hour']);
  assert.deepEqual(await said('2027-03-06T08:01:00Z'), ['2 Snow Week starts in a week']);
  assert.deepEqual(await said('2027-03-07T08:01:00Z'), []);
  t = at('2026-12-26T16:30:00Z'); await call('PUT', `/api/event-saves/${band.id}`, gone); assert.deepEqual(await said('2026-12-26T16:35:00Z'), []);
});

test('changes reach those who saved it, and the old reminder never comes', async () => {
  const s = await skier('ana'); let e = await publish(concert({ startDate: '2027-01-10' })); await call('PUT', `/api/event-saves/${e.id}`, s);
  e = (await edit(e, 'save', { ...e.data, description: { en: 'Typo fixed.', ro: 'Corectat.' } })).body.event;
  await app.events.flush(t); assert.equal(pushes.length, 0, 'a small correction is no news');
  const stale = e; e = (await edit(e, 'save', { ...e.data, startDate: '2027-01-12' })).body.event;
  assert.equal((await edit(stale, 'cancel')).status, 409);
  await app.events.flush(t); await app.events.flush(t); assert.deepEqual(pushes.map((p) => p.title), ['The concert: new date or place']);
  await app.events.flush(at('2027-01-10T16:05:00Z')); assert.equal(pushes.length, 1);
  await app.events.flush(at('2027-01-12T16:05:00Z')); assert.equal(pushes[1].title, 'The concert starts in an hour');
  e = (await edit(e, 'postpone')).body.event; assert.equal((await feed()).length, 0);
  assert.equal((await call('GET', `/api/events/${e.slug}`)).body.event.status, 'postponed');
  await app.events.flush(t + 60); assert.equal(pushes[2].title, 'The concert is postponed');
  assert.equal((await edit(e, 'archive')).body.error, 'cancel_first');
  e = (await edit(e, 'publish', { ...e.data, startDate: '2027-02-01' })).body.event; assert.equal((await feed())[0].id, e.id); assert.equal((await feed())[0].slug, 'the-concert-2027');
  e = (await edit(e, 'cancel')).body.event; await app.events.flush(t + 120); assert.equal(pushes.at(-1).title, 'The concert is cancelled');
  const h = (await staff(`history/${e.id}`)).body.history; assert.deepEqual(h.map((x) => x.action), ['cancel', 'publish', 'postpone', 'save', 'save', 'publish', 'create']);
  assert.deepEqual(h[3].changes, { startDate: ['2027-01-10', '2027-01-12'] });
});

test("publishing an event gets its resort's map ready; a draft or a sent-in one doesn't", async () => {
  prepared.length = 0;
  const draft = (await staff('save', { data: listing(), action: 'save' })).body.event; assert.deepEqual(prepared, []);
  await edit(draft, 'publish'); assert.equal(prepared.length, 1); assert.ok(Math.abs(prepared[0].lat - 45.3) < 0.1, 'Val Thorens, by its name');
  await publish(concert({ pin: { lat: 45.5, lon: 25.5 } })); assert.deepEqual(prepared[1], { lat: 45.5, lon: 25.5 });
  await publish(concert({ venue: 'Somewhere', title: { en: 'C', ro: 'C' } })); assert.equal(prepared.length, 2);
});

test('pictures: only real ones we may use', async () => {
  const e = await publish(listing()); const png = Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47]), Buffer.alloc(200)]).toString('base64');
  assert.equal((await staff('cover', { id: e.id, version: e.version, image: png })).body.error, 'no_rights');
  assert.equal((await staff('cover', { id: e.id, version: e.version, image: Buffer.from('<svg>').toString('base64'), rights: true })).body.error, 'bad_image');
  assert.equal((await staff('cover', { id: e.id, version: e.version, image: png, rights: true })).status, 200);
  const c = await fetch(base + (await feed())[0].cover); assert.equal(c.headers.get('content-type'), 'image/png');
});

test('home country is what I say, and goes with my account; logs name nobody', async () => {
  const s = await skier('ana', { home: 'RO' }); assert.equal((await call('GET', '/api/home-country', s)).body.country, 'RO');
  assert.equal((await call('PUT', '/api/home-country', s, { country: 'Romania' })).status, 400); assert.equal((await call('PUT', '/api/home-country', s, {})).status, 400);
  assert.equal((await call('PUT', '/api/home-country', s, { country: null })).body.country, null);
  const e = await publish(listing()); await call('PUT', `/api/event-saves/${e.id}`, s); t += 1900; await app.events.flush(t);
  assert.equal((await call('DELETE', '/api/me', s)).status, 200);
  assert.equal((await pool.query('SELECT 1 FROM event_saves UNION ALL SELECT 1 FROM event_notices')).rowCount, 0);
  assert.doesNotMatch(logged.join('\n'), /ana|example|snow|Thorens|[0-9a-f]{8}-/i);
});

test('the preview works out who sees it and what the notices say', async () => {
  const p = (await staff('preview', { data: listing() })).body;
  assert.deepEqual(p.problems, {}); assert.deepEqual(p.examples.map((x) => x[1]), [true, true, false, false]);
  assert.deepEqual(p.notices.map((n) => n.title), ['Snow Week · 13–20 March 2027', 'Snow Week starts in a week', 'Săptămâna Albă · 13–20 martie 2027', 'Săptămâna Albă începe într-o săptămână']);
  assert.ok((await staff('preview', { data: {} })).body.problems.title);
});

const CF = { TURNSTILE_SITE_KEY: 'site', TURNSTILE_SECRET: 'secret' };
const sentIn = (x = {}) => ({ title: 'Night race', startDate: '2027-02-06', locality: 'Sinaia', country: 'RO', allowed: true, token: 'ok', ...x });
let ip = 0; // each from somewhere else: only so many an hour from one place
const send = async (b) => {
  const r = await fetch(`${base}/api/event-submissions`, { method: 'POST', headers: { 'content-type': 'application/json', 'cf-connecting-ip': `192.0.2.${++ip}` }, body: JSON.stringify(b) });
  return { status: r.status, body: await r.json() };
};

test('the public form: closed without its keys, asks for little, lets only people in', async () => {
  assert.equal((await send(sentIn())).body.error, 'closed'); assert.match(await (await fetch(`${base}/add-event`)).text(), /Not open right now/);
  Object.assign(env, CF);
  try {
    const p = await fetch(`${base}/add-event`); assert.match(p.headers.get('content-security-policy'), /frame-src https:\/\/challenges.cloudflare.com/);
    assert.match(await p.text(), /data-sitekey="site"/);
    assert.deepEqual(Object.keys((await send({ token: 'ok' })).body.problems).sort(), ['allowed', 'country', 'locality', 'startDate', 'title']);
    assert.deepEqual(Object.keys((await send(sentIn({ endDate: '2027-02-01', email: 'x', url: 'javascript:alert(1)', startDate: '2027-02-06', startTime: '25:00' }))).body.problems).sort(), ['email', 'endDate', 'startTime', 'url']);
    assert.ok((await send(sentIn({ startDate: '2026-01-06' }))).body.problems.startDate);
    for (const token of [undefined, 'robot', 'other-form']) assert.equal((await send(sentIn({ token }))).body.error, 'not_human');
    assert.equal((await send(sentIn({ token: 'down' }))).body.error, 'check_unavailable');
    assert.equal((await pool.query('SELECT 1 FROM event_submissions')).rowCount, 0);
  } finally { for (const k of Object.keys(CF)) delete env[k]; }
});

test('a sent-in event becomes a draft once, with its photo, and goes after 180 days', async () => {
  const photo = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3]).toString('base64');
  Object.assign(env, CF);
  try {
    assert.deepEqual((await send(sentIn({ url: 'http://race.example.com', email: 'org@example.com', free: true, title: '<b>Night race</b>', photo }))).body, { ok: true });
    for (const bad of ['PHN2Zz4=', Buffer.concat([Buffer.from(photo, 'base64'), Buffer.alloc(1024 * 1024)]).toString('base64')]) assert.deepEqual(Object.keys((await send(sentIn({ photo: bad }))).body.problems), ['photo']);
    await send(sentIn({ title: 'Spam' }));
  } finally { for (const k of Object.keys(CF)) delete env[k]; }
  assert.equal((await feed()).length, 0); assert.doesNotMatch(logged.join(), /org@example|race.example/);
  const [a, b] = (await staff('list')).body.submissions; assert.equal(a.data.email, 'org@example.com');
  const e = (await staff('submission', { id: a.id, use: true })).body.event;
  assert.equal(e.status, 'draft'); assert.equal(e.data.tz, 'Europe/Bucharest'); assert.equal(e.data.url, 'https://race.example.com/'); assert.equal(e.data.email, undefined); assert.equal(e.data.audience, undefined);
  assert.equal(a.photo, true); assert.equal(b.photo, false); assert.match(e.cover, /cover/); assert.equal((await fetch(`${base}/api/events/${e.slug}/cover`)).status, 404); // staff only until it's published
  assert.equal((await staff('submission', { id: a.id, use: true })).status, 409);
  await staff('submission', { id: b.id, use: false }); assert.equal((await staff('list')).body.submissions.length, 0);
  await app.eventForm.purge(t + 181 * 86400); assert.equal((await pool.query('SELECT 1 FROM event_submissions')).rowCount, 0);
});

test('the sender can say who should see it; the draft is pinned to the resort and starts with that', async () => {
  const names = (await (await fetch(`${base}/api/resort-names`)).json()).resorts;
  assert.ok(names.some(([n, c]) => n === 'Sinaia' && c === 'RO')); assert.deepEqual(names.filter(([n]) => n === 'Avoriaz' || n === 'Madonna di Campiglio').map(([, c]) => c), ['IT', 'FR']); assert.equal(new Set(names.map(String)).size, names.length);
  Object.assign(env, CF);
  const drafted = async (x) => {
    assert.deepEqual((await send(sentIn(x))).body, { ok: true }); const [s] = (await staff('list')).body.submissions;
    return [s.show, (await staff('submission', { id: s.id, use: true })).body];
  };
  try {
    const cases = [[{ show: 'everyone', locality: 'SINAIA' }, 'Everyone', { everyone: true }], [{ show: 'near', showKm: '100' }, 'Skiers within 100 km', { any: [{ within: 100 }] }],
      [{ show: 'either', showFrom: 'RO' }, 'Skiers from Romania, and everyone in Sinaia', { any: [{ home: ['RO'] }, { within: 25 }] }],
      [{ show: 'both', showFrom: 'RO' }, 'Skiers from Romania while they’re in Sinaia', { all: [{ home: ['RO'] }, { within: 25 }] }], [{ show: 'all your friends' }, '', undefined]];
    for (const [x, words, audience] of cases) {
      const [show, { event }] = await drafted(x); assert.equal(show, words); assert.deepEqual(event.data.audience, audience); assert.ok(Math.abs(event.data.pin.lat - 45.36) < 0.1, 'Sinaia');
      assert.equal((await staff('preview', { data: event.data })).body.problems.pin, undefined);
    }
    const [, { event }] = await drafted({ show: 'near', locality: 'Some village' }); assert.equal(event.data.pin, undefined);
    assert.match((await staff('preview', { data: event.data })).body.problems.audience, /map pin/); // for staff to add
    assert.deepEqual(Object.keys((await send(sentIn({ show: 'both' }))).body.problems), ['showFrom']);
  } finally { for (const k of Object.keys(CF)) delete env[k]; }
});

test('the country a request comes from is offered, never kept', async () => {
  const s = await skier('ana');
  const guess = async (code) => (await (await fetch(`${base}/api/country-guess`, { headers: { authorization: `Bearer ${s}`, 'cf-ipcountry': code } })).json()).country;
  assert.equal(await guess('RO'), 'RO'); assert.equal(await guess('T1'), null); assert.equal((await call('GET', '/api/country-guess', s)).body.country, null);
  assert.equal((await call('GET', '/api/home-country', s)).body.country, null);
});
