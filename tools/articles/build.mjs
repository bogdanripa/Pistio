// Makes the articles' pages from articles/posts, at deploy (.github/workflows/deploy.yml):   node tools/articles/build.mjs
//   site/articles/                 the front page, one page per category, one folder per article, feed.xml
//   site/sitemap.xml, llms.txt     where search engines and AI assistants find them
//   the homepage's #articles       the three newest
// Everything is plain HTML that reads without JavaScript. Nothing here is committed (site/.gitignore).

import { execFileSync } from 'node:child_process';
import { copyFileSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { basename } from 'node:path';
import { fileURLToPath } from 'node:url';
import { KINDS, LICENCES, SCREENS, maps, photo, pictures, problems, readPosts, section } from './posts.mjs';

const site = new URL('../../site/', import.meta.url);
export const HOST = 'https://pistioapp.com';
const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const nice = (day) => new Date(`${day}T12:00:00Z`).toLocaleDateString('en-GB', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });
const country = (code) => new Intl.DisplayNames(['en'], { type: 'region' }).of(code);
const urlOf = (p) => `/articles/${p.slug}/`;
const COLOUR = { green: '#1E9E4A', blue: '#1450e0', red: '#d3281f', black: '#05070d', unrated: '#5A6788' };
const cap = (s) => s[0].toUpperCase() + s.slice(1);

