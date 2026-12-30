// The tabs of /admin that decide something: who may open them, what they list, what a decision does, and the numbers on
// the tabs. Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import vm from 'node:vm';
import { existsSync, readFileSync } from 'node:fs';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { resortNames } from '../staff.js';

const GOOGLE_WEB_CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
let pool, server, base; const calls = [];
const T = Date.now() / 1000;
// Two pieces of one slope, a lift, and one without a name.
const tags = new Map([[1, { 'piste:type': 'downhill', name: 'Carp', ref: '2' }], [2, { 'piste:type': 'downhill', name: 'Carp', ref: '2' }], [3, { aerialway: 'chair_lift', name: 'Telescaun' }], [4, { 'piste:type': 'downhill' }]]);
const maps = { ways: async (a) => { calls.push(['ways', a]); return tags; }, dropFrom: async (a) => { calls.push(['drop', a]); return true; }, fetchAgain: async (a) => { calls.push(['again', a]); return true; } };

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool);
  const verify = async (t) => ({ id: `google:${t}`, email: `${t}@example.com`, emailVerified: true, audience: GOOGLE_WEB_CLIENT });
  server = http.createServer(createApp({ pool, maps, verify, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    env: { ANALYTICS_EMAIL: 'owner@example.com', EVENTS_STAFF: 'owner@example.com,helper@example.com' }, dayStartTiming: { sweepMs: 0 } }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r)); base = `http://127.0.0.1:${server.address().port}/api/admin/`;
  for (const u of ['google:ana', 'google:bob', 'review:x']) await pool.query('INSERT INTO users (id, name) VALUES ($1, $2)', [u, u.split(':')[1]]);
});
after(async () => { server.close(); await pool.end(); });

