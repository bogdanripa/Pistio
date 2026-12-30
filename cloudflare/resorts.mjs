// /resorts/ at Cloudflare: the pages are files (tools/resorts/build.mjs), and what's live is written into them here, so they read
// without JavaScript too. The live part comes from the Pi; with the Pi off, from its last copy in the public maps bucket
// (server/resortpages.js), with its time. Asking for a page never makes anyone read a resort's board.

import { PARTS, esc, partsOf, resortsHtml, sentence, facts } from '../tools/resorts/web/render.js';

const HOST = 'https://pistioapp.com', COPIES = 'https://maps.pistioapp.com/live/', KEEP_S = 30;
/** A page waits this long for what's live, then goes out without; the browser asks again. */
const PAGE_MS = 1500;

async function read(url, ms) {
  const r = await fetch(new Request(url, { signal: AbortSignal.timeout(ms), headers: { accept: 'application/json' } }));
  if (!r.ok) throw new Error(`${url}: ${r.status}`);
  return r.json();
}
/** What's live at [id], or at all of them ('all'); null when neither the Pi nor the copy answers. */
async function live(id, ctx) {
  const cache = globalThis.caches?.default, key = `${HOST}/resorts/kept/${id}.json`, hit = await cache?.match(key);
  if (hit) return hit.json();
  let answer = null;
  try { answer = await read(`${HOST}/api/resorts${id === 'all' ? '' : `/${id}/live`}`, 4000); } catch (e) {
    console.error('resorts: the Pi did not answer', e.message);
    try { answer = { ...(await read(`${COPIES}${id}.json`, 3000)), copy: true }; } catch (e2) { console.error('resorts: no copy', e2.message); }
  }
  // Also when there's none, for a moment: not every page has to wait for a Pi that's off.
  const keep = cache?.put(key, Response.json(answer, { headers: { 'cache-control': `public, max-age=${KEEP_S}` } }));
  if (keep) ctx?.waitUntil?.(keep);
  return answer;
}
const soon = (p, ctx) => { ctx?.waitUntil?.(p.catch(() => null)); return Promise.race([p.catch(() => null), new Promise((f) => setTimeout(f, PAGE_MS, null))]); };

const file = async (env, url, path) => { const r = await env.ASSETS.fetch(new URL(path, url)); return r.ok ? r : null; };
const put = (html, name, words) => html.replace(new RegExp(`(<!--live:${name}-->)[\\s\\S]*?(<!--/live:${name}-->)`), (_, a, b) => a + words + b);
/** Data inside a page: nothing in it may end the script it stands in. */
const data = (x) => JSON.stringify(x).replace(/</g, '\\u003c');
const answer = (html, head) => new Response(head ? null : html, { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-cache' } });
const away = (to, status) => new Response(null, { status, headers: { location: to, 'cache-control': 'no-cache' } });
const json = (x) => (x ? Response.json(x, { headers: { 'cache-control': `public, max-age=${KEEP_S}` } }) : Response.json({ error: 'no_answer' }, { status: 503, headers: { 'cache-control': 'no-store' } }));

/** The answer for an address under /resorts that isn't a file, or null: there's no such page. */
export async function resorts(req, env, ctx, url) {
  const [, , slug, way, more] = url.pathname.split('/'), now = Math.floor(Date.now() / 1000), head = req.method === 'HEAD';
  if (url.pathname === '/resorts') return away(`/resorts/${url.search}`, 301);
  if (slug === 'live.json' && way === undefined) return json(await live('all', ctx));
  if (!slug) {
    const [page, list] = await Promise.all([file(env, url, '/resorts/index.html'), file(env, url, '/resorts/list.json')]);
    if (!page || !list) return null;
    const [all, meta, html] = [await soon(live('all', ctx), ctx), await list.json(), await page.text()];
    return answer(put(put(html, 'resorts', resortsHtml(meta, all, now)), 'data', data(all)), head);
  }
  if (!/^[a-z0-9-]+$/.test(slug)) return null;
  const list = await file(env, url, `/resorts/${slug}/list.json`);
  if (!list) return null;
  const meta = await list.json();
  if (way === 'live.json' && more === undefined) return meta.quiet ? null : json(await live(meta.id, ctx));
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
  return answer(out, head);
}
