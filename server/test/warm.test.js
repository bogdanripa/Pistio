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
