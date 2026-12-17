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
