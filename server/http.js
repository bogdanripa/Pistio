// What every route file shares: answers, errors, reading what came in.

import crypto from 'node:crypto';
import zlib from 'node:zlib';

const MAX_BODY = 64 * 1024;

/** A handler that already wrote its own response. */
export const RAW = Symbol('raw');

export class HttpError extends Error {
  constructor(status, code, message) { super(message || code); this.status = status; this.code = code; }
}

export const now = () => Date.now() / 1000;
export const sha256 = (s) => crypto.createHash('sha256').update(s).digest('hex');
export const str = (v, max = 200) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : null);
export const num = (v) => (typeof v === 'number' && Number.isFinite(v) ? v : null);

export function send(res, status, body, headers = {}) {
  const data = body === undefined ? '' : JSON.stringify(body);
  res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store', ...headers });
  res.end(data);
}

/** Raw JSON text (an Overpass answer can be several MB), gzipped when the client accepts it. */
export function sendRaw(req, res, text, headers = {}) {
  const gzip = /\bgzip\b/.test(req.headers['accept-encoding'] || '');
  const data = gzip ? zlib.gzipSync(text) : Buffer.from(text);
  res.writeHead(200, { 'content-type': 'application/json', 'cache-control': 'no-store', ...(gzip ? { 'content-encoding': 'gzip' } : {}), ...headers });
  res.end(data);
}

/** The visitor's address as the edge proxy saw it. */
export function clientIp(req) {
  const xff = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim();
  return String(req.headers['cf-connecting-ip'] || '').trim() || xff || req.socket.remoteAddress || 'unknown';
}

export async function readJson(req, limit = MAX_BODY) {
  let size = 0;
  const chunks = [];
  for await (const c of req) {
    size += c.length;
    if (size > limit) throw new HttpError(413, 'too_large');
    chunks.push(c);
  }
  if (!chunks.length) return {};
  try { return JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { throw new HttpError(400, 'bad_json'); }
}
