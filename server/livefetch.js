// Fetches the pages a resort's connector asks for (live-status/resorts/). Connectors are written by the Claude routine from
// what it reads on the web, so nothing they ask for is trusted: https only, only the hosts their connector.json names, never
// an address inside our own network, no cookies or credentials, small answers, and we always say who we are.

import https from 'node:https';
import dns from 'node:dns';
import net from 'node:net';
import zlib from 'node:zlib';

export const LIVE_AGENT = 'Pistio-Server/1.0 (support@pistioapp.com)';
const MAX_BYTES = 3 * 1024 * 1024, TIMEOUT_MS = 20000, MAX_REDIRECTS = 3, MAX_BODY = 8192;
/** The headers a connector may set. Not user-agent: we don't pretend to be a browser. */
const HEADERS = new Set(['accept', 'accept-language', 'content-type', 'referer', 'x-requested-with']);

const inside = new net.BlockList();
for (const [a, n] of [['0.0.0.0', 8], ['10.0.0.0', 8], ['100.64.0.0', 10], ['127.0.0.0', 8], ['169.254.0.0', 16], ['172.16.0.0', 12], ['192.0.0.0', 24],
  ['192.0.2.0', 24], ['192.168.0.0', 16], ['198.18.0.0', 15], ['198.51.100.0', 24], ['203.0.113.0', 24], ['224.0.0.0', 3]]) inside.addSubnet(a, n, 'ipv4');
/** Whether an address is on the public internet. IPv6: only global unicast, without the ranges that wrap an IPv4 address. */
export function isPublic(ip) {
  if (net.isIPv4(ip)) return !inside.check(ip, 'ipv4');
  return net.isIPv6(ip) && /^[23]/.test(ip) && ip.split(':')[0].length === 4 && !/^(2002:|2001:0{0,4}:|2001:0?db8:)/i.test(ip);
}

/** dns.lookup that fails when any answer is an address of our own network; the connection uses the very answer that was checked. */
export function publicLookup(host, options, done) {
  dns.lookup(host, { ...options, all: true }, (e, list) => {
    if (e) return done(e);
    if (!list.length || !list.every((a) => isPublic(a.address))) return done(Object.assign(new Error('private address'), { code: 'EPRIVATE' }));
    return options.all ? done(null, list) : done(null, list[0].address, list[0].family);
  });
}

/** A failed fetch. [code]: network | timeout | too_large | http_<status> | not_allowed; [retryAfter]: seconds the site asked us to wait. */
export class FetchError extends Error {
  constructor(code, detail = '', retryAfter = null) { super(`${code}${detail ? `: ${detail}` : ''}`); this.code = code; this.retryAfter = retryAfter; }
}

/** The address, if a connector with these [hosts] may ask for it. */
export function allowedUrl(address, hosts) {
  let u; try { u = new URL(address); } catch { throw new FetchError('not_allowed', 'not a web address'); }
  if (u.protocol !== 'https:' || u.port || u.username || u.password || net.isIP(u.hostname.replace(/[[\]]/g, ''))) throw new FetchError('not_allowed', 'only plain https addresses');
  if (!hosts.includes(u.hostname)) throw new FetchError('not_allowed', `${u.hostname} isn't in hosts`);
  return u;
}

/** One https request: { status, headers, body (Buffer) }. */
function direct(u, { method, headers, body }) {
  return new Promise((resolve, reject) => {
    const req = https.request(u, { method, headers: { ...headers, 'accept-encoding': 'gzip, br' }, lookup: publicLookup, signal: AbortSignal.timeout(TIMEOUT_MS) }, (res) => {
      const chunks = []; let size = 0;
      res.on('data', (c) => { size += c.length; if (size > MAX_BYTES) { reject(new FetchError('too_large')); req.destroy(); } else chunks.push(c); });
      res.on('error', reject);
      res.on('end', () => {
        try {
          const raw = Buffer.concat(chunks), how = res.headers['content-encoding'], opts = { maxOutputLength: MAX_BYTES };
          resolve({ status: res.statusCode, headers: res.headers, body: how === 'gzip' ? zlib.gunzipSync(raw, opts) : how === 'br' ? zlib.brotliDecompressSync(raw, opts) : raw });
        } catch { reject(new FetchError('too_large', 'or badly compressed')); }
      });
    });
    req.on('error', reject);
    req.end(body);
  });
}

/** fetch({ url, method?, headers?, body? }, hosts) -> { url, status, type, modified, body }, modified: Last-Modified as ISO time or null. Throws a FetchError unless the answer is a 2xx. */
export function createLiveFetch({ request = direct } = {}) {
  return async function get(ask, hosts) {
    let u = allowedUrl(ask?.url, hosts);
    const method = ask.method || 'GET', body = ask.body === undefined ? undefined : String(ask.body);
    if (!['GET', 'POST'].includes(method) || (body && (method !== 'POST' || body.length > MAX_BODY))) throw new FetchError('not_allowed', 'method or body');
    const headers = { 'user-agent': LIVE_AGENT };
    for (const [k, v] of Object.entries(ask.headers || {})) {
      const name = k.toLowerCase();
      if (!HEADERS.has(name) || typeof v !== 'string' || v.length > 500 || /[\r\n]/.test(v)) throw new FetchError('not_allowed', `header ${name.slice(0, 40)}`);
      headers[name] = v;
    }
    for (let hop = 0; ; hop++) {
      const r = await request(u, { method, headers, body }).catch((e) => {
        if (e instanceof FetchError) throw e;
        throw new FetchError(e.code === 'EPRIVATE' ? 'not_allowed' : /abort|timeout/i.test(`${e.name} ${e.code}`) ? 'timeout' : 'network', String(e.code || e.message).slice(0, 80));
      });
      if (r.status >= 300 && r.status < 400 && r.headers.location) {
        if (hop >= MAX_REDIRECTS || method !== 'GET') throw new FetchError('not_allowed', 'redirects');
        u = allowedUrl(new URL(r.headers.location, u).href, hosts);
        continue;
      }
      if (r.status < 200 || r.status > 299) {
        const wait = r.headers['retry-after'];
        const seconds = !wait ? null : /^\d+$/.test(wait) ? Number(wait) : Math.ceil((Date.parse(wait) - Date.now()) / 1000);
        throw new FetchError(`http_${r.status}`, '', Number.isFinite(seconds) && seconds > 0 ? Math.min(seconds, 86400) : null);
      }
      const type = String(r.headers['content-type'] || '');
      let text;
      try { text = new TextDecoder(/charset="?([\w-]+)/i.exec(type)?.[1] || 'utf-8').decode(r.body); } catch { text = r.body.toString('utf8'); }
      const modified = Date.parse(r.headers['last-modified'] || '');
      return { url: u.href, status: r.status, type, modified: Number.isNaN(modified) ? null : new Date(modified).toISOString(), body: text };
    }
  };
}
