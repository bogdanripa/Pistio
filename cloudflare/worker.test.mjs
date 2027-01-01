// node --test cloudflare/worker.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { latin, latinTags } from '../tools/resorts/latin.mjs';
import { across } from '../tools/resorts/towns.mjs';
import { headHtml } from '../tools/resorts/web/render.js';
import worker from './worker.mjs';

const FILES = { '/index.html': 'home', '/articles/index.html': 'articles', '/404.html': 'off piste', '/503.html': 'back soon' };
const env = { ASSETS: { fetch: async (r) => { const f = FILES[new URL(r.url || r).pathname]; return new Response(f || null, { status: f ? 200 : 404 }); } } };
/** Asks the Worker; [pi] is what the Pi does. */
async function ask(path, pi, init) {
  const asked = [];
  globalThis.fetch = async (r) => { asked.push(r); return pi(r); };
  const r = await worker.fetch(new Request(`https://pistioapp.com${path}`, init), env);
  return { status: r.status, body: await r.text(), to: r.headers.get('location'), asked };
}
const down = async () => { throw new Error('connection lost'); };
const json404 = async () => Response.json({ error: 'not_found' }, { status: 404 });

test('folders are files, with or without the Pi', async () => {
  for (const [path, body] of [['/', 'home'], ['/?fbclid=1', 'home'], ['/articles/', 'articles']]) {
    const r = await ask(path, down);
    assert.deepEqual([r.status, r.body, r.asked.length], [200, body, 0], path);
  }
});

test('what the Pi answers comes back as it is, redirects too', async () => {
  const r = await ask('/c-madonna?utm=1', async () => new Response(null, { status: 302, headers: { location: '/?utm=1' } }));
  assert.deepEqual([r.status, r.to, r.asked[0].redirect, r.asked[0].url], [302, '/?utm=1', 'manual', 'https://pistioapp.com/c-madonna?utm=1']);
  const e = await ask('/events/x', async () => new Response('Event not found', { status: 404, headers: { 'content-type': 'text/html' } }));
  assert.deepEqual([e.status, e.body], [404, 'Event not found']);
});

test('an unknown address is a 404 page', async () => {
  for (const path of ['/nope', '/nope/']) assert.deepEqual((({ status, body }) => [status, body])(await ask(path, json404)), [404, 'off piste'], path);
});

test('the Pi is down: a page that says so, and campaign links still open the homepage', async () => {
  for (const pi of [down, async () => new Response('error code: 1033', { status: 530 })]) {
    const r = await ask('/events/x', pi);
    assert.deepEqual([r.status, r.body], [503, 'back soon']);
    const c = await ask('/c-madonna?fbclid=1', pi);
    assert.deepEqual([c.status, c.to], [302, '/?fbclid=1']);
  }
});

test('a form that is sent goes to the Pi with its body', async () => {
  const r = await ask('/partners/', async (q) => new Response(await q.text()), { method: 'POST', body: 'hello' });
  assert.deepEqual([r.status, r.body], [200, 'hello']);
});

// ---------- /resorts/ ----------
const META = { id: 'ska-1', slug: 'poiana', name: 'Poiana', country: 'RO', tz: 'Europe/Bucharest', features: [{ s: 'sulinar', n: 'Sulinar', k: 'slope', c: 'red', m: 1600, d: 300, ids: ['osm-way-1'] }, { s: 'ruia', n: 'Ruia', k: 'lift', t: 'Chairlift', m: 900, ids: ['osm-way-2'] }] };
const PAGE = `<title>Poiana · Pistio</title><meta name="description" content="d"><meta property="og:title" content="t"><p><!--live:head-->nothing<!--/live:head--></p><!--live:lists-->map's list<!--/live:lists--><!--live:card--><!--/live:card--><script id="rz-live"><!--live:data-->null<!--/live:data--></script>`;
Object.assign(FILES, { '/resorts/poiana/index.html': PAGE, '/resorts/poiana/list.json': JSON.stringify(META), '/resorts/index.html': '<!--live:resorts-->list<!--/live:resorts--><!--live:data-->null<!--/live:data-->', '/resorts/list.json': JSON.stringify({ resorts: [{ id: 'ska-1', slug: 'poiana', name: 'Poiana', countryName: 'Romania' }] }) });
const nowS = () => Math.floor(Date.now() / 1000);
const status = (age) => { const t = nowS() - age, i = (id, kind, name, st, way) => ({ id, kind, name, status: st, was: st, ways: [way] }); return { area: 'ska-1', now: t, weather: null, webcams: [], status: { source: 'https://example.com/', thirdParty: null, tz: 'Europe/Bucharest', checkedAt: t, updatedAt: null, stale: false, hours: null, items: [i('a', 'slope', '</script><b>Sulinar', 'open', 'osm-way-1'), i('b', 'lift', 'Ruia', 'closed', 'osm-way-2')] } }; };

