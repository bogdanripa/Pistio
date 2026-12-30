import { test } from 'node:test';
import assert from 'node:assert/strict';
import { boardAt, closedPieces, statusAt, words } from '../liveboard.js';
import { resortPageRoutes } from '../resortpages.js';

const T = Date.UTC(2026, 11, 30, 10) / 1000, tz = 'Europe/Bucharest';
const item = (id, kind, status, more = {}) => ({ id, kind, name: id, status, was: status, ways: [`osm-way-${id}`], ...more });
const live = (items, more = {}, now = T) => ({ now, status: { tz, checkedAt: now - 60, updatedAt: null, stale: false, hours: null, items, ...more } });

test('the board now, too old, and at night', () => {
  const a = live([item('1', 'lift', 'open'), item('2', 'lift', 'closed', { closedUntil: T + 9 * 3600 }), item('3', 'slope', 'unknown')]);
  let b = boardAt(a, T);
  assert.deepEqual([b.mode, b.lifts, b.slopes], ['now', { open: 1, total: 2 }, null]);
  assert.deepEqual([...closedPieces(a, T)], ['osm-way-2']);
  b = boardAt(a, T + 4 * 3600); // the lift that's shut for the day is still known, but that isn't "live"
  assert.deepEqual([b.mode, b.lifts, b.items.map((i) => i.now)], ['last', { open: 1, total: 2 }, [null, 'closed', null]]);
  const n = live([item('1', 'lift', 'closed', { opens: '08:30' })]);
  assert.deepEqual([boardAt(n, T).mode, boardAt(n, T).opens, words({ ...n.status.items[0], now: 'closed' }, T)], ['night', '08:30', 'Opens 08:30']);
  // Once the hour has come, the old answer doesn't say it opened.
  assert.equal(statusAt(n, n.status.items[0], T + 23 * 3600), null);
  assert.equal(boardAt(null, T).mode, 'none');
});

function app() {
  const visits = [], puts = [], counted = [];
  class HttpError extends Error { constructor(status, m) { super(m); this.status = status; } }
  const pages = resortPageRoutes({ q: async (sql, p) => { counted.push(p[0]); return { rows: [] }; }, now: () => T, store: { put: async (k) => puts.push(k) },
    live: { known: () => ['a'], forPage: async () => live([item('1', 'lift', 'open')]).status, visit: async (id) => { visits.push(id); return true; } },
    conditions: { forPage: async (id) => { if (id === 'a') throw new Error('no weather'); return { weather: null, webcams: [`cam ${id}`] }; } }, boxes: new Map([['a', []], ['b', []]]), log: { error() {} } });
  return { routes: pages.routes(HttpError), visits, puts, counted };
}
const from = (agent, more = {}) => ({ headers: { 'user-agent': agent, 'x-forwarded-for': '5.6.7.8', ...more }, socket: {} });
const PHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Safari/604.1';

test('only a person on our own page makes the server read a board', async () => {
  const { routes, visits } = app(), look = routes['POST /api/resorts/:id/look'];
  for (const r of [from('Mozilla/5.0 (compatible; Googlebot/2.1)'), from('GPTBot/1.2'), from('curl/8'), from(''), from(PHONE, { 'sec-fetch-site': 'cross-site' })]) assert.ok((await look(r, null, { id: 'a' })).status);
  await routes['GET /api/resorts/:id/live'](from(PHONE), null, { id: 'a' }); await routes['GET /api/resorts']();
  assert.deepEqual(visits, []);
  await look(from(PHONE, { 'sec-fetch-site': 'same-origin' }), null, { id: 'a' });
  assert.deepEqual(visits, ['a']);
});

test('a resort we don\'t monitor: nothing is read, whoever asks; a search only counts', async () => {
  const { routes, visits, counted } = app(), id = 'b';
  await assert.rejects(routes['POST /api/resorts/:id/look'](from(PHONE), null, { id }), { status: 404 });
  await assert.rejects(routes['GET /api/resorts/:id/live'](from(PHONE), null, { id }), { status: 404 });
  await routes['POST /api/resorts/:id/searched'](from(PHONE), null, { id }); await routes['POST /api/resorts/:id/searched'](from('GPTBot/1.2'), null, { id });
  await assert.rejects(routes['POST /api/resorts/:id/searched'](from(PHONE), null, { id: 'free text' }), { status: 404 });
  assert.deepEqual((await routes['GET /api/resorts/:id/around'](from(PHONE), null, { id })).webcams, ['cam b']);
  await assert.rejects(routes['GET /api/resorts/:id/around'](from('GPTBot/1.2'), null, { id }), { status: 403 });
  await assert.rejects(routes['GET /api/resorts/:id/around'](from(PHONE), null, { id: 'nowhere' }), { status: 404 });
  assert.deepEqual([visits, counted], [[], ['b']]);
});

test('without weather the status still comes, and a copy goes to Cloudflare', async () => {
  const { routes, puts } = app(), a = await routes['GET /api/resorts/:id/live'](from(PHONE), null, { id: 'a' });
  assert.deepEqual([a.weather, a.webcams, a.status.items.length], [null, [], 1]);
  await new Promise((f) => setTimeout(f, 50));
  assert.deepEqual(puts, ['live/a.json']);
});
