// Deploys without dropped requests: draining on SIGTERM, and a cold start that answers the store
// reviewer's first sign-in. The last test runs the real server against Postgres (TEST_DATABASE_URL).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import pg from 'pg';
import { serve } from '../lifecycle.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const quiet = { log() {}, error() {} };

/** One request on its own connection (no agent pooling): { status, headers, body } or { error }. */
function get(port, p, { agent = false } = {}) {
  return new Promise((resolve) => {
    const req = http.get({ host: '127.0.0.1', port, path: p, agent }, (res) => {
      let body = '';
      res.on('data', (c) => { body += c; });
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body }));
    });
    req.on('error', (error) => resolve({ error }));
  });
}

test('SIGTERM drains: requests in flight finish, health turns 503, then the listener and the pool close', async () => {
  let release;
  const slowStarted = new Promise((r) => { release = r; });
  let finishSlow;
  const handle = (req, res) => {
    if (req.url === '/api/health') { res.writeHead(200); return res.end('{"ok":true}'); }
    if (req.url === '/slow') { release(); finishSlow = () => { res.writeHead(200); res.end('done'); }; return undefined; }
    res.writeHead(200); return res.end('fast');
  };
  let poolEnded = false;
  const app = serve(handle, { port: 0, host: '127.0.0.1', pool: { end: async () => { poolEnded = true; } },
    drainDelayMs: 150, graceMs: 2000, log: quiet });
  const { port } = await app.listening;
  assert.equal(app.server.keepAliveTimeout, 65_000, 'outlives the proxy idle timeout');
  assert.equal((await get(port, '/api/health')).status, 200);

  const slow = get(port, '/slow');
  await slowStarted;
  const stopped = app.shutdown('SIGTERM');
  assert.equal(app.draining, true);

  // While draining the proxy is told to go elsewhere, but a request that still arrives is served.
  const health = await get(port, '/api/health');
  assert.equal(health.status, 503);
  assert.equal(health.headers.connection, 'close');
  const late = await get(port, '/fast');
  assert.equal(late.status, 200);
  assert.equal(late.headers.connection, 'close');

  await new Promise((r) => setTimeout(r, 250));   // past the drain delay: the listener is closed
  assert.ok((await get(port, '/fast')).error, 'no new connections once closed');
  assert.equal(poolEnded, false, 'the pool stays open while a request still needs it');

  finishSlow();
  const r = await slow;
  assert.equal(r.status, 200);
  assert.equal(r.body, 'done');
  await stopped;
  assert.equal(poolEnded, true);
  assert.equal(app.shutdown('SIGTERM'), stopped, 'a second signal waits for the same shutdown');
});

test('a request that never finishes is cut after the grace period, so the container still stops in time', async () => {
  const app = serve(() => {}, { port: 0, host: '127.0.0.1', drainDelayMs: 0, graceMs: 200, log: quiet });
  const { port } = await app.listening;
  const hung = get(port, '/hang');
  await new Promise((r) => setTimeout(r, 50));
  const t0 = Date.now();
  await app.shutdown('SIGTERM');
  assert.ok(Date.now() - t0 < 1500);
  assert.ok((await hung).error, 'the hung request was cut');
});

test('the image ships every server module and checks its health', () => {
  const dockerfile = fs.readFileSync(path.join(here, '../../Dockerfile'), 'utf8');
  const copy = dockerfile.split('\n').find((l) => l.startsWith('COPY ') && l.includes(' server/server.js '));
  const modules = fs.readdirSync(path.join(here, '..')).filter((f) => f.endsWith('.js'));
  for (const m of modules) assert.ok(copy.includes(`server/${m}`), `Dockerfile COPY is missing server/${m}`);
  assert.match(dockerfile, /HEALTHCHECK[\s\S]*\/api\/health/);
  assert.match(dockerfile, /STOPSIGNAL SIGTERM/);
});

const url = process.env.TEST_DATABASE_URL;
test('cold start: a fresh process on a fresh database answers the reviewer\'s first sign-in, then stops cleanly on SIGTERM',
  { skip: !url && 'needs TEST_DATABASE_URL' }, async () => {
    const pool = new pg.Pool({ connectionString: url });
    await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
    await pool.end();
    const port = 20000 + Math.floor(Math.random() * 20000);
    const child = spawn(process.execPath, [path.join(here, '../server.js')], {
      env: { ...process.env, DATABASE_URL: url, PORT: String(port), HOST: '127.0.0.1',
        PISTIO_REVIEW_EMAIL: 'review@pistio.app', PISTIO_REVIEW_PASSWORD: 'test-only' },
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let out = '';
    child.stdout.on('data', (c) => { out += c; });
    child.stderr.on('data', (c) => { out += c; });
    const exited = new Promise((r) => child.on('exit', (code, signal) => r({ code, signal })));
    try {
      // What the app does on a fresh install: sign in as soon as the server answers at all.
      let r;
      const t0 = Date.now();
      for (;;) {
        r = await fetch(`http://127.0.0.1:${port}/api/auth/review`, {
          method: 'POST', headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ email: 'review@pistio.app', password: 'test-only' }),
        }).catch(() => null);
        if (r || Date.now() - t0 > 15000) break;
        await new Promise((res) => setTimeout(res, 100));
      }
      assert.ok(r, `server never answered:\n${out}`);
      assert.equal(r.status, 200, out);
      const { token } = await r.json();
      const friends = await (await fetch(`http://127.0.0.1:${port}/api/locations`, { headers: { authorization: `Bearer ${token}` } })).json();
      assert.equal(friends.friends.length, 2, 'the demo friends are there on the very first sign-in');
    } finally {
      child.kill('SIGTERM');
    }
    const { code } = await exited;
    assert.equal(code, 0, `exit after SIGTERM (draining), not killed:\n${out}`);
    assert.match(out, /SIGTERM: stopped/);
  });
