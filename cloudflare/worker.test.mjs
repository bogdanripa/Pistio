// node --test cloudflare/worker.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import worker from './worker.mjs';

const FILES = { '/index.html': 'home', '/articles/index.html': 'articles', '/404.html': 'off piste', '/503.html': 'back soon' };
const env = { ASSETS: { fetch: async (r) => { const f = FILES[new URL(r.url || r).pathname]; return new Response(f || null, { status: f ? 200 : 404 }); } } };
/** Asks the Worker; [pi] is what the Pi does. */
async function ask(path, pi, init) {
  const asked = [];
  globalThis.fetch = async (r) => { asked.push(r); return pi(r); };
  const r = await worker.fetch(new Request(`https://pistioapp.com${path}`, init), env);
  return { status: r.status, body: await r.text(), to: r.headers.get('location'), asked };
}
const down = async () => { throw new Error('connection lost'); };
const json404 = async () => Response.json({ error: 'not_found' }, { status: 404 });

test('folders are files, with or without the Pi', async () => {
  for (const [path, body] of [['/', 'home'], ['/?fbclid=1', 'home'], ['/articles/', 'articles']]) {
    const r = await ask(path, down);
    assert.deepEqual([r.status, r.body, r.asked.length], [200, body, 0], path);
  }
});

test('what the Pi answers comes back as it is, redirects too', async () => {
  const r = await ask('/c-madonna?utm=1', async () => new Response(null, { status: 302, headers: { location: '/?utm=1' } }));
  assert.deepEqual([r.status, r.to, r.asked[0].redirect, r.asked[0].url], [302, '/?utm=1', 'manual', 'https://pistioapp.com/c-madonna?utm=1']);
  const e = await ask('/events/x', async () => new Response('Event not found', { status: 404, headers: { 'content-type': 'text/html' } }));
  assert.deepEqual([e.status, e.body], [404, 'Event not found']);
});

test('an unknown address is a 404 page', async () => {
  for (const path of ['/nope', '/nope/']) assert.deepEqual((({ status, body }) => [status, body])(await ask(path, json404)), [404, 'off piste'], path);
});

test('the Pi is down: a page that says so, and campaign links still open the homepage', async () => {
  for (const pi of [down, async () => new Response('error code: 1033', { status: 530 })]) {
    const r = await ask('/events/x', pi);
    assert.deepEqual([r.status, r.body], [503, 'back soon']);
    const c = await ask('/c-madonna?fbclid=1', pi);
    assert.deepEqual([c.status, c.to], [302, '/?fbclid=1']);
  }
});

test('a form that is sent goes to the Pi with its body', async () => {
  const r = await ask('/partners/', async (q) => new Response(await q.text()), { method: 'POST', body: 'hello' });
  assert.deepEqual([r.status, r.body], [200, 'hello']);
});