// ---------- text ----------
/** The little Markdown the articles use: headings, lists, tables, bold, links. Everything else is text. */
const inline = (s) => esc(s).replace(/\*\*(.+?)\*\*/g, '<b>$1</b>').replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, '<a href="$2">$1</a>');
const plain = (s) => s.replace(/\*\*(.+?)\*\*/g, '$1').replace(/\[([^\]]+)\]\([^)\s]+\)/g, '$1');
function html(text, tables = {}) {
  return text.trim().split(/\n{2,}/).map((block) => {
    const lines = block.split('\n');
    if (tables[block]) return tables[block];
    const pic = block.match(/^!\[([^\]]*)\]\(([^)]*)\)$/);
    if (pic) return figure(photo(pic[2]), pic[1]);
    const h = block.match(/^(#{2,3}) (.+)$/);
    if (h) return `<h${h[1].length}>${inline(h[2])}</h${h[1].length}>`;
    for (const [tag, mark] of [['ul', /^- /], ['ol', /^\d+\. /]]) if (lines.every((l) => mark.test(l))) return `<${tag}>${lines.map((l) => `<li>${inline(l.replace(mark, ''))}</li>`).join('')}</${tag}>`;
    if (lines.length > 2 && lines.every((l) => /^\|.*\|$/.test(l))) {
      const cells = (l) => l.slice(1, -1).split('|').map((c) => inline(c.trim()));
      return table(cells(lines[0]), lines.slice(2).map(cells));
    }
    return `<p>${inline(lines.join(' '))}</p>`;
  }).join('\n  ');
}
/** A photo with its caption, who took it and the licence. */
const figure = (f, caption, first) => `<figure class="${first ? 'story-cover' : 'story-map'}"><img src="/articles/photos/${f.name}.jpg" width="1280" height="720"${first ? '' : ' loading="lazy"'} alt="${esc(f.alt)}"><figcaption>${esc(caption)}. <span>Photo: <a href="${esc(f.url)}">${esc(f.by)}</a>, <a href="${LICENCES[f.licence]}">${esc(f.licence)}</a></span></figcaption></figure>`;
const table = (head, rows) => `<div class="scroll"><table><thead><tr>${head.map((c) => `<th>${c}</th>`).join('')}</tr></thead><tbody>${rows.map((r) => `<tr>${r.map((c) => `<td>${c}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;

// ---------- the tables made from our own numbers ----------
const dot = (c) => `<span class="dot" style="background:${COLOUR[c] || COLOUR.unrated}"></span>`;
const OSM = 'Map data © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>';
const note = (d) => `<p class="updated">From Pistio’s map, ${nice(d.at)}. ${OSM}.</p>`;
function tablesOf(p) {
  const d = p.data;
  if (p.kind === 'area') {
    const km = Object.entries(d.slopeKm).sort((x, y) => Object.keys(COLOUR).indexOf(x[0]) - Object.keys(COLOUR).indexOf(y[0])), all = km.reduce((s, [, v]) => s + v, 0);
    // The totals are the resort's own (the article's fields); our map only says how the colours share them.
    const rows = [['Slopes', `<b>${esc(p.km)} km</b>`], ...km.filter(([c, v]) => c !== 'unrated' && v / all >= 0.01).map(([c, v]) => [`${dot(c)}${cap(c)}`, `${Math.round((v / all) * 100)}%`]),
      ['Lifts', `<b>${esc(p.lifts)}</b>`], ['Lowest and highest point', `${esc(p.heights)}&nbsp;m`]];
    return { '{{facts}}': `${table(['In numbers', ''], rows)}\n  <p class="updated">From ${inline(p.numbers)} and Pistio’s map. ${OSM}.</p>`,
      '{{longest}}': table(['Longest slopes', 'Length', 'Drop'], d.longest.map((s) => [`${dot(s.colour)}${esc(s.name)}`, `${s.km}&nbsp;km`, s.drop > 0 ? `${s.drop}&nbsp;m` : ''])) };
  }
  if (p.kind === 'longest') return { '{{longest}}': `${table(['', 'Slope', 'Length', 'Drop'], d.slopes.map((s, i) => [i + 1, `${dot(s.colour)}<b>${esc(s.name)}</b><br>${esc(s.area)}, ${country(s.country)}`, `${s.km}&nbsp;km`, s.drop > 0 ? `${s.drop}&nbsp;m` : '']))}\n  ${note(d)}` };
  if (p.kind === 'weekend') {
    const short = (day) => new Date(`${day}T12:00:00Z`).toLocaleDateString('en-GB', { weekday: 'short', day: 'numeric', timeZone: 'UTC' });
    const of = (x) => [`<b>${x.sunH} h sun</b>`, `${x.minC === x.maxC ? '' : `${x.minC} to `}${x.maxC} °C`, x.snowCm && `${x.snowCm} cm snow`, x.rainMm && !x.snowCm && 'rain', x.gustKmh > 45 && `gusts ${x.gustKmh} km/h`].filter(Boolean).join('<br>');
    return { '{{forecast}}': `${d.regions.map((r) => `<h3>Around ${esc(r.around)}</h3>\n  ${table(['Ski area', ...d.days.map(short)], r.areas.slice(0, 5).map((a) => [`<b>${esc(a.name)}</b>`, ...a.days.map(of)]))}`).join('\n  ')}
  <p class="updated">Forecast of ${nice(d.at)} for 9:00 to 16:00, halfway up each ski area. Weather data by <a href="https://open-meteo.com/">Open-Meteo.com</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a>), averaged and sorted by us.</p>` };
  }
  return {};
}

// ---------- pictures ----------
/** The drawing the article names. */
const cover = (p) => readFileSync(new URL(p.kind === 'weekend' ? 'covers/sun.svg' : p.kind === 'longest' ? 'covers/slopes.svg' : `covers/${p.cover || 'slopes'}.svg`, import.meta.url), 'utf8');
/** Link previews want a bitmap. Without the converter (on a laptop) they get the site's banner. */
function bitmap(svg, png) {
  try { execFileSync('rsvg-convert', ['-w', '1200', '-h', '630', '-o', fileURLToPath(png), fileURLToPath(svg)]); return true; } catch (e) { if (process.env.CI) throw e; return false; }
}

// ---------- pages ----------
const NAV = `<header class="nav">
  <div class="wrap">
    <a class="brand" href="/"><img src="/assets/logo-2.png" alt="">pistio</a>
    <nav><a class="hide-xs" href="/">Home</a><a href="/resorts/">Resorts</a><a class="hide-s" href="/articles/">Articles</a><a class="nav-get" href="/#download">Get the app</a></nav>
  </div>
</header>`;
const FOOT = `<footer>
  <div class="wrap">
    <span>© 2026 Pistio. Map data © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a> (ODbL).</span>
    <span><a href="/resorts/">Resorts</a><a href="/articles/">Articles</a><a href="/articles/feed.xml">RSS</a><a href="/partners/">Partners</a><a href="/changelog.html">What's new</a><a href="/support.html">Support</a><a href="/privacy.html">Privacy</a><a href="/terms.html">Terms</a></span>
  </div>
</footer>
<script src="/visit.js" defer></script>`;
/** [head]: more for the page's head. */
export const page = ({ title, description, at, image, ld, type = 'website', body, head = '' }) => `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)} · Pistio</title>
<meta name="description" content="${esc(description)}">
<meta name="theme-color" content="#020B22">
<link rel="canonical" href="${HOST}${at}">
<link rel="alternate" type="application/rss+xml" title="Pistio articles" href="/articles/feed.xml">
<meta property="og:type" content="${type}">
<meta property="og:title" content="${esc(title)}">
<meta property="og:description" content="${esc(description)}">
<meta property="og:url" content="${HOST}${at}">
<meta property="og:image" content="${HOST}${image}">
<meta name="twitter:card" content="summary_large_image">
<link rel="icon" href="/assets/tab-2.png">
<link rel="stylesheet" href="/style.css">${head && `\n${head}`}
<script type="application/ld+json">${JSON.stringify(ld).replace(/</g, '\\u003c')}</script>
</head>
<body>
${NAV}

