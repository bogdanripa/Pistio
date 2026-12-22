import test from 'node:test';
import assert from 'node:assert/strict';
import { areaCache } from '../areacache.js';

function setup(opts = {}) {
  const s = { t: 1000, calls: [], fail: false };
  s.cache = areaCache(async (area) => {
    s.calls.push(area);
    if (s.fail) throw new Error('db');
    return { area, n: s.calls.length };
  }, { now: () => s.t, ...opts });
  return s;
}

test('one computation a minute per area, shared by phones asking together', async () => {
  const s = setup();
  const [a, b] = await Promise.all([s.cache.get('sinaia'), s.cache.get('sinaia')]);
  assert.equal(a, b);
  s.t += 59;
  await s.cache.get('sinaia');
  await s.cache.get('davos');
  assert.deepEqual(s.calls, ['sinaia', 'davos']);
  s.t += 1;
  assert.equal((await s.cache.get('sinaia')).n, 3);
});

test('a new wait shows at once, also when it came during a computation', async () => {
  const s = setup();
  const running = s.cache.get('sinaia');
  s.cache.forget('sinaia');
  await running;
  assert.equal((await s.cache.get('sinaia')).n, 2);
});

test('a failure is not kept', async () => {
  const s = setup();
  s.fail = true;
  await assert.rejects(s.cache.get('sinaia'));
  s.fail = false;
  assert.equal((await s.cache.get('sinaia')).n, 2);
});

test('only so many areas are kept', async () => {
  const s = setup({ max: 2 });
  for (const a of ['a', 'b', 'c', 'c', 'b', 'a']) await s.cache.get(a);
  assert.deepEqual(s.calls, ['a', 'b', 'c', 'a']);
});
