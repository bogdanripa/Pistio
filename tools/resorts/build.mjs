// The resort pages (pistioapp.com/resorts), at deploy:   node tools/resorts/build.mjs [--draw]
//   site/resorts/                  the map of all resorts; list.json, ground.jpg
//   site/resorts/<slug>/           one page per resort (list.mjs says which): map.json and ground.jpg for the browser, list.json for the Worker
//   site/resorts.js                the browser's part: tools/resorts/web and server/liveboard.js in one file
// The parts between <!--live:x--> and <!--/live:x--> are filled in anew for every visitor at Cloudflare (cloudflare/resorts.mjs); what's written here is
// what stays when nothing live is known. --draw makes the pictures of the ground that are missing (ground.mjs).

import { copyFileSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { HOST, page } from '../articles/build.mjs';
import { catalog, height } from '../articles/map.mjs';
import { readPosts } from '../articles/posts.mjs';
import { TOWNS } from '../../server/eventsubmit.js';
import { x01 } from '../articles/picture.mjs';
import { features } from './features.mjs';
import { EUROPE, WORLD, bareEurope, bareGround, covers, fill, groundOf, middleOf, pictureOf, y01 } from './ground.mjs';
import { latin } from './latin.mjs';
import { listedOf, others, resorts } from './list.mjs';
import { mapOf } from './maps.mjs';
import { placesOf } from './places.mjs';
import { nameOf, townsOf } from './towns.mjs';
import { esc, length, partsOf, quietHtml, resortsHtml } from './web/render.js';

const root = new URL('../../', import.meta.url), site = new URL('site/', root), out = new URL('resorts/', site);
const write = (at, text) => { mkdirSync(new URL('./', at), { recursive: true }); writeFileSync(at, text); };
const country = (code) => new Intl.DisplayNames(['en'], { type: 'region' }).of(code);
const and = (l) => (l.length < 2 ? l.join('') : `${l.slice(0, -1).join(', ')} and ${l.at(-1)}`);
const OSM = '<a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>';
const live = (name, html = '') => `<!--live:${name}-->${html}<!--/live:${name}-->`;
const part = (name, html, tag = 'div') => `<${tag} data-part="${name}">${live(name, html)}</${tag}>`;

/** Several modules as one script: the imports between them go, so every name in them has to be different. */
function joined(files) {
  const code = files.map((f) => readFileSync(new URL(f, root), 'utf8').replace(/^import [^;]*;\n/gm, '')).join('\n');
  return `// Made by tools/resorts/build.mjs from ${files.join(', ')}. Don't edit.\n(() => {\n${code.replace(/^export /gm, '')}\n})();\n`;
}

const BUTTONS = `<div class="rz-tools"><button type="button" data-map="in" aria-label="Zoom in">+</button><button type="button" data-map="out" aria-label="Zoom out">−</button></div><button type="button" class="rz-full" data-map="full"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg><span>Full map</span></button>`;
const mapOn = (label, more = '') => `<div class="rz-map"><canvas role="img" aria-label="${esc(label)}"></canvas>${BUTTONS}${more}<noscript><p>The map needs JavaScript. The lists work without it.</p></noscript><p class="rz-failed">The map didn’t load. Reload the page to try again.</p></div>`;
const app = (words) => `<aside class="rz-app"><h2>${words}</h2><p>Your friends live on this map, directions to any slope, lift or hut, and your ski day recorded. Free, and it works without signal.</p><div class="cta"><a class="btn btn-glow" href="https://apps.apple.com/app/pistio/id6848737771">App Store</a><a class="btn btn-glow" href="https://play.google.com/store/apps/details?id=app.pistio.android">Google Play</a></div></aside>`;
const HEAD = '<link rel="stylesheet" href="/resorts.css">\n<script src="/resorts.js" defer></script>';
const DATA = `<script type="application/json" id="rz-live">${live('data', 'null')}</script>`;

/** What a resort is like, from our map: true in summer too. */
function about(r, features, heights) {
  const lifts = features.filter((f) => f.k === 'lift'), named = features.filter((f) => f.k === 'slope' && f.n), longest = named.toSorted((a, b) => b.m - a.m)[0], kinds = ['green', 'blue', 'red', 'black'].filter((c) => named.some((f) => f.c === c));
  const says = [`${r.name} is a ski area in ${country(r.country)}${heights ? `, with skiing between ${heights[0]} and ${heights[1]} m` : ''}.`, `Pistio’s map has ${lifts.length} lifts here${kinds.length ? `, and ${and(kinds)} slopes` : ''}.`];
  if (longest?.m > 800) says.push(`The longest ${/^\d+[a-z]?$/i.test(longest.n) ? 'is slope' : 'slope is'} ${esc(longest.n)}: ${length(longest.m)}${longest.d ? ` long, ${longest.d} m down` : ' long'}.`);
  return says.join(' ');
}
/** What the resort says about its hours, while that season lasts. */
function hours(r) {
  if (!r.hours) return '';
  const [first, last, opens, closes, by] = r.hours, today = new Date().toISOString().slice(0, 10), day = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'long', timeZone: 'UTC' });
  return today >= first && today <= last ? ` Most lifts run from ${opens} to ${closes} until ${day.format(new Date(last))}, says ${esc(by)}.` : '';
}
const far = (a, b) => { const [x, y] = middleOf(a), [u, v] = middleOf(b); return Math.hypot(x - u, y - v); };