test('a resort: what is live is in the HTML, and nothing in it can break out', async () => {
  const r = await ask('/resorts/poiana/', async (q) => { assert.equal(q.url, 'https://pistioapp.com/api/resorts/ska-1/live'); assert.equal(q.method, 'GET'); return Response.json(status(0)); });
  assert.equal(r.status, 200); assert.match(r.body, /Live</); assert.match(r.body, /rz-state open/); assert.doesNotMatch(r.body, /<\/script><b>/);
});

test('a list from an earlier day is not called live, and says its day', () => {
  const live = status(60); live.status.listDay = '2026-12-30';
  const html = headHtml(live, nowS());
  assert.match(html, /List of Wed 30 Dec/); assert.match(html, /The resort’s latest list is from Wed 30 Dec\./); assert.doesNotMatch(html, /Live</); assert.match(html, /<b>1<i>\/1/);
});

test('a resort with the Pi off: the last copy with its time, or the page as it is', async () => {
  const off = async (q) => (q.url.startsWith('https://maps.pistioapp.com/live/ska-1.json') ? Response.json(status(26 * 3600)) : down());
  const r = await ask('/resorts/poiana/', off);
  assert.match(r.body, /Last known: /); assert.match(r.body, /Was open/); assert.doesNotMatch(r.body, /rz-state open/);
  assert.equal(JSON.parse((await ask('/resorts/poiana/live.json', off)).body).copy, true);
  const n = await ask('/resorts/poiana/', down);
  assert.equal(n.status, 200); assert.match(n.body, /No live status/); assert.match(n.body, /\/resorts\/poiana\/ruia\//);
  assert.equal((await ask('/resorts/poiana/live.json', down)).status, 503);
});

test('a resort without live status: nobody is asked, and it says so', async () => {
  const quiet = { ...META, id: 'ska-2', slug: 'quiet', name: 'Quiet', quiet: true, site: 'https://www.example.com/', lifts: 1, slopes: 1 };
  Object.assign(FILES, { '/resorts/quiet/index.html': PAGE, '/resorts/quiet/list.json': JSON.stringify(quiet) });
  const r = await ask('/resorts/quiet/sulinar/', down);
  assert.deepEqual([r.status, r.asked.length], [200, 0]); assert.match(r.body, /No live status here yet/); assert.match(r.body, /href="https:\/\/www\.example\.com\/"/); assert.doesNotMatch(r.body, /live piste map/);
  assert.equal((await ask('/resorts/quiet/live.json', json404)).status, 404);
});

test('addresses under /resorts', async () => {
  const pi = async (q) => Response.json(q.url.endsWith('/live') ? status(0) : { now: nowS(), resorts: {} });
  for (const [path, code, to] of [['/resorts', 301, '/resorts/'], ['/resorts/poiana', 301, '/resorts/poiana/'], ['/resorts/poiana/sulinar?x=1', 301, '/resorts/poiana/sulinar/?x=1'], ['/resorts/poiana/gone/', 302, '/resorts/poiana/'], ['/resorts/nowhere/', 404, null], ['/resorts/poiana/ruia/x', 404, null], ['/resorts/%3Cb%3E/', 404, null]]) {
    const r = await ask(path, pi); assert.deepEqual([r.status, r.to], [code, to], path);
  }
  const way = await ask('/resorts/poiana/sulinar/', pi);
  assert.match(way.body, /<title>Sulinar, Poiana · Pistio<\/title>/); assert.match(way.body, /rz-card/);
  assert.match((await ask('/resorts/', pi)).body, /href="\/resorts\/poiana\/"/);
});

test('names in Cyrillic are shown in Latin letters', () => {
  assert.deepEqual(['Бъндеришка поляна', '9а', 'Щъркелово'].map((n) => latin(n, 'BG')), ['Banderishka polyana', '9a', 'Shtarkelovo']);
  assert.equal(latin('Ястребец', 'RU'), 'Yastrebets'); assert.equal(latin('Drumul Roșu', 'RO'), 'Drumul Roșu');
  assert.equal(latinTags({ name: 'Ски път', 'name:en': 'Ski Road 2' }, 'BG').name, 'Ski Road 2'); assert.equal(latinTags({ name: 'Brenta', 'name:en': 'Other' }, 'IT').name, 'Brenta');
});

// The same cases as the app's (shared TownsTest.kt): both maps name the same towns.
const place = (kind, name, lat, lon, more = {}) => ({ tags: { place: kind, name, ...more }, lat, lon }), lifts = (n, lat, lon) => Array.from({ length: n }, (_, i) => ({ lat: lat + i * 0.0001, lon })), said = (l) => l.map((t) => t.n);

test('a ski area across several valleys names its towns, one with a single town none', () => {
  const valleys = [['village', 'Val Thorens', 45.298, 6.58, 9], ['village', 'Les Menuires', 45.324, 6.537, 7], ['village', 'Saint-Martin-de-Belleville', 45.38, 6.505, 1], ['village', 'Méribel', 45.397, 6.566, 5], ['village', 'Courchevel', 45.415, 6.634, 6], ['hamlet', 'La Tania', 45.431, 6.596, 3], ['hamlet', 'Praranger', 45.345, 6.56, 1], ['town', 'Moûtiers', 45.485, 6.53, 0]];
  const of = (l) => across(l.map(([k, n, a, b]) => place(k, n, a, b)), l.flatMap(([, , a, b, n]) => lifts(n, a, b + 0.001)));
  assert.deepEqual(said(of(valleys)), ['Val Thorens', 'Les Menuires', 'Courchevel', 'Méribel', 'Saint-Martin-de-Belleville', 'La Tania']);
  assert.ok(of(valleys).every((t) => t.z === 8.5));
  assert.deepEqual(of([['town', 'Sinaia', 45.35, 25.55, 3], ['hamlet', 'Cota 1000', 45.358, 25.548, 1]]), []);
  assert.deepEqual(of([]), []);
});

test('a town of several languages is named in one, and a village comes before a hamlet with more lifts', () => {
  const of = (name, more) => said(across([place('village', 'Corvara', 46.55, 11.873), place('village', name, 46.574, 11.672, more)], [...lifts(3, 46.55, 11.873), ...lifts(2, 46.574, 11.672)]))[1];
  assert.deepEqual([of('Urtijëi - Ortisei - St. Ulrich', { 'name:en': 'Ortisei' }), of('Urtijëi - Ortisei - St. Ulrich'), of('白馬村', { 'name:en': 'Hakuba' }), of('Bușteni'), of('San Ćiascian - St. Kassian - San Cassiano', { 'name:it': 'San Cassiano' })], ['Ortisei', 'Urtijëi', 'Hakuba', 'Bușteni', 'San Cassiano']);
  assert.deepEqual(said(across([place('hamlet', 'Oberlech', 47.21844, 10.13757), place('village', 'Lech', 47.20912, 10.14013), place('village', 'Zürs', 47.17122, 10.16317)], [...lifts(10, 47.2184, 10.1375), ...lifts(3, 47.2091, 10.1401), ...lifts(5, 47.1712, 10.1631)])).sort(), ['Lech', 'Zürs']);
});

test('a village called like a ski area comes first, by the name skiers use', () => {
  const at = [45.39095, 6.56729, 45.38044, 6.55432, 45.39672, 6.57117, 45.38898, 6.59316, 45.40258, 6.56994, 45.40246, 6.57758, 45.40483, 6.57893, 45.39435, 6.58842, 45.41538, 6.56543, 45.40508, 6.57796, 45.39088, 6.56802, 45.37715, 6.56348, 45.39143, 6.56711, 45.38928, 6.58805, 45.39206, 6.56820, 45.39394, 6.57562, 45.39394, 6.57562, 45.39641, 6.58560, 45.40807, 6.56088, 45.39448, 6.56559, 45.42836, 6.55757, 45.40807, 6.56088, 45.39278, 6.56702, 45.39263, 6.56631, 45.39692, 6.57395, 45.39633, 6.57452, 45.39129, 6.56685, 45.39052, 6.55976, 45.39528, 6.57459, 45.39420, 6.57507, 45.39559, 6.57509, 45.39386, 6.57694, 45.40256, 6.58724, 45.40754, 6.60205, 45.39881, 6.58862, 45.38892, 6.59854, 45.38193, 6.56324, 45.38034, 6.55480, 45.40474, 6.57847, 45.40107, 6.58249, 45.39605, 6.57545, 45.39570, 6.57568, 45.40470, 6.57818, 45.40346, 6.57729, 45.39661, 6.58468, 45.39647, 6.58534, 45.37108, 6.58066, 45.34355, 6.57748, 45.37213, 6.58010, 45.37991, 6.59706, 45.37411, 6.58013, 45.37392, 6.57314, 45.37242, 6.58013, 45.36845, 6.57305, 45.37149, 6.57757, 45.37083, 6.57687, 45.41479, 6.63308, 45.39621, 6.62032, 45.41456, 6.63215, 45.40634, 6.61408, 45.41401, 6.63175, 45.41051, 6.61624], stations = Array.from({ length: at.length / 2 }, (_, i) => ({ lat: at[i * 2], lon: at[i * 2 + 1] }));
  const places = [['Belvedere', 45.393, 6.5748], ['Meribel-les-Allues', 45.39906, 6.56661], ['Morel', 45.40379, 6.56915], ['Méribel-Mottaret', 45.37379, 6.58096], ['Méribel Village', 45.41647, 6.56506], ['La Gittaz', 45.41196, 6.56169]].map((p) => place('hamlet', ...p)).concat(place('village', 'Courchevel', 45.4141, 6.63499));
  const areas = [{ name: 'Méribel', box: [45.3035, 6.4732, 45.4484, 6.6794] }, { name: 'Courchevel', box: [45.3653, 6.5777, 45.4412, 6.6858] }];
  assert.ok(said(across(places, stations)).includes('Belvedere'));
  const named = said(across(places, stations, areas));
  assert.deepEqual(named.slice(0, 3).sort(), ['Courchevel', 'Méribel', 'Méribel-Mottaret']);
  assert.ok(!named.includes('Belvedere') && !named.includes('La Gittaz'));
});

test('a thousand visitors of a resort page ask the Pi once', async () => {
  const store = new Map(), asked = [], live = { area: 'ska-1', now: Date.now() / 1000, status: { source: 'https://a.example', tz: 'Europe/Paris', checkedAt: Date.now() / 1000 - 60, updatedAt: null, items: [{ id: 'l1', kind: 'lift', name: 'Lift', ways: ['osm-way-1'], status: 'open', was: 'open' }] }, weather: null, webcams: [] };
  const files = { '/resorts/a/list.json': JSON.stringify({ id: 'ska-1', slug: 'a', name: 'A', tz: 'Europe/Paris', features: [{ s: 'lift', n: 'Lift', k: 'lift', t: 'Gondola', m: 900, ids: ['osm-way-1'] }] }), '/resorts/a/index.html': '<title>A</title><meta name="description" content="A."><!--live:head--><!--/live:head--><!--live:data-->null<!--/live:data-->', '/404.html': 'off piste' };
  const assets = { ASSETS: { fetch: async (r) => { const f = files[new URL(r.url || r).pathname]; return new Response(f || null, { status: f ? 200 : 404 }); } } };
  let up = false;
  globalThis.fetch = async (r) => { asked.push(new URL(r.url || r).pathname); if (!up) throw new Error('connection lost'); await new Promise((f) => setTimeout(f, 20)); return Response.json(live); };
  globalThis.caches = { default: { match: async (k) => store.get(k)?.clone(), put: async (k, r) => { store.set(k, r.clone()); } } };
  try {
    const get = async (path) => { const r = await worker.fetch(new Request(`https://pistioapp.com${path}`), assets, { waitUntil() {} }); return [r.status, await r.text()]; };
    // With the Pi off nothing of the page is kept: the next one may have what's live.
    assert.match((await get('/resorts/a/'))[1], /-->null<!--/);
    assert.deepEqual([...store.keys()].filter((k) => k.includes('/page/')), []);
    store.clear(); asked.length = 0; up = true;
    const pages = [await get('/resorts/a/')]; pages.push(...await Promise.all(Array.from({ length: 500 }, () => get('/resorts/a/')))); const polls = await Promise.all(Array.from({ length: 500 }, () => get('/resorts/a/live.json')));
    assert.ok(pages.every(([status, html]) => status === 200 && html.includes('"checkedAt"')) && polls.every(([status, text]) => status === 200 && JSON.parse(text).area === 'ska-1'));
    assert.deepEqual(asked, ['/api/resorts/ska-1/live']);
    assert.deepEqual((await get('/resorts/a/?utm=1'))[1], pages[0][1]);
    assert.equal(asked.length, 1);
  } finally { delete globalThis.caches; }
});
