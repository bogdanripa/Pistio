// Runs against a real Postgres: TEST_DATABASE_URL=postgres://... node --test test/signups.test.js
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { readFileSync } from 'node:fs';
import { resortNames } from '../staff.js';
import { whereIs } from '../towns.js';
import { TEST_PREFIX } from '../testaccounts.js';

const KEY = 'k'.repeat(40);
const ENV = { WA_GATEWAY_URL: 'https://gateway.test/api', WA_GATEWAY_TOKEN: 'secret', SIGNUP_WHATSAPP_TO: '40700000000', PISTIO_TEST_KEY: KEY,
  PISTIO_REVIEW_EMAIL: 'review@pistio.app', PISTIO_REVIEW_PASSWORD: 'test-only' };
const verify = async (t, provider) => ({ id: `${provider}:${t}`, name: provider === 'apple' ? 'Skier' : `Ana ${t}` });
let pool;

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
});
after(() => pool.end());

/** Runs [fn] with a server; `answers` are the gateway's, one per call, the last one repeated. */
async function withApp(fn, { env = ENV, answers = [200], nameWait = { every: 20, most: 80 } } = {}) {
  const sent = [], errors = [];
  const fetchImpl = async (url, options) => {
    const status = answers[Math.min(sent.length, answers.length - 1)];
    const b = JSON.parse(options.body);
    sent.push({ url, auth: options.headers.authorization, to: b.to, text: b.text.body });
    if (status === 'hang') return new Promise(() => {});
    return new Response('', { status });
  };
  const server = http.createServer(createApp({ pool, env, verify, overpass: {}, latestApk: async () => null,
    signupOptions: { fetchImpl, retryMs: [1, 1], nameWait, log: { error: (...a) => errors.push(a.join(' ')) } } }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const post = async (path, body, token, method = 'POST') => {
    const r = await fetch(`http://127.0.0.1:${server.address().port}${path}`, { method,
      headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) }, body: JSON.stringify(body) });
    return { status: r.status, body: await r.json() };
  };
  try { await fn({ post, sent, errors }); } finally { server.close(); }
}
const settle = () => new Promise((r) => setTimeout(r, 250));

test('one message per new account, not per sign-in, with the name', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/session', { idToken: '1' })).status, 200);
    await settle();
    assert.deepEqual(sent, [{ url: 'https://gateway.test/api/gepetel/messages', auth: 'Bearer secret', to: '40700000000', text: '🎿 New Pistio account: Ana 1 (Google, in the app).\n1 skier so far.' }]);

    await post('/api/session', { idToken: '1' });
    await post('/api/session', { idToken: '2', provider: 'apple' });
    await settle();
    assert.deepEqual(sent.slice(1).map((s) => s.text), ['🎿 New Pistio account, no name yet (Apple, in the app).\n2 skiers so far.']);
  });
});

test('waits for the name they pick on the first screen', async () => {
  await withApp(async ({ post, sent }) => {
    for (const [idToken, provider, name] of [['8', 'apple', 'Gabriel'], ['9', 'google', 'Annie\nB.']]) {
      const { token } = (await post('/api/session', { idToken, provider })).body;
      await new Promise((r) => setTimeout(r, 10));
      assert.equal((await post('/api/me', { name }, token, 'PUT')).status, 200);
      await settle();
    }
    assert.deepEqual(sent.map((s) => s.text.split('\n')[0]),
      ['🎿 New Pistio account: Gabriel (Apple, in the app).', '🎿 New Pistio account: Annie B. (Google, in the app).']);
    await pool.query(`DELETE FROM users WHERE id IN ('apple:8', 'google:9')`);
  }, { nameWait: { every: 20, most: 150 } }); // long enough for a slow machine to send the name
});

test('an account made on an invite page counts too', async () => {
  await withApp(async ({ post, sent }) => {
    const { token } = (await post('/api/session', { idToken: '1' })).body;
    await post('/api/invites', { id: 'inv-signup', expiresAt: Date.now() / 1000 + 86400 }, token);
    assert.equal((await post('/api/invites/inv-signup/web', { credential: '3' })).status, 200);
    await settle();
    assert.deepEqual(sent.map((s) => s.text), ['🎿 New Pistio account: Ana 3 (Google, on an invite page).\n3 skiers so far.']);
  });
});