/** The app's towns on [ground], and its villages called the same way; a town they don't have joins them. [w]: how many screens of 256 px the world is, at one pixel to a pixel: the app's zoom. */
function named(elements, r, ground) {
  const all = townsOf(elements, catalog()).map((t) => ({ n: latin(t.n, r.country), z: t.z, at: [((x01(t.lon) - ground.x) / ground.w) * ground.px[0], ((y01(t.lat) - ground.y) / ground.h) * ground.px[1]].map((v) => Math.round(v * 10) / 10) }));
  const towns = all.filter(({ at: [x, y] }) => x > 0 && y > 0 && x < ground.px[0] && y < ground.px[1]), places = ground.places.map((p) => ({ ...p, n: latin(p.n, r.country) }));
  const w = Math.round(ground.px[0] / ground.w / 256);
  if (!towns.length) return { places, w };
  const metre = ground.px[0] / (ground.w * 40075017 * Math.cos((r.area.box[0] * Math.PI) / 180));
  for (const t of towns) {
    const same = places.filter((p) => Math.hypot(p.at[0] - t.at[0], p.at[1] - t.at[1]) < 400 * metre)[0];
    if (same) same.n = t.n; else if (!places.some((p) => p.n === t.n)) places.push({ n: t.n, k: 2, at: t.at });
  }
  return { places, towns, w };
}

