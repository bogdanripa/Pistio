// Ski-day backup: every finished day of a signed-in skier, one object per day in a private Cloudflare R2 bucket.
// Postgres keeps none of it. The phone decides what to send and fetch (shared DayBackup.kt); this file only
// checks, stores and lists.
//
//   u/<sha256 of the user id>/days/<day id>/<rev>       the day as raw-deflated JSON (what the phone's Logbook holds)
//   u/<sha256 of the user id>/deleted/<day id>/<rev>    an empty marker: this day was deleted, don't bring it back
//
// rev is "<start minute>-<end minute>-<hash>" of the track: the same track has the same rev on every phone, and a day
// that went on after a restart gets a new one.

import zlib from 'node:zlib';
import crypto from 'node:crypto';
import { promisify } from 'node:util';
import { AwsClient } from 'aws4fetch';
import { goneKey } from './dbbackup.js';
import { isReview } from './rideshare.js';
import { createRateLimiter } from './testflight.js';

const inflate = promisify(zlib.inflateRaw);

/** Deflated and inflated size of one day. 14 h of one fix a second is about 1 MB deflated, 8 MB of JSON. */
const MAX_DAY = 8 * 1024 * 1024;
const MAX_DAY_JSON = 64 * 1024 * 1024;
const ID = /^[A-Za-z0-9-]{1,64}$/;
const REV = /^\d{1,10}-\d{1,10}-[0-9a-f]{8}$/;

/** Accounts deleted while R2 didn't answer: their folder is still to be emptied (a hash, no user id). */
export const BACKUP_SCHEMA = `
CREATE TABLE IF NOT EXISTS backup_purges (
  prefix text PRIMARY KEY,
  asked_at timestamptz NOT NULL DEFAULT now()
);
`;

export const userPrefix = (userId) => `u/${crypto.createHash('sha256').update(userId).digest('hex')}/`;

const unxml = (s) => s.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&');
const tag = (xml, name) => { const m = new RegExp(`<${name}>([^<]*)</${name}>`).exec(xml); return m ? unxml(m[1]) : null; };

/** The few S3 calls we need, or null when the bucket isn't configured. Every failure throws. */
export function createStore(env, fetchImpl = fetch) {
  const { R2_ENDPOINT, R2_BUCKET, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY } = env;
  if (!R2_ENDPOINT || !R2_BUCKET || !R2_ACCESS_KEY_ID || !R2_SECRET_ACCESS_KEY) return null;
  const aws = new AwsClient({ accessKeyId: R2_ACCESS_KEY_ID, secretAccessKey: R2_SECRET_ACCESS_KEY, service: 's3', region: 'auto' });
  const root = `${R2_ENDPOINT.replace(/\/+$/, '')}/${R2_BUCKET}`;
  const call = async (method, path, body, ok = [], headers = {}) => {
    const signed = await aws.sign(`${root}${path}`, { method, body, headers });
    const r = await fetchImpl(signed, { signal: AbortSignal.timeout(30_000) });
    if (!r.ok && !ok.includes(r.status)) {
      await r.arrayBuffer().catch(() => {});
      throw new Error(`r2 ${method} ${r.status}`);
    }
    return r;
  };
  return {
    /** [headers]: content type and encoding to serve the object with, for a public bucket. */
    async put(key, bytes, headers) { await (await call('PUT', `/${key}`, bytes, [], headers)).arrayBuffer(); },
    async get(key) {
      const r = await call('GET', `/${key}`, undefined, [404]);
      const bytes = Buffer.from(await r.arrayBuffer());
      return r.status === 404 ? null : bytes;
    },
    async del(key) { await (await call('DELETE', `/${key}`, undefined, [404])).arrayBuffer(); },
    async list(prefix) {
      const out = [];
      let token = null;
      do {
        const qs = new URLSearchParams({ 'list-type': '2', prefix, ...(token ? { 'continuation-token': token } : {}) });
        const xml = await (await call('GET', `?${qs}`)).text();
        for (const m of xml.matchAll(/<Contents>([\s\S]*?)<\/Contents>/g)) out.push({ key: tag(m[1], 'Key'), size: Number(tag(m[1], 'Size')) || 0 });
        token = tag(xml, 'IsTruncated') === 'true' ? tag(xml, 'NextContinuationToken') : null;
      } while (token);
      return out;
    },
  };
}

const minutes = (rev) => { const [a, b] = rev.split('-').map(Number); return b - a; };