async function api(path, body, who = 'owner', origin = 'https://pistioapp.com') {
  const r = await fetch(base + path, { method: body === undefined ? 'GET' : 'POST', headers: { 'content-type': 'application/json', origin, cookie: `__Secure-pistioStaff=${who}` }, body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
const vote = (way, user, v = 'confirm') => pool.query(`INSERT INTO way_votes (area, way_id, kind, user_id, vote, observed, expires) VALUES ('poiana-brasov', $1, 'CLOSED_FOR_GOOD', $2, $3, $4, $5)`, [`osm-way-${way}`, user, v, T - way, T + 9999]);

test('only the owner opens them; events staff see and count only events', async () => {
  for (const name of ['closed', 'found', 'webcams', 'messages', 'problems']) {
    assert.equal((await api(name)).status, 200, name);
    assert.equal((await api(name, undefined, 'helper')).status, 403, name);
    assert.equal((await api(name, {}, 'helper')).status, 403, name);
    assert.equal((await api(name, {}, 'owner', 'https://evil.example')).status, 403, name);
    assert.equal((await api(name, undefined, 'stranger')).status, 403, name);
    assert.equal((await api(`${name}/x`)).status, 404, name);
  }
  assert.deepEqual((await api('waiting', undefined, 'helper')).body, { events: 0 });
  assert.equal((await api('waiting', undefined, 'stranger')).status, 403);
});

test('every tab has its page, and a shared bar that names it', () => {
  const file = (p) => new URL(`../../site/admin/${p}`, import.meta.url);
  const paths = [...readFileSync(file('staff.js'), 'utf8').matchAll(/\['\/admin\/([a-z]*\/?)'/g)].map((m) => m[1]);
  assert.deepEqual(paths, ['', 'website/', 'map/', 'events/', 'closed/', 'found/', 'webcams/', 'messages/', 'problems/', 'campaigns/', 'analytics/']);
  for (const p of paths) {
    assert.ok(existsSync(file(`${p}index.html`)), p);
    const page = readFileSync(file(`${p}index.html`), 'utf8');
    assert.match(page, /<nav id="tabs"/, p); assert.doesNotMatch(page, /<script(?! src=)/, p);
  }
});

// In a browser <div id="google"> is window.google until Google's script loads, which it doesn't after a reload.
test('signing out works on a page that was reloaded, and says so when it did not', async () => {
  const script = readFileSync(new URL('../../site/admin/staff.js', import.meta.url), 'utf8');
  for (const api of [undefined, '/api/partners/']) {
    const parts = {}, sent = []; let reloads = 0, up = true;
    const $ = (id) => id === 'tabs' ? null : (parts[id] ??= { id, hidden: true, textContent: '' });
    const page = vm.createContext({ document: { documentElement: { dataset: { api } }, getElementById: $, querySelectorAll: () => [] }, location: { reload: () => { reloads++; } },
      fetch: async (url, { method = 'GET' } = {}) => { sent.push(`${method} ${url}`); if (!up) throw new TypeError('offline'); return { ok: true, status: 200, json: async () => ({ email: 'ana@example.com', roles: {} }) }; } });
    page.window = page; page.google = $('google');
    vm.runInContext(script, page); await page.Staff.start(null, () => {});
    assert.equal(parts.signout.hidden, false);
    up = false; await parts.signout.onclick(); assert.equal(reloads, 0); assert.match(parts.signout.textContent, /Try again/);
    up = true; await parts.signout.onclick(); assert.equal(reloads, 1); assert.equal(sent.at(-1), `DELETE ${api ?? '/api/admin/'}session`);
  }
});

test('closed for good: the pieces of one slope are one decision, with its name, and it can be taken back', async () => {
  await vote(1, 'google:ana'); await vote(2, 'google:ana'); await vote(2, 'google:bob', 'dispute'); await vote(4, 'google:ana'); await vote(3, 'review:x');
  let l = (await api('closed')).body;
  assert.deepEqual(l.reported.map((r) => [r.resort, r.name, r.lift, r.ids, r.closed, r.runs]),
    [['Poiana Brașov', '2 Carp', false, ['osm-way-1', 'osm-way-2'], 1, 1], ['Poiana Brașov', null, false, ['osm-way-4'], 1, 0]]);
  assert.equal((await api('waiting')).body.closed, 2);
  const { ids } = l.reported[0]; calls.length = 0;
  assert.equal((await api('closed', { ids, area: 'poiana-brasov', closed: true })).status, 400, 'a source is needed');
  assert.equal((await api('closed', { ids: ['1'], area: 'poiana-brasov', closed: true, note: 'x' })).status, 400);
  assert.equal((await api('closed', { ids: 'osm-way-1', area: 'poiana-brasov', closed: true, note: 'x' })).status, 400);
  assert.deepEqual((await api('closed', { ids, area: 'poiana-brasov', closed: true, note: 'operator' })).body, { ok: true, published: true });
  assert.deepEqual(calls, [['drop', 'poiana-brasov']], 'published once');
  l = (await api('closed')).body;
  assert.deepEqual([l.reported.length, l.decided.length, l.decided[0].name, l.decided[0].note, l.decided[0].ids.length], [1, 1, '2 Carp', 'operator', 2]);
  assert.deepEqual((await api('closed', { ids, area: 'poiana-brasov', closed: false })).body, { ok: true, published: true });
  l = (await api('closed')).body;
  assert.deepEqual([l.reported.length, l.decided.length], [1, 0], 'its reports went too');
});

test('webcams: a decision settles the reports too', async () => {
  const add = async (name, status, by) => (await pool.query(`INSERT INTO webcams (name, lat, lon, page_url, status, added_by, created_at) VALUES ($1, 45.59, 25.55, $2, $3, $4, $5) RETURNING id::text`, [name, `https://example.org/${name}`, status, by, T])).rows[0].id;
  const [a, b] = [await add('new', 'pending', 'google:ana'), await add('old', 'live', null)];
  for (const [u, r] of [['google:ana', 'broken'], ['google:bob', 'broken'], ['google:bob', 'private']]) await pool.query('INSERT INTO webcam_reports VALUES ($1, $2, $3, $4)', [b, u, r, T]);
  const by = Object.fromEntries((await api('webcams')).body.webcams.map((w) => [w.id, w]));
  assert.deepEqual([by[a].suggested, by[a].status, by[a].reports, by[b].suggested, by[b].reports], [true, 'pending', {}, false, { broken: 2, private: 1 }]);
  assert.ok(by[a].resort);
  assert.equal('added_by' in by[a], false);
  assert.equal((await api('waiting')).body.webcams, 2);
  assert.equal((await api('webcams', { id: a, status: 'gone' })).status, 400);
  assert.equal((await api('webcams', { id: '999', status: 'live' })).status, 404);
  await api('webcams', { id: a, status: 'live' }); await api('webcams', { id: b, status: 'hidden' });
  assert.equal((await api('waiting')).body.webcams, 0);
});

test('reported messages: closed with a decision, and someone can be allowed again once the report is gone', async () => {
  const add = (id, by) => pool.query(`INSERT INTO message_reports (id, reporter_id, reported_id, messages, at) VALUES ($1, $2, 'google:bob', $3, $4)`, [id, by, JSON.stringify([{ id: 'm', text: 'nasty', at: T }]), T]);
  await add('report-1', 'google:ana'); await add('report-2', 'review:x');
  const { reports } = (await api('messages')).body;
  assert.deepEqual(reports.map((r) => [r.id, r.name, r.messages[0].text]), [['report-1', 'bob', 'nasty']]);
  assert.equal((await api('messages', { id: 'report-1', action: 'nope' })).status, 400);
  assert.equal((await api('messages', { id: 'report-1', action: 'stop_texts' })).status, 200);
  await pool.query('DELETE FROM message_reports');
  assert.deepEqual((await api('messages')).body, { reports: [], stopped: [{ id: 'google:bob', name: 'bob' }] });
  assert.equal((await api('messages', { userId: 'google:bob', action: 'stop_texts' })).status, 400);
  await api('messages', { userId: 'google:bob', action: 'allow_texts' });
  assert.deepEqual((await api('messages')).body.stopped, []);
});

test('problem reports: listed without the position, deleted once dealt with', async () => {
  const add = (id, by) => pool.query(`INSERT INTO problem_reports (id, user_id, kind, text, area, lat, lon, at, created_at) VALUES ($1, $2, 'DANGER', 'rock', 'poiana-brasov', 45, 25, $3, $3)`, [id, by, T]);
  await add('problem-1', 'google:ana'); await add('problem-2', 'review:x');
  const { problems: [p, ...more] } = (await api('problems')).body;
  assert.deepEqual([p.id, p.resort, p.text, more.length, 'lat' in p, 'user_id' in p], ['problem-1', 'Poiana Brașov', 'rock', 0, false, false]);
  assert.equal((await api('waiting')).body.problems, 1);
  assert.equal((await api('problems', { id: 'problem-1' })).status, 400);
  assert.equal((await api('problems', { id: 'problem-1', done: true })).status, 200);
  assert.equal((await api('problems', { id: 'problem-1', done: true })).status, 404);
  assert.equal((await api('waiting')).body.problems, 0);
});

test('resorts by id and by place', () => {
  const r = resortNames();
  assert.equal(r.name('ska-0031b3ac44'), 'Valgehobusemäe suusa- ja puhkekeskus');
  assert.equal(r.name('nowhere'), 'nowhere');
  assert.equal(r.near(46.24, 10.82), 'Madonna di Campiglio');
  assert.equal(r.near(0, 0), null);
});
