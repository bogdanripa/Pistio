// Runs against a real Postgres (TEST_DATABASE_URL) and a small in-process stand-in for R2's S3 API.
import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import zlib from 'node:zlib';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createStore, userPrefix } from '../backup.js';

let pool, server, base, handle, r2, r2Url;
const objects = new Map();
let r2Down = false;
let pageSize = 1000;

const verify = async (t) => ({ id: t === 'review' ? 'review:play' : `google:${t}`, name: t });

/** Lists in pages, like R2, and refuses unsigned calls. */
function fakeR2(req, res) {
  const chunks = [];
  req.on('data', (c) => chunks.push(c));
  req.on('end', () => {
    if (r2Down) { res.writeHead(500); return res.end('down'); }
    if (!/^AWS4-HMAC-SHA256 Credential=key\//.test(req.headers.authorization || '')) { res.writeHead(403); return res.end(); }
    const url = new URL(req.url, 'http://x');
    const key = decodeURIComponent(url.pathname.replace(/^\/bucket\/?/, ''));
    if (req.method === 'PUT') { objects.set(key, Buffer.concat(chunks)); return res.end(); }
    if (req.method === 'DELETE') { objects.delete(key); res.writeHead(204); return res.end(); }
    if (key) { if (!objects.has(key)) { res.writeHead(404); return res.end(); } return res.end(objects.get(key)); }
    const from = Number((url.searchParams.get('continuation-token') || 't&0').split('&')[1]);
    const keys = [...objects.keys()].filter((k) => k.startsWith(url.searchParams.get('prefix'))).sort();
    const page = keys.slice(from, from + pageSize);
    const more = from + pageSize < keys.length;
    return res.end(`<ListBucketResult><IsTruncated>${more}</IsTruncated>${more ? `<NextContinuationToken>t&amp;${from + pageSize}</NextContinuationToken>` : ''}${
      page.map((k) => `<Contents><Key>${k}</Key><Size>${objects.get(k).length}</Size></Contents>`).join('')}</ListBucketResult>`);
  });
}

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  r2 = http.createServer(fakeR2);
  await new Promise((r) => r2.listen(0, '127.0.0.1', r));
  r2Url = `http://127.0.0.1:${r2.address().port}`;
  handle = createApp({ pool, verify, env: { R2_ENDPOINT: r2Url, R2_BUCKET: 'bucket', R2_ACCESS_KEY_ID: 'key', R2_SECRET_ACCESS_KEY: 'secret' } });
  server = http.createServer(handle);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); r2.close(); await pool.end(); });
beforeEach(() => { objects.clear(); r2Down = false; pageSize = 1000; });

const signIn = async (who) => (await (await fetch(`${base}/api/session`, { method: 'POST', body: JSON.stringify({ idToken: who }) })).json()).token;
const call = async (method, path, token, body) => {
  const r = await fetch(base + path, { method, headers: { authorization: `Bearer ${token}` }, body });
  const bytes = Buffer.from(await r.arrayBuffer());
  return { status: r.status, bytes, body: r.headers.get('content-type') === 'application/json' ? JSON.parse(bytes) : null };
};
const day = (id, extra = {}) => zlib.deflateRawSync(JSON.stringify({ id, points: [{ time: 1 }], ...extra }));
const REV1 = '100-200-aaaaaaaa', REV2 = '100-300-bbbbbbbb';

test('a day goes up, is listed, and comes back byte for byte, only to its owner', async () => {
  const ana = await signIn('ana'), dan = await signIn('dan');
  const bytes = day('d1', { name: 'Călimani' });
  assert.equal((await call('PUT', `/api/backup/days/d1/${REV1}`, ana, bytes)).status, 200);
  assert.deepEqual((await call('GET', '/api/backup', ana)).body, { days: [{ id: 'd1', rev: REV1, size: bytes.length }], deleted: [] });
  assert.deepEqual((await call('GET', `/api/backup/days/d1/${REV1}`, ana)).bytes, bytes);
  assert.deepEqual((await call('GET', '/api/backup', dan)).body, { days: [], deleted: [] });
  assert.equal((await call('GET', `/api/backup/days/d1/${REV1}`, dan)).status, 404);
  assert.equal((await call('GET', '/api/backup', 'nope')).status, 401);
});

test('a longer version of a day replaces the shorter one, never the other way round', async () => {
  const ana = await signIn('ana');
  await call('PUT', `/api/backup/days/d1/${REV1}`, ana, day('d1'));
  await call('PUT', `/api/backup/days/d1/${REV2}`, ana, day('d1'));
  assert.deepEqual((await call('GET', '/api/backup', ana)).body.days.map((d) => d.rev), [REV2]);
  await call('PUT', `/api/backup/days/d1/${REV1}`, ana, day('d1'));
  assert.ok((await call('GET', '/api/backup', ana)).body.days.some((d) => d.rev === REV2));
});

