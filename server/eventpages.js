// The web page of an event, /events/<slug>: what a shared link opens without the app. English only, like the rest of the
// site, whose stylesheet it uses.

import { dateRange, placeOf } from './eventrules.js';

const IOS_APP = 'https://apps.apple.com/app/id6848737771';

export const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
/** Ends the address of the site's scripts and styles, so that a deploy is seen at once. */
export const VERSION = String(process.env.GIT_SHA || 'dev').slice(0, 8);
const CSS = `/style.css?v=${VERSION}`;

export function html(res, status, body, { script = "'none'", form = "'none'", cache = 'no-store', connect = "'none'", more = '' } = {}) {
  res.writeHead(status, {
    'content-type': 'text/html; charset=utf-8', 'cache-control': cache, 'x-content-type-options': 'nosniff', 'referrer-policy': 'strict-origin',
    'content-security-policy': `default-src 'none'; img-src 'self' data:; font-src 'self'; style-src 'self' 'unsafe-inline'; script-src ${script}; connect-src ${connect}; form-action ${form}; frame-ancestors 'none'; base-uri 'none'${more}`,
  });
  res.end(body);
}

export const page = ({ title, description, body, head = '', late = '', style = '' }) => `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title>
<meta name="description" content="${esc(description)}">
<meta name="theme-color" content="#020B22">
<meta property="og:title" content="${esc(title)}">
<meta property="og:description" content="${esc(description)}">
${head}<link rel="icon" href="/assets/tab-2.png">
<link rel="apple-touch-icon" href="/assets/logo-2.png">
<link rel="stylesheet" href="${CSS}">
${late}<style>${style}</style>
</head>
<body>
<header class="nav"><div class="wrap"><a class="brand" href="/"><img src="/assets/logo-2.png" alt="">Pistio</a></div></header>
<main>
${body}
</main>
<footer><div class="wrap"><span>© 2026 Pistio</span><span><a href="/">Home</a><a href="/support.html">Support</a><a href="/privacy.html">Privacy</a><a href="/terms.html">Terms</a></span></div></footer>
</body>
</html>`;

const EVENT_STYLE = `.event h1{font-size:clamp(40px,8vw,80px);overflow-wrap:anywhere}.event .when{font-weight:800;font-size:20px;color:#fff}
.event .cta{margin:26px 0 0}.doc.event-doc p{white-space:pre-line;overflow-wrap:anywhere}.doc dl{display:grid;grid-template-columns:auto 1fr;gap:8px 20px;margin:0 0 26px}
.doc dt{font-weight:800;color:var(--navy)}.doc dd{margin:0;overflow-wrap:anywhere}.note{display:inline-block;background:var(--signal);color:#fff;font-weight:800;border-radius:999px;padding:8px 18px;margin:0 0 18px}
.doc img{border-radius:18px;margin:0 0 26px;width:100%}`;

/** The page behind a shared link. */
export function eventPage(e, t) {
  const d = e.data; const title = d.title.en; const year = new Date(t * 1000).getUTCFullYear();
  const dates = dateRange(d, 'en', year);
  const time = d.startTime ? `${d.startTime}${d.endTime ? `–${d.endTime}` : ''} (${d.tz.split('/').pop().replace(/_/g, ' ')} time)` : '';
  const note = e.status === 'cancelled' ? 'Cancelled' : e.ends_at <= t ? 'This event has ended' : e.status === 'postponed' ? 'Postponed, no new date yet' : d.availability === 'soldOut' ? 'Sold out' : '';
  const when = e.status === 'postponed' ? '' : [dates, time].filter(Boolean).join(', ');
  const rows = [['When', when], ['Where', placeOf(d, 'en')], ['Organizer', d.organizer], ['Price', d.free ? 'Free' : d.price]].filter(([, v]) => v);
  const cover = e.cover_version ? `/api/events/${e.slug}/cover?v=${e.cover_version}` : null;
  return page({
    title: `${title} · Pistio`, description: [when, placeOf(d, 'en')].filter(Boolean).join(' · '), style: EVENT_STYLE,
    head: cover ? `<meta property="og:image" content="https://pistioapp.com${esc(cover)}">\n` : '<meta property="og:image" content="https://pistioapp.com/assets/banner.jpg">\n',
    body: `<section class="page-hero event"><div class="stars"></div><div class="wrap">
${note ? `<div class="note">${note}</div>` : '<div class="kicker">Event</div>'}
<h1 class="display">${esc(title)}</h1>
<p class="when">${esc(when)}</p>
<p>${esc(placeOf(d, 'en'))}</p>
<div class="cta"><a class="btn btn-glow" href="pistio://events/${esc(e.slug)}">Open in Pistio</a><a class="btn btn-ghost" href="${IOS_APP}">Get Pistio for iPhone</a></div>
</div></section>
<article class="wrap doc event-doc">
${cover ? `<img src="${esc(cover)}" alt="${esc(d.coverAlt?.en)}">` : ''}
<dl>${rows.map(([k, v]) => `<dt>${k}</dt><dd>${esc(v)}</dd>`).join('')}</dl>
<p>${esc(d.description.en)}</p>
${d.url ? `<p><a href="${esc(d.url)}" rel="noopener nofollow">Event website</a> (opens the organizer’s page, outside Pistio)</p>` : ''}
${d.pin ? `<p><a href="https://www.openstreetmap.org/?mlat=${d.pin.lat}&amp;mlon=${d.pin.lon}#map=16/${d.pin.lat}/${d.pin.lon}" rel="noopener">See it on a map</a></p>` : ''}
</article>
<script src="/visit.js" defer></script>`,
  });
}

const missingPage = () => page({
  title: 'Event not found · Pistio', description: 'This event isn’t on Pistio.', style: EVENT_STYLE,
  body: '<section class="page-hero event"><div class="stars"></div><div class="wrap"><div class="kicker">Event</div><h1 class="display">Not here.</h1><p>This event isn’t on Pistio, or its link is cut off.</p><div class="cta"><a class="btn btn-glow" href="/">What is Pistio?</a></div></div></section>',
});

export function eventPageRoutes({ q, now, RAW }) {
  const routes = {
    'GET /events/:slug': async (_req, _me, { slug }, res) => {
      const e = (await q("SELECT * FROM events WHERE slug = $1 AND status IN ('published', 'postponed', 'cancelled')", [slug])).rows[0];
      html(res, e ? 200 : 404, e ? eventPage(e, now()) : missingPage(), { cache: 'no-cache', script: "'self'", connect: "'self'" });
      return RAW;
    },
    'GET /events': async (_req, _me, _p, res) => { res.writeHead(302, { location: '/' }); res.end(); return RAW; },
  };
  return { routes, open: new Set(Object.keys(routes)) };
}
