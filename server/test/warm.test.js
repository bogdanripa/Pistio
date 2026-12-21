import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createOverpass, PRESETS } from '../overpass.js';

test('warm refreshes presets and areas people opened lately, not fresh ones', async () => {
  const fetched = [];
  const nowS = Date.now() / 1000;
  const pool = {
    async query(sql, params) {
      if (sql.startsWith('SELECT query FROM overpass_cache')) return { rows: [{ query: 'sinaia-query' }] };
      if (sql.startsWith('SELECT fetched_at')) return { rows: [] };
      return { rows: [] };
    },
  };
  const fetchImpl = async (_url, opts) => {
    fetched.push(new URLSearchParams(opts.body).get('data'));
    return { ok: true, status: 200, text: async () => '{"elements":[]}' };
  };
  const o = createOverpass({ pool, fetchImpl, log: { log() {}, error() {} } });
  await o.warm();
  assert.equal(fetched.length, Object.keys(PRESETS).length + 1);
  assert.ok(fetched.includes('sinaia-query'));
  assert.ok(nowS > 0);
});

test('an area every mirror refused is fetched again in the background and cached', async () => {
  const stored = [];
  const pool = {
    async query(sql, params) {
      if (sql.startsWith('INSERT INTO overpass_cache')) stored.push(params[1]);
      return { rows: [] };
    },
  };
  let busy = true;
  const fetchImpl = async () => (busy
    ? { ok: false, status: 504, text: async () => 'busy' }
    : { ok: true, status: 200, text: async () => '{"elements":[]}' });
  const o = createOverpass({ pool, fetchImpl, log: { log() {}, error() {} }, retryMs: 50 });
  await assert.rejects(o.get('mayrhofen-query'));
  assert.equal(o.retrying.size, 1);
  busy = false;
  for (let i = 0; i < 100 && !stored.length; i++) await new Promise((r) => setTimeout(r, 20));
  assert.deepEqual(stored, ['mayrhofen-query']);
  assert.equal(o.retrying.size, 0);
});

test('catalog boxes round outward so phones and the crawl share one cache key', async () => {
  const { mapQuery, catalogBox, parseCatalog } = await import('../overpass.js');
  const box = catalogBox(47.1260, 11.6991, 47.2036, 11.8855);
  // A phone whose last digit differs still asks the same query.
  assert.equal(mapQuery(box), mapQuery(box.map((x) => x + 1e-12)));
  assert.match(mapQuery(box), /\(47\.1169,11\.6858,47\.2127,11\.8988\)/);
  const areas = parseCatalog('id\tname\tc\ta\tb\tc\td\nsmall\tS\tRO\t45.0\t25.0\t45.01\t25.01\nbig\tB\tAT\t47.1\t11.6\t47.2\t11.9\nhuge\tH\tX\t40\t10\t42\t12\n');
  assert.deepEqual(areas.map((a) => a.id), ['ska-big', 'ska-small']);
});

test('the crawl fetches only areas not cached yet', async () => {
  const { mapQuery } = await import('../overpass.js');
  const cached = new Set();
  const fetched = [];
  const pool = { async query(sql, params) {
    if (sql.startsWith('SELECT 1 FROM overpass_cache')) return { rows: cached.has(params[0]) ? [{}] : [] };
    if (sql.startsWith('INSERT INTO overpass_cache')) cached.add(params[0]);
    return { rows: [] };
  } };
  const fetchImpl = async (_u, opts) => { fetched.push(new URLSearchParams(opts.body).get('data')); return { ok: true, status: 200, text: async () => '{"elements":[]}' }; };
  const o = createOverpass({ pool, fetchImpl, log: { log() {}, error() {} } });
  const areas = [{ id: 'a', box: [45, 25, 45.1, 25.1] }, { id: 'b', box: [46, 25, 46.1, 25.1] }];
  assert.equal(await o.crawl(areas, { sleep: async () => {} }), 2);
  assert.equal(await o.crawl(areas, { sleep: async () => {} }), 0);
  assert.deepEqual(fetched, areas.map((a) => mapQuery(a.box)));
});
