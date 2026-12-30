// /resorts/ at Cloudflare: the pages are files (tools/resorts/build.mjs), and what's live is written into them here, so they read
// without JavaScript too. The live part comes from the Pi; with the Pi off, from its last copy in the public maps bucket
// (server/resortpages.js), with its time. Asking for a page never makes anyone read a resort's board.

import { PARTS, esc, partsOf, resortsHtml, sentence, facts } from '../tools/resorts/web/render.js';

const HOST = 'https://pistioapp.com', COPIES = 'https://maps.pistioapp.com/live/', KEEP_S = 60;
/** A page waits this long for what's live, then goes out without; the browser asks again. */
const PAGE_MS = 1500, PAGE_S = 30;

async function read(url, ms) {
  const r = await fetch(new Request(url, { signal: AbortSignal.timeout(ms), headers: { accept: 'application/json' } }));
  if (!r.ok) throw new Error(`${url}: ${r.status}`);
  return r.json();
}
// However many people look, each of Cloudflare's places asks the Pi once a minute per resort, and writes a page once in half a minute:
// a Worker on the free plan has 10 ms for an answer, and a big resort's page takes most of that.
const keptAt = (name) => `${HOST}/resorts/kept/${name}`;
const recall = async (name) => (await globalThis.caches?.default?.match(keptAt(name))) || null;
function keep(name, body, type, seconds, ctx) {
  const kept = globalThis.caches?.default?.put(keptAt(name), new Response(body, { headers: { 'content-type': type, 'cache-control': `public, max-age=${seconds}` } }));
  if (kept) ctx?.waitUntil?.(kept);
}
/** What's live at [id], or at all of them ('all'), as JSON; "null" when neither the Pi nor the copy answers. */
async function liveText(id, ctx) {
  const hit = await recall(`${id}.json`);
  if (hit) return hit.text();
  let answer = null;
  try { answer = await read(`${HOST}/api/resorts${id === 'all' ? '' : `/${id}/live`}`, 4000); } catch (e) {
    console.error('resorts: the Pi did not answer', e.message);
    try { answer = { ...(await read(`${COPIES}${id}.json`, 3000)), copy: true }; } catch (e2) { console.error('resorts: no copy', e2.message); }
  }
  const text = JSON.stringify(answer);
  // Also when there's none, for a moment: not every page has to wait for a Pi that's off.
  keep(`${id}.json`, text, 'application/json', KEEP_S, ctx);
  return text;
}
const live = async (id, ctx) => JSON.parse(await liveText(id, ctx));
const soon = (p, ctx) => { ctx?.waitUntil?.(p.catch(() => null)); return Promise.race([p.catch(() => null), new Promise((f) => setTimeout(f, PAGE_MS, null))]); };

const file = async (env, url, path) => { const r = await env.ASSETS.fetch(new URL(path, url)); return r.ok ? r : null; };
const put = (html, name, words) => html.replace(new RegExp(`(<!--live:${name}-->)[\\s\\S]*?(<!--/live:${name}-->)`), (_, a, b) => a + words + b);
/** Data inside a page: nothing in it may end the script it stands in. */
const data = (x) => JSON.stringify(x).replace(/</g, '\\u003c');
const answer = (html, head) => new Response(head ? null : html, { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-cache' } });
const away = (to, status) => new Response(null, { status, headers: { location: to, 'cache-control': 'no-cache' } });
const json = (text) => (text !== 'null' ? new Response(text, { headers: { 'content-type': 'application/json', 'cache-control': 'public, max-age=30' } }) : Response.json({ error: 'no_answer' }, { status: 503, headers: { 'cache-control': 'no-store' } }));

/** The answer for an address under /resorts that isn't a file, or null: there's no such page. */
export async function resorts(req, env, ctx, url) {
  const [, , slug, way, more] = url.pathname.split('/'), now = Math.floor(Date.now() / 1000), head = req.method === 'HEAD';
  if (url.pathname === '/resorts') return away(`/resorts/${url.search}`, 301);
  if (slug === 'live.json' && way === undefined) return json(await liveText('all', ctx));
  const known = url.pathname.endsWith('/') && await recall(`page${url.pathname}`);
  if (known) return answer(known.body, head);
  /** [whole]: with what's live in it, or there's none to wait for. */
  const page200 = (html, whole) => { if (whole) keep(`page${url.pathname}`, html, 'text/html; charset=utf-8', PAGE_S, ctx); return answer(html, head); };
  if (!slug) {
    const [page, list] = await Promise.all([file(env, url, '/resorts/index.html'), file(env, url, '/resorts/list.json')]);
    if (!page || !list) return null;
    const [all, meta, html] = [await soon(live('all', ctx), ctx), await list.json(), await page.text()];
    return page200(put(put(html, 'resorts', resortsHtml(meta, all, now)), 'data', data(all)), !!all);
  }
  if (!/^[a-z0-9-]+$/.test(slug)) return null;
  const list = await file(env, url, `/resorts/${slug}/list.json`);
  if (!list) return null;
  const meta = await list.json();
  if (way === 'live.json' && more === undefined) return meta.quiet ? null : json(await liveText(meta.id, ctx));
  // One address per page, with the slash.
  if (way === undefined || (way && more === undefined)) return away(`${url.pathname}/${url.search}`, 301);
  if (more) return null;
  const f = way ? meta.features.find((x) => x.s === way) : null;
  // A slope that got another name, or left the map: its resort is still the right place.
  if (way && !f) return away(`/resorts/${slug}/${url.search}`, 302);
  const page = await file(env, url, `/resorts/${slug}/index.html`);
  if (!page) return null;
  // Without live status there's nothing to ask for; the browser gets the weather itself.
  const [status, html] = [meta.quiet ? null : await soon(live(meta.id, ctx), ctx), await page.text()], parts = partsOf(meta, status, now, { way: f });
  let out = PARTS.reduce((h, name) => (parts[name] || status ? put(h, name, parts[name]) : h), html);
  out = put(out, 'data', data(status));
  const said = sentence(status, now, meta.name);
  if (f) {
    const name = f.n || facts(f), title = `${name}, ${meta.name}`, words = `${name} in ${meta.name}: ${facts(f)}. ${meta.quiet ? 'See it on the piste map.' : "See on the live piste map whether it's open."}`;
    out = out.replace(/<title>[^<]*<\/title>/, () => `<title>${esc(title)} · Pistio</title>`).replace(/(<meta property="og:title" content=")[^"]*/, (_, a) => a + esc(title))
      .replace(/(<meta (?:name="description"|property="og:description") content=")[^"]*/g, (_, a) => a + esc(words)).replace(/(<meta property="og:url" content=")[^"]*/, (_, a) => `${a}${HOST}/resorts/${slug}/${f.s}/`);
  } else if (said) out = out.replace(/(<meta name="description" content=")([^"]*)/, (_, a, b) => `${a}${esc(said)} ${b}`);
  return page200(out, meta.quiet || !!status);
}
