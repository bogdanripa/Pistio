// node --test cloudflare/worker.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { latin, latinTags } from '../tools/resorts/latin.mjs';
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