<main>
${body}
</main>

${FOOT}
</body>
</html>
`;
const picture = (p) => (p.photo ? `/articles/photos/${p.photo}.jpg` : `${urlOf(p)}cover.svg`);
const card = (p, level = 'h3') => `<a class="story" href="${urlOf(p)}"><img src="${picture(p)}" width="1200" height="630" loading="lazy" alt=""><div><small>${esc(KINDS[p.kind].group)} · <time datetime="${p.date}">${nice(p.date)}</time></small><${level}>${esc(p.title)}</${level}><p>${esc(p.description)}</p></div></a>`;
const minutes = (p) => Math.max(1, Math.round(p.body.split(/\s+/).length / 220));
const publisher = { '@type': 'Organization', name: 'Pistio', url: `${HOST}/`, logo: { '@type': 'ImageObject', url: `${HOST}/assets/logo-2.png` } };

function article(p, posts, image) {
  const at = urlOf(p), k = KINDS[p.kind], tables = tablesOf(p), qa = section(p, 'Questions').split(/^### /m).slice(1).map((q) => { const i = q.indexOf('\n'); return [q.slice(0, i).trim(), q.slice(i).trim()]; });
  const article = { '@type': ['news', 'gear', 'weekend'].includes(p.kind) ? 'NewsArticle' : 'Article', headline: p.title, description: p.description, image: [image, ...pictures(p).map((x) => `/articles/photos/${x.name}.jpg`)].map((x) => HOST + x), datePublished: p.date, dateModified: p.updated || p.date,
    author: publisher, publisher, mainEntityOfPage: `${HOST}${at}`, articleSection: k.group, inLanguage: 'en', ...(p.kind === 'area' ? { about: { '@type': 'SkiResort', name: p.data.name, address: { '@type': 'PostalAddress', addressCountry: p.data.country } } } : {}) };
  const ld = { '@context': 'https://schema.org', '@graph': [article,
    { '@type': 'FAQPage', mainEntity: qa.map(([q, a]) => ({ '@type': 'Question', name: q, acceptedAnswer: { '@type': 'Answer', text: plain(a.replace(/\n+/g, ' ')) } })) },
    { '@type': 'BreadcrumbList', itemListElement: [['Articles', '/articles/'], [k.group, `/articles/${k.at}/`], [p.title, at]].map(([name, item], i) => ({ '@type': 'ListItem', position: i + 1, name, item: `${HOST}${item}` })) }] };
  const near = [...posts.filter((o) => o !== p && o.kind === p.kind), ...posts.filter((o) => o !== p && o.kind !== p.kind)].slice(0, 2);
  const cover = p.photo ? figure(photo(p.photo), p.caption, true) : '<figure class="story-cover"><img src="cover.svg" width="1200" height="630" alt=""></figure>';
  // Phones get their own map, with names big enough to read (picture.mjs).
  const map = `/articles/maps/${p.slug}`, second = p.kind === 'area' ? `<figure class="story-map ski-map"><picture><source media="(max-width:620px)" srcset="${map}-tall.jpg" width="750" height="880"><img src="${map}-wide.jpg" width="1520" height="880" alt="Map of ${esc(p.data.name)}: slopes in their colours, lifts, villages and roads"></picture><figcaption>The slopes and lifts of ${esc(p.data.name)}. <span>${OSM}. Relief: <a href="/terms.html">Terrain Tiles</a></span></figcaption></figure>\n  ` : '';
  // "With Pistio" stands apart, with a picture of the app.
  const own = section(p, 'With Pistio');
  const app = `<aside class="story-app"><div><h2>With Pistio</h2>${html(own)}</div><img src="/assets/app-${p.screen}.webp" width="660" height="1434" loading="lazy" alt="${esc(SCREENS[p.screen])}"></aside>`;
  // The answer stands out, then the rest as written.
  const cut = p.body.search(/^(## |\{\{)/m), answer = p.body.slice(0, cut), rest = p.body.slice(cut), [upTo, after] = rest.split(`## With Pistio\n`), next = after.search(/^## /m);
  return page({ title: p.title, description: p.description, at, image, ld, type: 'article', body: `<article>
<header class="page-hero story-hero">
  <div class="stars"></div>
  <div class="wrap" style="position:relative">
    <a class="kicker" href="/articles/${k.at}/">${esc(k.group)}</a>
    <h1 class="display">${esc(p.title)}</h1>
    <p>By Pistio · <time datetime="${p.date}">${nice(p.date)}</time>${p.updated ? `, updated <time datetime="${esc(p.updated)}">${nice(p.updated)}</time>` : ''} · ${minutes(p)} min read${p.kind === 'story' ? ' · A made-up story' : ''}</p>
  </div>
</header>
<div class="doc story-doc">
  ${cover}
  <div class="${p.kind === 'story' ? 'story-first' : 'answer'}">${html(answer)}</div>
  ${second}${html(upTo, tables)}
  ${app}
  ${html(after.slice(next), tables)}
</div>
</article>

<section class="story-get">
  <div class="wrap">
    <h2 class="display">Take Pistio <span class="glow-text">up with you</span></h2>
    <p>Friends on the map, directions in your ear, your ski day recorded. Free on iPhone and Android.</p>
    <div class="cta"><a class="btn btn-glow" href="https://apps.apple.com/app/pistio/id6848737771">App Store</a><a class="btn btn-glow" href="https://play.google.com/store/apps/details?id=app.pistio.android">Google Play</a></div>
  </div>
</section>
${near.length ? `
<section class="more-stories">
  <div class="wrap">
    <h2 class="display section-title">Next chair up</h2>
    <div class="stories">${near.map((o) => card(o)).join('\n')}</div>
  </div>
</section>` : ''}` });
}

