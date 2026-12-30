// Gets a photo from Wikimedia Commons for an article, with its author and licence, so nobody has to type them.
//   node tools/articles/photo.mjs "File:Name on Commons.jpg" <name> "<what the picture shows, for people who can't see it>"
//   node tools/articles/photo.mjs --find "Poiana Brasov ski"       wide photos we may use
//   node tools/articles/photo.mjs --category "Poiana Brașov"       the same from a category, and what's below it: search is often too busy
// Writes articles/photos/<name>.jpg and .json. In the article: "photo: <name>" at the top, or ![caption](<name>) on its own line.

import { mkdirSync, writeFileSync } from 'node:fs';
import { LICENCES } from './posts.mjs';

const get = (url) => fetch(url, { headers: { 'user-agent': 'article-photo-tool/1.0' }, signal: AbortSignal.timeout(30000) });
async function ask(params, width) {
  const u = new URL('https://commons.wikimedia.org/w/api.php');
  u.search = new URLSearchParams({ action: 'query', format: 'json', formatversion: '2', prop: 'imageinfo', iiprop: 'url|size|mime|extmetadata', iiurlwidth: String(width), ...params }).toString();
  // Its search is sometimes too busy for a while.
  for (let n = 1; ; n++) {
    const r = await get(u), j = r.ok ? await r.json() : { error: { info: `Commons answered ${r.status}` } };
    if (!j.error) return j.query?.pages || [];
    if (n === 3) throw new Error(j.error.info);
    await new Promise((f) => setTimeout(f, n * 5000));
  }
}
const text = (h) => (h || '').replace(/<[^>]*>/g, '').replace(/&amp;/g, '&').replace(/&[a-z#0-9]+;/g, ' ').replace(/\s+/g, ' ').trim();
// Old uploads say "No machine-readable author provided. Ana assumed (based on copyright claims).": we credit Ana.
const author = (h) => (text(h).match(/^No machine-readable author provided\. (.+?) assumed/)?.[1] || text(h)).slice(0, 80) || 'Unknown author';
/** Our name of the licence, or null when we may not use it. */
const licence = (m) => { const l = text(m?.LicenseShortName?.value).replace(/^CC-/, 'CC ').replace(/^CC0.*/, 'CC0').replace(/^public domain$/i, 'Public domain'); return LICENCES[l] ? l : null; };

const [first, second, third] = process.argv.slice(2);
if (first === '--find' || first === '--category') {
  const from = first === '--find' ? { generator: 'search', gsrsearch: `${second} filetype:bitmap`, gsrnamespace: '6', gsrlimit: '40' }
    : { generator: 'categorymembers', gcmtitle: `Category:${second}`, gcmtype: 'file|subcat', gcmlimit: '100' };
  for (const p of await ask(from, 960)) {
    if (p.title.startsWith('Category:')) { console.log(p.title); continue; }
    const i = p.imageinfo?.[0], l = licence(i?.extmetadata);
    if (i?.mime === 'image/jpeg' && l && i.width >= 1200 && i.width > i.height * 1.2) console.log(`${p.title}\n   ${l}, ${text(i.extmetadata.DateTimeOriginal?.value).slice(0, 10)}, ${text(i.extmetadata.ImageDescription?.value).slice(0, 160)}\n   ${i.thumburl}`);
  }
} else {
  if (!/^[a-z0-9]+(-[a-z0-9]+)*$/.test(second || '') || !third) throw new Error('"File:..." name-like-this "what it shows"');
  let jpg, info;
  for (const width of [1280, 960]) {
    [info] = (await ask({ titles: first }, width)).flatMap((p) => p.imageinfo || []);
    if (!info || info.mime !== 'image/jpeg') throw new Error('no such JPEG on Commons');
    if (info.width < 1200 || info.width < info.height * 1.2) throw new Error('needs a wide photo of at least 1200 pixels');
    if (!licence(info.extmetadata)) throw new Error(`we may not use that licence: ${text(info.extmetadata.LicenseShortName?.value)}`);
    const r = await get(info.thumburl);
    if (!r.ok) throw new Error(`the picture answered ${r.status}`);
    jpg = Buffer.from(await r.arrayBuffer());
    if (jpg.length < 450000) break;
  }
  const out = new URL('../../articles/photos/', import.meta.url);
  mkdirSync(out, { recursive: true });
  const about = { alt: third, by: author(info.extmetadata.Artist?.value), licence: licence(info.extmetadata), url: info.descriptionurl };
  writeFileSync(new URL(`${second}.jpg`, out), jpg);
  writeFileSync(new URL(`${second}.json`, out), `${JSON.stringify(about, null, 1)}\n`);
  console.log(about, `${Math.round(jpg.length / 1000)} KB. Look at it before you use it.`);
}
