// Opens every link of the given articles:   node tools/articles/links.mjs <slug> [<slug>...]
// Fails on pages that don't exist. Some sites refuse programs (403, 429...): those are only listed, to be opened in a browser.

import { photo, pictures, readPosts } from './posts.mjs';

const slugs = process.argv.slice(2), posts = readPosts();
const chosen = posts.filter((p) => slugs.includes(p.slug));
if (chosen.length !== slugs.length || !slugs.length) throw new Error('which articles?');
const headers = { 'user-agent': 'Mozilla/5.0 (compatible; link-check/1.0)', accept: 'text/html,*/*' };
async function open(url) {
  for (let n = 1; ; n++) {
    try { const r = await fetch(url, { headers, signal: AbortSignal.timeout(20000) }); await r.body?.cancel(); return r.status; }
    catch (e) { if (n === 3) return e.cause?.code === 'ENOTFOUND' ? 'no such site' : `no answer (${e.cause?.code || e.name})`; await new Promise((f) => setTimeout(f, 3000)); }
  }
}
let broken = 0;
for (const p of chosen) {
  const links = new Set([...p.body.matchAll(/(?<!!)\[[^\]]*\]\(([^)\s]+)\)/g)].map((m) => m[1]));
  for (const name of [p.photo, ...pictures(p).map((x) => x.name)].filter(Boolean)) links.add(photo(name).url);
  for (const url of links) {
    if (url.startsWith('/')) { if (!posts.some((o) => `/articles/${o.slug}/` === url)) { broken++; console.log(`BROKEN  no such article  ${url}`); } continue; }
    const got = await open(url), said = p.body.includes(`](${url})`) ? [...p.body.matchAll(/\[([^\]]+)\]\(([^)\s]+)\)/g)].filter((m) => m[2] === url).map((m) => m[1]) : [];
    const bad = got === 404 || got === 410 || got === 'no such site';
    if (bad) broken++;
    console.log(`${bad ? 'BROKEN' : got === 200 ? 'ok    ' : 'look  '}  ${got}  ${url}${said.length ? `   <- "${said.join('", "')}"` : ''}`);
  }
}
process.exit(broken ? 1 : 0);
