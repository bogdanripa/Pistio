// Opens finished pages in a browser, at desktop and phone width, the way a reader gets them:
//   node tools/articles/build.mjs && node tools/articles/look.mjs [--save <folder>] <slug> [<slug>...]
// Fails on pictures that don't load, text wider than the screen, errors, and leftovers in anything people can read, captions, credits
// and alt texts included. With --save: a picture of each page and all its text, to be read before it's published.

import { createServer } from 'node:http';
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { browser } from './browser.mjs';
import { leftovers, readPosts, wrongDays } from './posts.mjs';

const args = process.argv.slice(2), at = args.indexOf('--save'), folder = at >= 0 ? args.splice(at, 2)[1] : null;
const posts = readPosts(), chosen = posts.filter((p) => args.includes(p.slug));
if (chosen.length !== args.length) throw new Error('which articles?');
const site = fileURLToPath(new URL('../../site/', import.meta.url)), TYPES = { '.html': 'text/html; charset=utf-8', '.css': 'text/css', '.js': 'text/javascript', '.svg': 'image/svg+xml', '.jpg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp', '.woff2': 'font/woff2' };
const server = createServer((q, r) => {
  let file = join(site, normalize(decodeURIComponent(q.url.split('?')[0])));
  if (existsSync(file) && statSync(file).isDirectory()) file = join(file, 'index.html');
  if (!file.startsWith(site) || !existsSync(file)) { r.writeHead(404); r.end(); return; }
  r.writeHead(200, { 'content-type': TYPES[extname(file)] || 'application/octet-stream' }); r.end(readFileSync(file));
}).listen(0, '127.0.0.1');
await new Promise((f) => server.once('listening', f));
const host = `http://127.0.0.1:${server.address().port}`, wrong = [];
if (folder) mkdirSync(folder, { recursive: true });
const chrome = await browser();
try {
  // The front page and the homepage show the newest article too.
  for (const { name, url, date } of [...chosen.map((p) => ({ name: p.slug, url: `/articles/${p.slug}/`, date: p.date })), { name: 'front', url: '/articles/' }, { name: 'home', url: '/' }]) for (const width of [1280, 375, 320]) {
    const page = await chrome.newPage({ viewport: { width, height: 800 }, deviceScaleFactor: 1 }), no = (what) => wrong.push(`${name} at ${width}: ${what}`);
    page.on('pageerror', (e) => no(`error: ${e.message}`));
    page.on('response', (r) => { if (r.url().startsWith(host) && r.status() >= 400 && !r.url().includes('/api/')) no(`${r.status()} ${r.url().slice(host.length)}`); });
    await page.route((u) => u.origin !== host, (r) => r.abort());
    await page.goto(host + url);
    const seen = await page.evaluate(async () => {
      document.documentElement.style.scrollBehavior = 'auto';
      const pictures = [...document.images];
      pictures.forEach((i) => { i.loading = 'eager'; });
      await Promise.all(pictures.map((i) => i.decode().catch(() => {})));
      await document.fonts.ready;
      const main = document.querySelector('main') || document.body;
      return { broken: pictures.filter((i) => !i.naturalWidth).map((i) => i.currentSrc || i.src), wide: document.documentElement.scrollWidth, cut: [...document.querySelectorAll('.scroll')].filter((e) => e.scrollWidth > e.clientWidth + 1).map((e) => e.innerText.split('\n')[0]), text: main.innerText, alt: pictures.map((i) => i.alt).filter(Boolean),
        empty: [...main.querySelectorAll('p,li,h1,h2,h3,figcaption,a')].filter((e) => !e.textContent.trim() && !e.querySelector('img,svg')).map((e) => e.tagName) };
    });
    for (const src of seen.broken) no(`picture doesn't load: ${src.replace(host, '')}`);
    if (seen.wide > width) no(`wider than the screen (${seen.wide})`);
    if (width === 375) for (const t of seen.cut) no(`a table too wide for a phone, its last column is hidden: ${t}`);
    if (date) {
      for (const tag of seen.empty) no(`an empty ${tag}`);
      for (const line of [...seen.text.split('\n'), ...seen.alt.map((a) => `${a} `)]) for (const what of leftovers(line)) no(what);
      for (const what of wrongDays(seen.text, date)) no(what);
      if (folder && width !== 320) await page.screenshot({ path: join(folder, `${name}-${width}.png`), fullPage: true });
      if (folder && width === 1280) writeFileSync(join(folder, `${name}.txt`), `${seen.text}\n\nPICTURES SAY: ${seen.alt.join(' | ')}\n`);
    }
    await page.close();
  }
} finally { await chrome.close(); server.close(); }
if (wrong.length) { console.error([...new Set(wrong)].join('\n')); process.exit(1); }
console.log(`${chosen.length} articles look fine at 1280, 375 and 320${folder ? `. Now look at the pictures and read the text in ${folder}` : ''}`);