export function backupRoutes({ q, onRecording, HttpError, env, raw, store = createStore(env), limit = createRateLimiter({ max: 3000, windowMs: 3600 * 1000 }) }) {
  // Counts and codes only: no user id, no day id, no place.
  const log = (event, data) => console.log(JSON.stringify({ category: 'backup', event, ...data }));

  function open(me, params) {
    if (!store) throw new HttpError(503, 'backup_off');
    // Every store reviewer shares one account.
    if (isReview(me)) throw new HttpError(403, 'review_account');
    if (!limit(me)) throw new HttpError(429, 'slow_down');
    if (params && !(ID.test(params.id) && REV.test(params.rev))) throw new HttpError(400, 'bad_day');
    return userPrefix(me);
  }

  /** R2 down or refusing is a 503: the phone keeps everything and tries again later. */
  async function r2(event, work) {
    const started = Date.now();
    try { return await work(); } catch (e) {
      if (e instanceof HttpError) throw e;
      console.error('backup', event, e.message);
      log('failed', { op: event, ms: Date.now() - started });
      throw new HttpError(503, 'backup_unavailable');
    }
  }

  async function contents(prefix) {
    const days = [], deleted = [];
    for (const { key, size } of await store.list(prefix)) {
      const [kind, id, rev] = key.slice(prefix.length).split('/');
      if (!ID.test(id || '') || !REV.test(rev || '')) continue;
      if (kind === 'days') days.push({ id, rev, size });
      else if (kind === 'deleted') deleted.push({ id, rev });
    }
    return { days, deleted };
  }

  async function purge(prefix) {
    const all = await store.list(prefix);
    for (const { key } of all) await store.del(key);
    return all.length;
  }

  return {
    routes: {
      /** What is backed up and what was deleted: { days: [{ id, rev, size }], deleted: [{ id, rev }] }. */
      'GET /api/backup': async (_req, me) => {
        const prefix = open(me);
        return r2('list', async () => {
          const started = Date.now();
          const c = await contents(prefix);
          log('listed', { days: c.days.length, deleted: c.deleted.length, ms: Date.now() - started });
          return c;
        });
      },

      /** One day, raw-deflated JSON. Replaces shorter versions of the day and lifts an earlier deletion of it. */
      'PUT /api/backup/days/:id/:rev': async (req, me, params) => {
        const prefix = open(me, params);
        const { id, rev } = params;
        const chunks = [];
        let size = 0;
        for await (const c of req) {
          size += c.length;
          // Read to the end even when it's too big: cutting it off would break the connection the answer goes on.
          if (size <= MAX_DAY) chunks.push(c); else chunks.length = 0;
        }
        if (size > MAX_DAY) throw new HttpError(413, 'too_large');
        const bytes = Buffer.concat(chunks);
        let day;
        try { day = JSON.parse((await inflate(bytes, { maxOutputLength: MAX_DAY_JSON })).toString('utf8')); } catch { throw new HttpError(400, 'bad_day'); }
        if (day?.id !== id || !Array.isArray(day.points) || !day.points.length) throw new HttpError(400, 'bad_day');
        // Deleted the account and came back before the old folder was emptied: that first, or it would take this day too.
        if ((await q('SELECT 1 FROM backup_purges WHERE prefix = $1', [prefix])).rowCount) throw new HttpError(503, 'backup_unavailable');
        return r2('put', async () => {
          await store.put(`${prefix}days/${id}/${rev}`, bytes);
          // Only once the new one is stored.
          for (const { key } of await store.list(`${prefix}days/${id}/`)) {
            const old = key.split('/').pop();
            if (old !== rev && REV.test(old) && minutes(old) <= minutes(rev)) await store.del(key);
          }
          for (const { key } of await store.list(`${prefix}deleted/`)) {
            const [gone, goneRev] = key.slice(`${prefix}deleted/`.length).split('/');
            if (gone === id || goneRev === rev) await store.del(key);
          }
          log('stored', { bytes: size });
          // Older releases promised restoration only. Never inspect those backups for badges.
          if (onRecording && req.headers['x-pistio-badges'] === '1') await onRecording(me, day);
          return { ok: true };
        });
      },

      'GET /api/backup/days/:id/:rev': async (_req, me, params, res) => {
        const prefix = open(me, params);
        const bytes = await r2('get', () => store.get(`${prefix}days/${params.id}/${params.rev}`));
        if (!bytes) throw new HttpError(404, 'no_day');
        log('fetched', { bytes: bytes.length });
        res.writeHead(200, { 'content-type': 'application/octet-stream', 'cache-control': 'no-store', 'content-length': bytes.length });
        res.end(bytes);
        return raw;
      },

      /** I deleted this day: gone from the backup (the same track under another id too), and it stays deleted. */
      'DELETE /api/backup/days/:id/:rev': async (_req, me, params) => {
        const prefix = open(me, params);
        const { id, rev } = params;
        return r2('delete', async () => {
          await store.put(`${prefix}deleted/${id}/${rev}`, Buffer.alloc(0));
          let n = 0;
          for (const d of (await contents(prefix)).days) {
            if (d.id === id || d.rev === rev) { await store.del(`${prefix}days/${d.id}/${d.rev}`); n++; }
          }
          log('deleted', { days: n });
          return { ok: true };
        });
      },
    },

    /** The account is being deleted: remember its folder first, so the backups go even if R2 is down right now. */
    async forget(me) {
      await q('INSERT INTO backup_purges (prefix) VALUES ($1) ON CONFLICT (prefix) DO UPDATE SET asked_at = now()', [userPrefix(me)]);
    },

    /** Empties the folders of deleted accounts. Run after a deletion and once a day. */
    async purge() {
      if (!store) return;
      for (const { prefix, asked_at: asked } of (await q('SELECT prefix, asked_at::text AS asked_at FROM backup_purges')).rows) {
        try {
          // The database's nightly copies still have the account: a mark, so that it's deleted again if one is ever restored.
          await store.put(goneKey(Date.parse(asked) / 1000, prefix.slice(2, -1)), Buffer.alloc(0));
          const n = await purge(prefix);
          await q('DELETE FROM backup_purges WHERE prefix = $1 AND asked_at = $2::timestamptz', [prefix, asked]);
          log('purged', { objects: n });
        } catch (e) { console.error('backup purge', e.message); log('failed', { op: 'purge' }); }
      }
    },
  };
}
