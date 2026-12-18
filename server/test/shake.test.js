import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createShakeMatcher, distanceM } from '../shake.js';

test('distance', () => {
  assert.ok(Math.abs(distanceM({ lat: 46, lon: 10 }, { lat: 46.001, lon: 10 }) - 111) < 2);
});

const opts = { waitMs: 80, gatherMs: 20, pickWaitMs: 80 };

test('everyone shaking together nearby sees everyone else; far away and too late do not', async () => {
  let t = 1000;
  const m = createShakeMatcher({ ...opts, now: () => t });
  const a = m.shake('a', { lat: 46, lon: 10 });
  const b = m.shake('b', { lat: 46.001, lon: 10.001 });
  const far = m.shake('far', { lat: 45, lon: 25 });
  const c = m.shake('c', { lat: 46.0005, lon: 10 });
  assert.deepEqual((await a).sort(), ['b', 'c']);
  assert.deepEqual((await b).sort(), ['a', 'c']);
  assert.deepEqual((await c).sort(), ['a', 'b']);
  assert.deepEqual(await far, []);
  const d = m.shake('d', {});
  t += 10;
  assert.deepEqual(await m.shake('e', {}), []);
  assert.deepEqual(await d, []);
});

test('without a position only a lone shake pairs', async () => {
  const m = createShakeMatcher(opts);
  const [a, b] = [m.shake('a', {}), m.shake('b', { lat: 1, lon: 1 })];
  assert.deepEqual(await a, ['b']);
  assert.deepEqual(await b, ['a']);
});

test('friends only when both pick each other, and only people from my shake', async () => {
  const m = createShakeMatcher(opts);
  const [a, b] = [m.shake('a', {}), m.shake('b', {})];
  await a; await b;
  await assert.rejects(m.pick('a', 'z'));
  const first = m.pick('a', 'b');
  assert.equal(await m.pick('b', 'a'), true);
  assert.equal(await first, true);
  const [x, y] = [m.shake('x', {}), m.shake('y', {})];
  await x; await y;
  assert.equal(await m.pick('x', 'y'), false); // y never confirmed
});

test('people who are already friends never match each other; each sees only the new person', async () => {
  const m = createShakeMatcher(opts);
  // a and b are friends already; c is new. All three shake together.
  const a = m.shake('a', { lat: 46, lon: 10 }, new Set(['b']));
  const b = m.shake('b', { lat: 46.0005, lon: 10 }, new Set(['a']));
  const c = m.shake('c', { lat: 46.0002, lon: 10 });
  assert.deepEqual(await a, ['c']);
  assert.deepEqual(await b, ['c']);
  assert.deepEqual((await c).sort(), ['a', 'b']);
});

test('two friends shaking alone see nothing, even without positions', async () => {
  const m = createShakeMatcher(opts);
  const a = m.shake('a', {}, new Set(['b']));
  const b = m.shake('b', {}, new Set(['a']));
  assert.deepEqual(await a, []);
  assert.deepEqual(await b, []);
});
