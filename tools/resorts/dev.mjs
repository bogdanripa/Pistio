// /resorts/ on this machine as at Cloudflare, with made-up live data:   node tools/resorts/dev.mjs [port]
// Build first (tools/articles/build.mjs, tools/resorts/build.mjs). ?pi= on any page sets how it goes on: day (default), night, off
// (the Pi is off, its copy is 5 hours old), old (last read days ago), none (nothing answers), new (never read yet, until
// someone looks).

import { existsSync, readFileSync, statSync } from 'node:fs';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
import worker from '../../cloudflare/worker.mjs';
import { resorts } from './list.mjs';

const site = fileURLToPath(new URL('../../site', import.meta.url)), TYPES = { html: 'text/html; charset=utf-8', css: 'text/css', js: 'text/javascript', json: 'application/json', jpg: 'image/jpeg', png: 'image/png', webp: 'image/webp', svg: 'image/svg+xml', woff2: 'font/woff2' };
const all = resorts(), read = (id, name) => JSON.parse(readFileSync(new URL(`../../live-status/resorts/${all.find((x) => x.id === id)?.board || id}/${name}`, import.meta.url), 'utf8'));
let mode = 'day';
const nowS = () => Math.floor(Date.now() / 1000);

function made(id) {
  const r = all.find((x) => x.id === id), spec = read(id, 'connector.json'), said = read(id, 'expected.json'), items = said.items || said, t = nowS() - (mode === 'off' ? 5 * 3600 : 20);
  const checkedAt = mode === 'old' ? t - 3 * 86400 : t - 240, end = nowS() + 6 * 3600;
  const list = items.map((i, n) => {
    const status = i.status === 'open' && n % 5 !== 4 ? 'open' : n % 7 === 3 ? 'hold' : 'closed', shut = status !== 'open' && mode !== 'night' && mode !== 'old';
    return { id: i.id, kind: i.kind, name: i.name, ways: spec.items[i.id] || [], was: status, status: mode === 'night' ? (i.kind === 'lift' ? 'closed' : 'unknown') : mode === 'old' ? 'unknown' : status, ...(shut ? { closedUntil: end } : {}), ...(mode === 'night' && i.kind === 'lift' ? { opens: '08:30' } : {}) };
  });
  const day = (n) => new Date(Date.now() + n * 86400e3).toISOString().slice(0, 10), at = (tempC, alt, code) => ({ tempC, alt, code, windKmh: alt > 1500 ? 38 : 6 });
  return { area: id, now: t, status: { source: spec.source, thirdParty: spec.thirdParty || null, tz: r.tz, checkedAt, updatedAt: n0(id) ? checkedAt - 900 : null, stale: mode === 'old', hours: null, items: list },
    weather: { at: t - 900, top: at(-9.4, 1799, 71), mid: at(-5, 1400, 2), base: at(-0.4, 1020, 0), days: [0, 1, 2, 3, 4, 5, 6].map((n) => ({ day: day(n), hiC: 1 - n, loC: -9 + n, code: [71, 0, 2, 3, 61, 45, 95][n], snowCm: [12, 0, 0, 47, 4, 0, 120][n], sunH: [0.4, 6, 3, 0.4, 0.4, 4, 7][n] })) },
    webcams: [{ name: 'Postăvaru peak', alt: 1799, url: 'https://example.com/a', source: 'example.com' }, { name: 'Bottom of the gondola', alt: null, url: 'https://example.com/b', source: 'example.com' }] };
}
const n0 = (id) => id !== 'ska-e057dafbfd';
const count = (l) => ({ open: l.filter((i) => i.was === 'open').length, total: l.length });
function overview() {
  const out = {};
  for (const r of all) { const a = made(r.id), k = (x) => { const l = a.status.items.filter((i) => i.kind === x); return l.length ? count(l) : null; }; out[r.id] = { mode: mode === 'old' ? 'last' : mode === 'night' ? 'night' : 'now', lifts: k('lift'), slopes: k('slope'), opens: '08:30', checkedAt: a.status.checkedAt, tz: r.tz, tempC: -5, code: 2, alt: 1400, snowCm: 0 }; }
  return { now: nowS() - (mode === 'off' ? 5 * 3600 : 20), resorts: out };
}
const answer = (path) => Response.json(path === '/api/resorts' || path === '/live/all.json' ? overview() : made(path.match(/(ska-\w+|madonna-di-campiglio)/)[1]));
globalThis.fetch = async (q) => {
  const url = new URL(q.url || q);
  if (mode === 'none' || (mode === 'off' && url.hostname === 'pistioapp.com')) throw new Error('off');
  if (url.pathname.endsWith('/searched') || url.pathname === '/api/visit') { console.log('counted', url.pathname); return Response.json({ ok: true }); }
  if (url.pathname.endsWith('/around')) { if (mode === 'off' || mode === 'none') throw new Error('off'); return Response.json({ ...made(all[0].id), status: undefined }); }
  if (url.pathname.endsWith('/look')) { console.log('a person looks', url.pathname); if (mode === 'new') mode = 'day'; }
  if (mode === 'new' && url.pathname.endsWith('/live')) return Response.json({ ...made(url.pathname.match(/(ska-\w+|madonna-di-campiglio)/)[1]), status: null });
  return url.pathname.startsWith('/api/resorts') || url.pathname.startsWith('/live/') ? answer(url.pathname) : Response.json({ error: 'not_found' }, { status: 404 });
};
const file = (path) => { const f = site + decodeURIComponent(path); return !path.includes('..') && existsSync(f) && statSync(f).isFile() ? new Response(readFileSync(f), { headers: { 'content-type': TYPES[f.split('.').at(-1)] || 'application/octet-stream' } }) : null; };
const env = { ASSETS: { fetch: async (q) => file(new URL(q.url || q).pathname) || new Response(null, { status: 404 }) } };
http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost'); if (url.searchParams.has('pi')) mode = url.searchParams.get('pi');
  const r = file(url.pathname) || (url.pathname.startsWith('/api/') ? await fetch(`https://pistioapp.com${req.url}`).catch(() => new Response(null, { status: 530 })) : await worker.fetch(new Request(`https://pistioapp.com${req.url}`, { method: req.method }), env, {}));
  res.writeHead(r.status, Object.fromEntries(r.headers)); res.end(Buffer.from(await r.arrayBuffer()));
}).listen(Number(process.argv[2]) || 8787, () => console.log('http://localhost:' + (process.argv[2] || 8787) + '/resorts/'));