const chips = (kinds, on) => `<nav class="chips" aria-label="Categories"><a href="/articles/"${on ? '' : ' aria-current="page"'}>All</a>${kinds.map(([id, k]) => `<a href="/articles/${k.at}/"${on === id ? ' aria-current="page"' : ''}>${esc(k.group)}</a>`).join('')}</nav>`;
const top = (title, text) => `<section class="page-hero">
  <div class="stars"></div>
  <div class="wrap" style="position:relative">
    <h1 class="display">${title}</h1>
    <p>${esc(text)}</p>
  </div>
  <svg class="ridge" viewBox="0 0 1440 90" preserveAspectRatio="none" aria-hidden="true"><path d="M0 90 L0 60 L160 30 L300 55 L470 12 L620 50 L780 22 L940 58 L1100 18 L1260 52 L1440 34 L1440 90 Z" fill="#F3F6FB"/></svg>
</section>`;
const listLd = (name, at, posts) => ({ '@context': 'https://schema.org', '@type': 'CollectionPage', name, url: `${HOST}${at}`, publisher, mainEntity: { '@type': 'ItemList', itemListElement: posts.slice(0, 50).map((p, i) => ({ '@type': 'ListItem', position: i + 1, url: `${HOST}${urlOf(p)}`, name: p.title })) } });

