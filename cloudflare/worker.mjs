// pistioapp.com at Cloudflare. The site's files are uploaded there (tools/site/build.sh) and Cloudflare answers with them
// by itself; only an address that isn't a file comes here: a folder (its index.html), or something the server on the Pi
// answers (/c-…, /events/…, /download/…), or a page with live parts
// (/resorts/…: resorts.mjs). /api and /.well-known don't come here at all: their routes
// (site/README.md) send them straight to the Pi.
//
// So the pages stay up when the Pi is down, and its own addresses then show a page that says so.

import { resorts } from './resorts.mjs';

const DOWN = new Set([502, 503, 504, 520, 521, 522, 523, 524, 525, 526, 530]);
const WAIT_MS = 15_000;

/** One of the site's own pages, with another status than 200. */
async function pageAs(env, url, file, status, more = {}) {
  const page = await env.ASSETS.fetch(new URL(file, url));
  return new Response(page.body, { status, headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store', ...more } });
}

export default {
  async fetch(req, env, ctx) {
    const url = new URL(req.url), path = url.pathname;
    const reads = req.method === 'GET' || req.method === 'HEAD';
    if (reads && /^\/resorts(\/|$)/.test(path)) return (await resorts(req, env, ctx, url)) || pageAs(env, url, '/404.html', 404);
    if (reads && path.endsWith('/')) {
      const page = await env.ASSETS.fetch(new Request(new URL(`${path}index.html`, url), req));
      if (page.status !== 404) return page;
    }

    // To the Pi, as it came. A redirect is for the visitor, not for us.
    let answer = null;
    try {
      answer = await fetch(new Request(req, { redirect: 'manual', ...(reads ? { signal: AbortSignal.timeout(WAIT_MS) } : {}) }));
    } catch (e) { console.error('the Pi did not answer', path, e.message); }

    if (!answer || DOWN.has(answer.status)) {
      // A campaign's link still opens the homepage; only its click isn't counted.
      if (reads && /^\/c-[^/]+\/?$/.test(path)) return new Response(null, { status: 302, headers: { location: `/${url.search}`, 'cache-control': 'no-store' } });
      return pageAs(env, url, '/503.html', 503, { 'retry-after': '300' });
    }
    // The server's 404 is JSON, for the apps; people get the page.
    if (reads && answer.status === 404 && (answer.headers.get('content-type') || '').startsWith('application/json')) return pageAs(env, url, '/404.html', 404);
    return answer;
  },
};