test('says where they live and where they are now', async () => {
  await withApp(async ({ post, sent }) => {
    const join = async (idToken, name, country) => {
      const { token } = (await post('/api/session', { idToken })).body;
      await post('/api/me', { name }, token, 'PUT');
      if (country) await post('/api/home-country', { country }, token, 'PUT');
      return token;
    };
    const place = (token, lat, lon, area) => post('/api/first-place', { lat, lon, area }, token, 'PUT');
    const last = () => sent.at(-1).text.split('\n').slice(0, -1).join(' | ');
    try {
      await join('p1', 'Ioana', 'RO');
      await settle();
      assert.equal(last(), '🎿 New Pistio account: Ioana (Google, in the app). | Lives in Romania.');

      let token = await join('p2', 'Dan', 'RO');
      assert.equal((await place(token, 46.75, 23.6)).status, 200);
      await settle();
      assert.equal(last(), '🎿 New Pistio account: Dan (Google, in the app). | Lives in Romania, now in Cluj-Napoca.');
      const before = sent.length;
      await place(token, 44.45, 26.1); // once
      await settle();
      assert.equal(sent.length, before);

      token = await join('p3', 'Eva');
      await place(token, 46.5, 11.35);
      await settle();
      assert.equal(last(), '🎿 New Pistio account: Eva (Google, in the app). | Now in Bolzano, Italy.');

      // Location allowed after the message went.
      token = await join('p4', 'Radu', 'RO');
      await settle();
      assert.equal((await place(token, 45.6, 25.55, 'poiana-brasov')).status, 200);
      await settle();
      assert.equal(sent.at(-1).text, '📍 Radu is at Poiana Brașov, near Brașov.');

      // An app from before says it only in its logs; an area we don't know stays out.
      for (const [id, name, area, said] of [['p5', 'Ina', 'madonna-di-campiglio', ', now at Madonna di Campiglio'], ['p6', 'Oana', 'made up', '']]) {
        token = await join(id, name, 'IT');
        await post('/api/logs', { deviceId: id, platform: 'ios', events: [{ id, ts: Date.now() / 1000, category: 'area', event: 'arrived', data: { area } }] }, token);
        await settle();
        assert.equal(last(), `🎿 New Pistio account: ${name} (Google, in the app). | Lives in Italy${said}.`);
      }

      // Nothing for somebody who isn't new, in the middle of the sea, or for nonsense.
      const n = sent.length;
      token = await join('p7', 'Old', 'RO');
      await settle();
      await pool.query(`UPDATE users SET created_at = now() - interval '40 days' WHERE id = 'google:p7'`);
      await place(token, 46.75, 23.6);
      token = await join('p8', 'Sea', 'RO');
      await settle();
      await place(token, 40, -40);
      assert.equal((await place(token, 'x', 3)).status, 400);
      assert.equal((await post('/api/first-place', { lat: 1, lon: 1 }, null, 'PUT')).status, 401);
      await settle();
      assert.equal(sent.length, n + 2);
      // The position is nowhere in what we keep.
      assert.deepEqual((await pool.query(`SELECT 1 FROM locations WHERE user_id LIKE 'google:p%'`)).rows, []);
    } finally { await pool.query(`DELETE FROM users WHERE id LIKE 'google:p%'`); }
  });
});

test('the town or the resort people know it by', async () => {
  const resorts = resortNames(), id = (name) => 'ska-' + rows.find((r) => r[1] === name)[0];
  const rows = readFileSync(new URL('../../shared/catalog/skiareas.tsv', import.meta.url), 'utf8').split('\n').map((l) => l.split('\t'));
  const r = (x) => Math.round(x * 20) / 20; // as the phone rounds
  const at = async (lat, lon, area) => { const p = await whereIs(r(lat), r(lon), area && id(area), resorts); return [p.area, p.town]; };
  assert.deepEqual(await at(45.350, 25.551, 'Sinaia'), ['Sinaia', 'Sinaia']);
  assert.deepEqual(await at(45.355, 25.556), [undefined, 'Sinaia']);
  assert.deepEqual(await at(45.412, 25.537), [undefined, 'Bușteni']);
  assert.deepEqual(await at(45.503, 25.576), [undefined, 'Predeal']);
  for (const said of ['Val Gardena', 'Dolomiti Superski', 'Seiser Alm - Mont de Sëuc - Alpe di Siusi']) {
    assert.deepEqual(await at(46.574, 11.672, said), ['Val Gardena', 'Ortisei'], said);
  }
  for (const said of ['Val Gardena', 'Dolomiti Superski']) assert.equal((await at(46.555, 11.76, said))[0], 'Val Gardena', said);
  assert.equal((await at(46.55, 11.873, 'Dolomiti Superski'))[0], 'Alta Badia');
});

test('store reviewers and test accounts send nothing', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/auth/test', { key: KEY, slot: 'a' })).body.user.id, `${TEST_PREFIX}a`);
    assert.equal((await post('/api/auth/review', { email: ENV.PISTIO_REVIEW_EMAIL, password: ENV.PISTIO_REVIEW_PASSWORD })).status, 200);
    await settle();
    assert.deepEqual(sent, []);
  });
});

test('signing up does not wait for the message', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/session', { idToken: '4' })).status, 200);
    await settle();
    assert.equal(sent.length, 1);
  }, { answers: ['hang'] });
});

test('tries again when the gateway is down, then gives up', async () => {
  await withApp(async ({ post, sent, errors }) => {
    await post('/api/session', { idToken: '5' });
    await settle();
    assert.equal(sent.length, 2);
    assert.deepEqual(errors, []);
  }, { answers: [502, 200] });
  await withApp(async ({ post, sent, errors }) => {
    assert.equal((await post('/api/session', { idToken: '6' })).status, 200);
    await settle();
    assert.equal(sent.length, 3);
    assert.deepEqual(errors, ['sign-up notice: status 502']);
  }, { answers: [502] });
});

test('off unless both settings are there', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/session', { idToken: '7' })).status, 200);
    await settle();
    assert.deepEqual(sent, []);
  }, { env: { ...ENV, WA_GATEWAY_TOKEN: '' } });
});
