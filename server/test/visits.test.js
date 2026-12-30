// What people do on the website: who counts as here, what is written down, what staff see and what is forgotten.
// Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import vm from 'node:vm';
import { readFileSync } from 'node:fs';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { forgetVisitors } from '../visits.js';

const CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
const PHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148';
let pool, server, base; const q = (sql, args) => pool.query(sql, args);

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await q('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool);
  const verify = async (t) => ({ id: `google:${t}`, email: `${t}@example.com`, emailVerified: true, audience: CLIENT });
  server = http.createServer(createApp({ pool, verify, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    env: { ANALYTICS_EMAIL: 'owner@example.com', EVENTS_STAFF: 'helper@example.com' }, dayStartTiming: { sweepMs: 0 } }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r)); base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function tell(body, { ip = '1.1.1.1', agent = PHONE, land = 'IT' } = {}) {
  const r = await fetch(`${base}/api/visit`, { method: 'POST', headers: { 'content-type': 'application/json', 'user-agent': agent, 'cf-connecting-ip': ip, 'cf-ipcountry': land }, body: typeof body === 'string' ? body : JSON.stringify(body) });
  assert.equal(r.status, 200);
}
async function report(days = 1, who = 'owner') {
  const r = await fetch(`${base}/api/admin/website?days=${days}`, { headers: { cookie: `__Secure-pistioStaff=${who}` } });
  return { status: r.status, ...(await r.json()) };
}
const of = (r, kind) => Object.fromEntries(r.totals[kind]);

test('a visit from a campaign: the pages, what was tapped, where from; and gone when they leave', async () => {
  await fetch(`${base}/c-it1?fbclid=1`, { redirect: 'manual', headers: { 'user-agent': PHONE, 'cf-connecting-ip': '1.1.1.1' } });
  await tell({ did: 'open', page: '/', from: 'l.instagram.com' }); await tell({ did: 'get_app', page: '/' }); await tell({ did: 'store_ios', page: '/' });
  await tell({ did: 'open', page: '/resorts/sinaia/' }); await tell({ did: 'here', page: '/resorts/sinaia/' });
  let r = await report(), [p] = r.people;
  assert.deepEqual([r.now, r.visitors, r.people.length], [1, 1, 1]);
  assert.deepEqual([p.here, p.page, p.source, p.country, p.device], [true, '/resorts/sinaia/', 'c-it1', 'IT', 'iphone']);
  assert.deepEqual(p.steps.map((s) => s.did), ['open', 'get_app', 'store_ios', 'open'], 'a heartbeat is no step');
  await tell({ did: 'away', page: '/' }); assert.equal((await report()).now, 1, 'the page before says it was left, late');
  await tell({ did: 'away', page: '/resorts/sinaia/' }); r = await report();
  assert.deepEqual([r.now, r.people[0].here], [0, false]);
  assert.doesNotMatch(JSON.stringify(r), /1\.1\.1\.1|Mozilla/);
});

test('someone silent for over a minute is gone', async () => {
  await tell({ did: 'open', page: '/', from: 'www.google.com' }, { ip: '2.2.2.2', agent: 'Mozilla/5.0 (Windows NT 10.0) Firefox/140', land: 'PL' });
  assert.equal((await report()).now, 1);
  await q(`UPDATE site_seen SET seen_at = now() - interval '80 seconds' WHERE country = 'PL'`);
  assert.equal((await report()).now, 0);
  await tell({ did: 'here', page: '/' }, { ip: '2.2.2.2', agent: 'Mozilla/5.0 (Windows NT 10.0) Firefox/140', land: 'PL' });
  assert.equal((await report()).now, 1);
});

test('robots, made-up things and addresses that hold more than a page are not written down', async () => {
  const had = await report();
  await tell({ did: 'open', page: '/' }, { ip: '3.3.3.3', agent: 'Googlebot/2.1' });
  await tell({ did: 'typed: my name', page: '/' }, { ip: '3.3.3.3' });
  await tell('not json', { ip: '3.3.3.3' }); await tell('[]', { ip: '4.4.4.4' });
  await tell({ did: 'open', page: '/invite.html?d=Ana' }, { ip: '4.4.4.4' }); await tell({ did: 'open', page: '<b>' }, { ip: '4.4.4.4' });
  const r = await report();
  assert.equal(r.people.length, had.people.length); assert.equal(r.visitors, had.visitors + 1, 'an older script, or an odd page, is still a visitor');
  assert.equal((await q(`SELECT 1 FROM site_steps WHERE page LIKE '%Ana%' OR did LIKE 'typed%'`)).rowCount, 0);
  for (let i = 0; i < 320; i++) await tell({ did: 'open', page: `/x${i}` }, { ip: '5.5.5.5' });
  assert.equal((await q(`SELECT max(n)::int AS n FROM (SELECT count(*) AS n FROM site_steps GROUP BY who) t`)).rows[0].n, 300);
  await q(`DELETE FROM site_steps WHERE page LIKE '/x%'`); await q(`DELETE FROM site_seen WHERE page LIKE '/x%'`);
});

test('the next day only totals are left, and the last 7 days add up', async () => {
  const before = await report();
  assert.deepEqual([of(before, 'source'), of(before, 'country'), of(before, 'store')], [{ 'c-it1': 1, 'google.com': 1 }, { IT: 1, PL: 1 }, { any: 1 }]);
  for (const t of ['site_seen', 'site_secret', 'site_daily', 'site_steps']) await q(`UPDATE ${t} SET day = day - 1`);
  await forgetVisitors(q); await forgetVisitors(q);
  for (const t of ['site_seen', 'site_secret', 'site_steps']) assert.equal((await q(`SELECT 1 FROM ${t}`)).rowCount, 0, t);
  const today = await report(); assert.deepEqual([today.people, today.totals.page, today.visitors], [[], [], 0]);
  await tell({ did: 'open', page: '/' });
  const week = await report(7);
  assert.deepEqual([of(week, 'page')['/'], of(week, 'did').get_app, of(week, 'store').any, of(week, 'country').IT], [3, 1, 1, 2]);
  assert.equal(week.visitors, before.visitors + 1);
});

test('only the owner sees it, with the campaigns’ names', async () => {
  assert.equal((await report(1, 'helper')).status, 403);
  await q(`UPDATE campaigns SET name = 'Reel' WHERE code = 'it1'`);
  assert.deepEqual((await report()).campaigns, { 'c-it1': 'Reel' });
});

test('everything the page can say, the server knows and staff can read', () => {
  const file = (p) => readFileSync(new URL(p, import.meta.url), 'utf8');
  const known = new Set(file('../visits.js').match(/const DID = new Set\(\[(.*?)\]\)/)[1].match(/\w+/g));
  const names = new Set([...file('../../site/admin/website/website.js').match(/const DID = \{([\s\S]*?)\};/)[1].matchAll(/(\w+): '/g)].map((m) => m[1]));
  assert.deepEqual([...known].filter((d) => !['open', 'here', 'away'].includes(d)).sort(), [...names].sort());
});

test('an invite’s address, with a friend’s name in it, never leaves the page', () => {
  const sent = [], loc = { pathname: '/i/QW5h', hostname: 'pistioapp.com', search: '?d=QW5h' };
  vm.runInContext(readFileSync(new URL('../../site/visit.js', import.meta.url), 'utf8'), vm.createContext({ navigator: { userAgent: PHONE }, location: loc, URL, Set, Date, JSON, setInterval() {}, addEventListener() {}, window: {},
    document: { referrer: 'https://l.instagram.com/?u=secret', querySelector: () => null, addEventListener() {} }, fetch: async (_u, o) => { sent.push(o.body); } }));
  assert.deepEqual(sent.map((s) => JSON.parse(s)), [{ did: 'open', page: '/invite.html', from: 'l.instagram.com' }]);
});