test('a deleted day stays deleted, also the same track under another id, until it is uploaded again', async () => {
  const ana = await signIn('ana');
  await call('PUT', `/api/backup/days/d1/${REV1}`, ana, day('d1'));
  await call('PUT', `/api/backup/days/d2/${REV1}`, ana, day('d2'));
  await call('PUT', `/api/backup/days/d3/${REV2}`, ana, day('d3'));
  assert.equal((await call('DELETE', `/api/backup/days/d1/${REV1}`, ana)).status, 200);
  let c = (await call('GET', '/api/backup', ana)).body;
  assert.deepEqual(c.days.map((d) => d.id), ['d3']);
  assert.deepEqual(c.deleted, [{ id: 'd1', rev: REV1 }]);
  await call('PUT', `/api/backup/days/d9/${REV1}`, ana, day('d9'));
  c = (await call('GET', '/api/backup', ana)).body;
  assert.deepEqual(c.days.map((d) => d.id).sort(), ['d3', 'd9']);
  assert.deepEqual(c.deleted, []);
});

test('what is not a day is refused', async () => {
  const ana = await signIn('ana');
  assert.equal((await call('PUT', `/api/backup/days/d1/${REV1}`, ana, Buffer.from('junk'))).body.error, 'bad_day');
  assert.equal((await call('PUT', `/api/backup/days/other/${REV1}`, ana, day('d1'))).body.error, 'bad_day');
  assert.equal((await call('PUT', `/api/backup/days/d1/${REV1}`, ana, zlib.deflateRawSync('{"id":"d1","points":[]}'))).body.error, 'bad_day');
  assert.equal((await call('PUT', '/api/backup/days/d1/nonsense', ana, day('d1'))).body.error, 'bad_day');
  assert.equal((await call('PUT', `/api/backup/days/..%2F..%2Fx/${REV1}`, ana, day('d1'))).body.error, 'bad_day');
  assert.equal((await call('PUT', `/api/backup/days/d1/${REV1}`, ana, Buffer.alloc(9 * 1024 * 1024))).status, 413);
  assert.equal(objects.size, 0);
});

test('hundreds of days are listed across pages', async () => {
  const ana = await signIn('ana');
  const store = createStore({ R2_ENDPOINT: r2Url, R2_BUCKET: 'bucket', R2_ACCESS_KEY_ID: 'key', R2_SECRET_ACCESS_KEY: 'secret' });
  for (let i = 0; i < 25; i++) await store.put(`${userPrefix('google:ana')}days/d${i}/${REV1}`, Buffer.from('x'));
  pageSize = 10;
  assert.equal((await call('GET', '/api/backup', ana)).body.days.length, 25);
});

test('R2 down is a 503 and loses nothing', async () => {
  const ana = await signIn('ana');
  await call('PUT', `/api/backup/days/d1/${REV1}`, ana, day('d1'));
  r2Down = true;
  assert.equal((await call('GET', '/api/backup', ana)).status, 503);
  assert.equal((await call('PUT', `/api/backup/days/d1/${REV2}`, ana, day('d1'))).status, 503);
  r2Down = false;
  assert.deepEqual((await call('GET', '/api/backup', ana)).body.days.map((d) => d.rev), [REV1]);
});

test('deleting the account empties its folder, later if R2 was down', async () => {
  const ana = await signIn('ana'), dan = await signIn('dan');
  await call('PUT', `/api/backup/days/d1/${REV1}`, ana, day('d1'));
  await call('PUT', `/api/backup/days/d2/${REV1}`, dan, day('d2'));
  r2Down = true;
  assert.equal((await call('DELETE', '/api/me', ana)).status, 200);
  await new Promise((r) => setTimeout(r, 300));
  r2Down = false;
  // Back with the same account before the folder was emptied: nothing new goes in until it is.
  const again = await signIn('ana');
  assert.equal((await call('PUT', `/api/backup/days/d5/${REV1}`, again, day('d5'))).status, 503);
  await handle.backup.purge();
  const marks = [...objects.keys()].filter((k) => k.startsWith('db-gone/'));
  assert.deepEqual([...objects.keys()].filter((k) => !marks.includes(k)), [`${userPrefix('google:dan')}days/d2/${REV1}`]);
  // One mark, so that a restored copy of the database loses the account again: the time and the hash of its id.
  assert.equal(marks.length, 1);
  const [, at, hash] = /^db-gone\/(\d+)-([0-9a-f]{64})$/.exec(marks[0]);
  assert.ok(Math.abs(at - Date.now() / 1000) < 60);
  assert.equal(`u/${hash}/`, userPrefix('google:ana'));
  assert.equal((await pool.query('SELECT 1 FROM backup_purges')).rowCount, 0);
  assert.equal((await call('PUT', `/api/backup/days/d5/${REV1}`, again, day('d5'))).status, 200);
});

test('off without a bucket, and never for the shared reviewer account', async () => {
  const off = http.createServer(createApp({ pool, verify, env: {} }));
  await new Promise((r) => off.listen(0, '127.0.0.1', r));
  const r = await fetch(`http://127.0.0.1:${off.address().port}/api/backup`, { headers: { authorization: `Bearer ${await signIn('ana')}` } });
  assert.equal(r.status, 503);
  assert.equal((await r.json()).error, 'backup_off');
  off.close();
  assert.equal((await call('GET', '/api/backup', await signIn('review'))).status, 403);
});