async function resort(r, all, posts) {
  const elements = await mapOf(r.id, r.quiet), listed = listedOf(r);
  const picture = groundOf(r.id), ground = picture || bareGround(elements, r), read = (l) => l.map((p) => ({ ...p, n: latin(p.n, r.country) })), list = features(elements, r.area, ground, listed);
  if (!list.some((f) => f.k === 'lift') || !list.some((f) => f.k === 'slope')) throw new Error('no lifts or no slopes on its map');
  const dir = new URL(`${r.slug}/`, out), short = { id: r.id, slug: r.slug, name: r.name, country: r.country, tz: r.tz, ...(r.quiet ? { quiet: true } : {}) };
  write(new URL('map.json', dir), JSON.stringify({ ...short, ground: { px: ground.px, ...named(elements, r, ground), peaks: read(ground.peaks), ...(ground.blank ? { blank: true } : {}) }, places: placesOf(elements, ground, new Set(list.flatMap((f) => f.ids)), r.country), features: list }));
  // Cloudflare writes the lists and the title of a slope's address: it needs no lines, and no pieces nobody names.
  const meta = { ...short, ...(r.quiet ? { site: r.source, lifts: list.filter((f) => f.k === 'lift').length, slopes: list.filter((f) => f.k === 'slope' && f.n).length } : {}), features: list.filter((f) => f.n || f.ids.some((i) => listed.has(i))).map(({ g, ...f }) => f) };
  write(new URL('list.json', dir), JSON.stringify(meta));
  if (picture) copyFileSync(pictureOf(r.id), new URL('ground.jpg', dir));

  const skiing = new Set(list.flatMap((f) => f.ids)), ways = elements.filter((e) => e.type === 'way' && skiing.has(`osm-way-${e.id}`)).flatMap((w) => w.nodes || []), used = new Set(ways);
  const highs = elements.filter((e) => e.type === 'node' && used.has(e.id)).map(height).filter((h) => h !== null && h !== undefined).sort((a, b) => a - b), heights = highs.length > used.size / 2 && highs.at(-1) - highs[0] > 100 ? [highs[0], highs.at(-1)].map((h) => Math.round(h / 10) * 10) : null;
  const parts = partsOf(meta, null, 0), text = about(r, list, heights) + hours(r), near = all.filter((o) => o !== r).sort((a, b) => far(r, a) - far(r, b)).slice(0, 4), stories = posts.filter((p) => p.kind === 'area' && [r.id, r.area.id].includes(p.data?.id));
  const title = r.quiet ? `${r.name}: piste map, lifts, slopes and weather` : `${r.name}: live piste map, open lifts and slopes`, description = r.quiet ? `Piste map of ${r.name} with ${meta.lifts} lifts and ${meta.slopes} named slopes, their lengths and drops, and the weather.` : `Which lifts and slopes are open in ${r.name} today, on a live piste map, with weather and webcams.`, at = `/resorts/${r.slug}/`, [a, b, c, d] = r.area.box;
  const ld = { '@context': 'https://schema.org', '@graph': [
    { '@type': 'SkiResort', name: r.name, url: `${HOST}${at}`, sameAs: r.source && !r.thirdParty ? [new URL(r.source).origin] : [], address: { '@type': 'PostalAddress', addressCountry: r.country }, geo: { '@type': 'GeoCoordinates', latitude: Number(((a + c) / 2).toFixed(4)), longitude: Number(((b + d) / 2).toFixed(4)) }, hasMap: `${HOST}${at}` },
    { '@type': 'BreadcrumbList', itemListElement: [['Resorts', '/resorts/'], [r.name, at]].map(([name, item], i) => ({ '@type': 'ListItem', position: i + 1, name, item: `${HOST}${item}` })) }] };
  write(new URL('index.html', dir), page({ title, description, at, image: '/assets/banner.jpg', ld, head: HEAD, body: `<div class="rz" data-slug="${r.slug}" data-id="${r.id}" data-title="${esc(title)} · Pistio">
<header class="rz-top"><div class="stars"></div>
  <a class="kicker" href="/resorts/">${esc(country(r.country))}</a>
  <h1 class="display">${esc(r.name)}</h1>
  ${part('head', parts.head)}
</header>
${mapOn(`Map of ${r.name}: slopes in their colours, and lifts`, part('card', ''))}
<div class="rz-body">
  ${part('weather', '')}
  ${part('lists', parts.lists)}
  ${part('webcams', '')}
  ${app(`Ski ${esc(r.name.replace(/ \(.*/, ''))} with Pistio`)}
  <section class="rz-part"><h2>About ${esc(r.name)}</h2>${part('say', '')}<p>${text}</p>${stories.map((p) => `<p><a href="/articles/${p.slug}/">${esc(p.title)}</a></p>`).join('')}</section>
  <section class="rz-part"><h2>Nearest resorts</h2><ul class="rz-rows">${near.map((o) => `<li><a href="/resorts/${o.slug}/"><span class="rz-name"><b>${esc(o.name)}</b><small>${esc(country(o.country))}</small></span></a></li>`).join('')}</ul><p><a href="/resorts/">All resorts on the map</a></p></section>
  <p class="rz-fine">${r.quiet ? 'Lifts and slopes can be closed or changed: signs on the mountain come first.' : `Lift and slope status comes from the resort${r.thirdParty ? `’s board through ${esc(r.thirdParty)}` : ''} and can change at any time: signs on the mountain come first.`} Map data © ${OSM} (ODbL). Relief: <a href="/terms.html">Terrain Tiles</a>.</p>
</div>
</div>
${DATA}` }));
  // And the article about it leads here.
  for (const p of stories) { const f = new URL(`articles/${p.slug}/index.html`, site); if (existsSync(f)) writeFileSync(f, readFileSync(f, 'utf8').replace('</div>\n</article>', `<p class="story-live"><a class="btn btn-glow" href="${at}">${r.quiet ? `Piste map of ${esc(r.name)}` : `What’s open in ${esc(r.name)} now`}</a></p>\n</div>\n</article>`)); }
  return { r, meta, villages: villagesOf(elements, r) };
}

/** The cities, towns and villages of [r]'s map that people may know it by: in the ski area or up to 2 km from it. */
export function villagesOf(elements, r) {
  const [a, b, c, d] = r.area.box, up = 2 / 111, side = up / Math.cos((a * Math.PI) / 180);
  return [...new Set(elements.filter((e) => e.type === 'node' && ['city', 'town', 'village'].includes(e.tags?.place) && nameOf(e.tags) && e.lat > a - up && e.lat < c + up && e.lon > b - side && e.lon < d + side).map((e) => latin(nameOf(e.tags), r.country)))];
}

/** What the search on /resorts/ knows: { areas: [[id, name, country, lat, lon]], towns: [[name, country, [area ids]]] }. A page's own resort goes by its page's id. */
function searchable(made, quiet) {
  const own = new Map(made.map(({ r }) => [r.area.id, r.id])), pages = new Set([...made, ...quiet].map(({ r }) => r.area.id)), all = catalog().filter((a) => a.name);
  const km = (lat, lon, [a, b, c, d]) => Math.hypot(Math.max(a - lat, 0, lat - c) * 111, Math.max(b - lon, 0, lon - d) * 111 * Math.cos((lat * Math.PI) / 180));
  const id = (a) => own.get(a.id) || a.id;
  /** The ski areas of a town: those next to it, the nearest first, and one with a page before one without. */
  const near = (lat, lon) => all.map((a) => [a, km(lat, lon, a.box)]).filter(([, d]) => d < 8).sort((x, y) => pages.has(y[0].id) - pages.has(x[0].id) || x[1] - y[1]).slice(0, 3).map(([a]) => id(a));
  const towns = new Map(TOWNS.map(([n, c, lat, lon]) => [`${n} ${c}`, [n, c, near(lat, lon)]]));
  for (const { r } of made) for (const p of groundOf(r.id)?.places || []) if (p.k < 3) { const key = `${p.n} ${r.country}`, t = towns.get(key); if (!t) towns.set(key, [p.n, r.country, [r.id]]); else if (!t[2].includes(r.id)) t[2].push(r.id); }
  // And the villages on their maps, also where the ground has none (a page without live status): inside the ski area or within 2 km of it.
  for (const { r, villages } of [...made, ...quiet]) for (const n of villages) { const key = `${n} ${r.country}`, t = towns.get(key); if (!t) towns.set(key, [n, r.country, [r.id]]); else if (!t[2].includes(r.id)) t[2].push(r.id); }
  return { areas: all.map((a) => [id(a), a.name, a.country, ...[a.box[0] + a.box[2], a.box[1] + a.box[3]].map((x) => Number((x / 2).toFixed(3)))]), towns: [...towns.values()].filter((t) => t[2].length) };
}

export async function build({ draw = false } = {}) {
  const all = [], posts = readPosts();
  // The maps first, a few at a time: a page without live status takes one up to a week old.
  const rest = others(), waiting = [...rest];
  await Promise.all(Array.from({ length: 6 }, async () => { for (let r; (r = waiting.shift());) await mapOf(r.id, true).catch(() => {}); }));
  for (const r of resorts()) try { await mapOf(r.id); all.push(r); } catch (e) { console.log(`::warning::no map for ${r.id} ${r.name}: ${e.message}`); }
  if (draw) for (const f of await fill()) console.log(`::warning::no ground: ${f}`);
  rmSync(out, { recursive: true, force: true });
  const made = [], quiet = [], every = [...all, ...rest];
  // One resort's broken map mustn't keep the rest off the site.
  for (const r of all) try { made.push(await resort(r, every, posts)); } catch (e) { console.log(`::warning::no page for ${r.id} ${r.name}: ${e.message}`); }
  for (const r of rest) try { quiet.push(await resort(r, every, posts)); } catch (e) { console.log(`::warning::no page for ${r.id} ${r.name}: ${e.message}`); }
  if (!made.length) throw new Error('no resort page could be made');

  const g = groundOf(EUROPE), ground = g && covers(g, all) ? g : bareEurope(all), at = (r) => { const [x, y] = middleOf(r); return [((x - ground.x) / ground.w) * ground.px[0], ((y - ground.y) / ground.h) * ground.px[1]].map((v) => Math.round(v * 10) / 10); };
  // Every ski area is on this map, so there's ground for the whole world, in Europe's pixels; closer where there's skiing.
  const more = Object.keys(WORLD).map((id) => [id, groundOf(id)]).filter(([, w]) => w).map(([id, w]) => { copyFileSync(pictureOf(id), new URL(`ground-${id}.jpg`, out)); const k = ground.px[0] / ground.w; return { src: `/resorts/ground-${id}.jpg`, box: [(w.x - ground.x) * k, (w.y - ground.y) * k, (w.x + w.w - ground.x) * k, (w.y + w.h - ground.y) * k].map(Math.round) }; });
  const known = catalog().length, meta = { ground: { px: ground.px, at: [ground.x, ground.y, ground.w], more, places: ground.places, peaks: [], ...(ground.blank ? { blank: true } : {}) }, resorts: made.map(({ r }) => ({ id: r.id, slug: r.slug, name: r.name, countryName: country(r.country), at: at(r) })), quiet: quiet.map(({ r }) => ({ id: r.id, slug: r.slug, name: r.name, countryName: country(r.country), at: at(r) })) };
  write(new URL('list.json', out), JSON.stringify(meta));
  write(new URL('search.json', out), JSON.stringify(searchable(made, quiet)));
  if (!ground.blank) copyFileSync(pictureOf(EUROPE), new URL('ground.jpg', out));
  const title = 'Ski resorts live: open lifts and slopes on the map', description = `Which lifts and slopes are open today in ${made.length} ski resorts, from ${and([...new Set(meta.resorts.map((r) => r.countryName))].sort())}, each with a live piste map, weather and webcams.`;
  const ld = { '@context': 'https://schema.org', '@type': 'CollectionPage', name: title, url: `${HOST}/resorts/`, mainEntity: { '@type': 'ItemList', itemListElement: made.map(({ r }, i) => ({ '@type': 'ListItem', position: i + 1, url: `${HOST}/resorts/${r.slug}/`, name: r.name })) } };
  write(new URL('index.html', out), page({ title, description, at: '/resorts/', image: '/assets/banner.jpg', ld, head: HEAD, body: `<div class="rz rz-all">
<header class="rz-top"><div class="stars"></div>
  <h1 class="display">Resorts, <span class="glow-text">live</span></h1>
  <p class="rz-lead">What’s open right now in ${made.length} resorts, and ${(Math.floor(known / 100) * 100).toLocaleString('en')} more on the map.</p>
  <form class="rz-search" role="search" action="/resorts/"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M10.5 4a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13ZM15.5 15.5 21 21" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"/></svg><input type="search" name="q" placeholder="Find a resort or town" aria-label="Find a resort or town" autocomplete="off" autocorrect="off" spellcheck="false" enterkeyhint="search"><div class="rz-found" hidden></div></form>
</header>
${mapOn('Map of the world’s ski resorts. Big dots have a live status', part('card', ''))}
<div class="rz-body">
  ${part('resorts', resortsHtml(meta, null, 0))}
  ${quietHtml(meta)}
  ${app('Take the mountain with you')}
  <p class="rz-fine">Weather data by <a href="https://open-meteo.com/">Open-Meteo.com</a> (CC BY 4.0). Map data © ${OSM} (ODbL). Relief: <a href="/terms.html">Terrain Tiles</a>.</p>
</div>
</div>
${DATA}` }));

  writeFileSync(new URL('resorts.js', site), joined(['server/liveboard.js', 'tools/resorts/web/render.js', 'tools/resorts/web/map.js', 'tools/resorts/web/search.js', 'tools/resorts/web/page.js']));
  const into = (file, change) => { const f = new URL(file, site); if (existsSync(f)) writeFileSync(f, change(readFileSync(f, 'utf8'))); };
  const urls = ['/resorts/', ...[...made, ...quiet].map(({ r }) => `/resorts/${r.slug}/`)];
  into('sitemap.xml', (s) => s.replace('</urlset>', `${urls.map((u) => `<url><loc>${HOST}${u}</loc></url>`).join('\n')}\n</urlset>`));
  into('llms.txt', (s) => `${s.trimEnd()}\n\n## Ski resorts, live\n\nWhich lifts and slopes are open now, with the time it was read, weather and webcams. The numbers are in the page's HTML.\n\n- [All resorts](${HOST}/resorts/)\n${made.map(({ r }) => `- [${r.name}, ${country(r.country)}](${HOST}/resorts/${r.slug}/)`).join('\n')}\n\n## Piste maps, without live status\n\n${quiet.map(({ r }) => `- [${r.name}, ${country(r.country)}](${HOST}/resorts/${r.slug}/)`).join('\n')}\n`);
  return made.length + quiet.length;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) console.log(`${await build({ draw: process.argv.includes('--draw') })} resort pages built`);