export function build() {
  const posts = readPosts(), wrong = posts.flatMap((p) => problems(p));
  if (wrong.length) throw new Error(wrong.join('\n'));
  const out = new URL('articles/', site), write = (path, text) => { mkdirSync(new URL('./', new URL(path, out)), { recursive: true }); writeFileSync(new URL(path, out), text); };
  rmSync(out, { recursive: true, force: true });
  const images = new Map();
  for (const p of posts) {
    write(`${p.slug}/cover.svg`, cover(p));
    for (const name of [p.photo, ...pictures(p).map((x) => x.name)].filter(Boolean)) { mkdirSync(new URL('photos/', out), { recursive: true }); copyFileSync(photo(name).file, new URL(`photos/${name}.jpg`, out)); }
    if (p.kind === 'area') { mkdirSync(new URL('maps/', out), { recursive: true }); for (const f of maps(p.slug)) copyFileSync(f, new URL(`maps/${basename(fileURLToPath(f))}`, out)); }
    images.set(p, p.photo ? picture(p) : bitmap(new URL(`${p.slug}/cover.svg`, out), new URL(`${p.slug}/cover.png`, out)) ? `${urlOf(p)}cover.png` : '/assets/banner.jpg');
  }
  for (const p of posts) write(`${p.slug}/index.html`, article(p, posts, images.get(p)));

  // Only categories with something in them.
  const kinds = Object.entries(KINDS).filter(([id]) => posts.some((p) => p.kind === id));
  const [lead, ...others] = posts, latest = others.slice(0, 6);
  write('index.html', page({ title: 'Articles: ski areas, races, snow and friends', description: 'Ski areas in numbers, where to ski this weekend, races and parties, equipment news and tips for skiing with friends. A new article every day.', at: '/articles/', image: images.get(lead), ld: listLd('Pistio articles', '/articles/', posts), body: `${top('Fresh <span class="glow-text">tracks</span>', 'Ski areas, races, parties, snow and skiing with friends. A new article every day.')}
<section class="story-list">
  <div class="wrap">
    ${chips(kinds, null)}
    <div class="stories lead">${[lead, ...latest].map((p) => card(p, 'h2')).join('\n')}</div>
    ${kinds.map(([id, k]) => { const of = posts.filter((p) => p.kind === id && p !== lead && !latest.includes(p)).slice(0, 4); return of.length ? `<h2 class="display story-group"><a href="/articles/${k.at}/">${esc(k.group)}</a></h2>\n    <div class="stories">${of.map((p) => card(p)).join('\n')}</div>` : ''; }).join('\n    ')}
  </div>
</section>` }));
  for (const [id, k] of kinds) {
    const of = posts.filter((p) => p.kind === id);
    write(`${k.at}/index.html`, page({ title: `${k.group}: articles`, description: k.about, at: `/articles/${k.at}/`, image: images.get(of[0]), ld: listLd(k.group, `/articles/${k.at}/`, of), body: `${top(`<span class="glow-text">${esc(k.group)}</span>`, k.about)}
<section class="story-list">
  <div class="wrap">
    ${chips(kinds, id)}
    <div class="stories">${of.map((p) => card(p, 'h2')).join('\n')}</div>
  </div>
</section>` }));
  }
  write('feed.xml', `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:atom="http://www.w3.org/2005/Atom"><channel><title>Pistio articles</title><link>${HOST}/articles/</link><description>Ski areas, races, snow and skiing with friends.</description><language>en</language><atom:link href="${HOST}/articles/feed.xml" rel="self" type="application/rss+xml"/>
${posts.slice(0, 40).map((p) => `<item><title>${esc(p.title)}</title><link>${HOST}${urlOf(p)}</link><guid>${HOST}${urlOf(p)}</guid><pubDate>${new Date(`${p.date}T06:00:00Z`).toUTCString()}</pubDate><category>${esc(KINDS[p.kind].group)}</category><description>${esc(p.description)}</description></item>`).join('\n')}
</channel></rss>\n`);
  const pages = ['/', '/articles/', ...kinds.map(([, k]) => `/articles/${k.at}/`), '/changelog.html', '/partners/', '/support.html', '/privacy.html', '/terms.html'];
  writeFileSync(new URL('sitemap.xml', site), `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n${pages.map((u) => `<url><loc>${HOST}${u}</loc></url>`).join('\n')}\n${posts.map((p) => `<url><loc>${HOST}${urlOf(p)}</loc><lastmod>${p.updated || p.date}</lastmod></url>`).join('\n')}\n</urlset>\n`);
  writeFileSync(new URL('llms.txt', site), `# Pistio

> Pistio is a free ski and snowboard app for iPhone, Android, Apple Watch and Wear OS. It does three things first. It shows your friends live on the piste map when you're at the same ski area. It gives spoken, turn-by-turn directions to any slope, lift, hut or friend, on a route that fits the skier's level and the slope colours they want to avoid (beginners are kept off black slopes, snowboarders can turn off flat greens), and at the ski areas with live status it avoids closed slopes and lifts. And it finds the meeting point a whole group can reach soonest, with a separate route and arrival time for each person. It also records your ski day. The map and directions work without signal.

- [Home](${HOST}/)
- [Support and questions](${HOST}/support.html)
- [App Store](https://apps.apple.com/app/pistio/id6848737771)
- [Google Play](https://play.google.com/store/apps/details?id=app.pistio.android)

${kinds.map(([id, k]) => `## ${k.group}\n\n${posts.filter((p) => p.kind === id).map((p) => `- [${p.title}](${HOST}${urlOf(p)}): ${p.description}`).join('\n')}`).join('\n\n')}
`);
  // The homepage has a marked place for the newest three.
  const home = new URL('index.html', site), before = readFileSync(home, 'utf8');
  const after = before.replace(/(<!-- newest articles -->)[\s\S]*?(<!-- \/newest articles -->)/, (_, a, b) => `${a}${posts.slice(0, 3).map((p) => card(p)).join('\n')}${b}`);
  if (!after.includes(urlOf(lead))) throw new Error('site/index.html lost its place for the newest articles');
  writeFileSync(home, after);
  return posts.length;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) console.log(`${build()} articles built`);
