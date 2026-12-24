import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createShakeMatcher, distanceM } from '../shake.js';

test('distance', () => {
  assert.ok(Math.abs(distanceM({ lat: 46, lon: 10 }, { lat: 46.001, lon: 10 }) - 111) < 2);
});

const opts = { waitMs: 80, gatherMs: 20, pickWaitMs: 80 };

test('everyone shaking together nearby sees everyone else; far away and too late do not', async () => {
  const m = createShakeMatcher(opts);
  const a = m.shake('a', { lat: 46, lon: 10 });
  const b = m.shake('b', { lat: 46.001, lon: 10.001 });
  const far = m.shake('far', { lat: 45, lon: 25 });
  const c = m.shake('c', { lat: 46.0005, lon: 10 });
  assert.deepEqual((await a).sort(), ['b', 'c']);
  assert.deepEqual((await b).sort(), ['a', 'c']);
  assert.deepEqual((await c).sort(), ['a', 'b']);
  assert.deepEqual(await far, []);
  // d's phone has stopped looking by the time e shakes.
  assert.deepEqual(await m.shake('d', {}), []);
  assert.deepEqual(await m.shake('e', {}), []);
});

// 23 December 2026, two iPhones side by side: one shook at 0, 14.3 and 28.6 s, the other once at 35.3 s and without a
// position. The last two were 6.7 s apart, both phones were still looking, and nobody was found.
test('a friend who shakes while my phone is still looking is found, seconds later too', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout', 'Date'] });
  const m = createShakeMatcher();
  const here = { lat: 46, lon: 10, acc: 20 };
  const first = m.shake('a', here);
  t.mock.timers.tick(14300);
  const second = m.shake('a', here);
  assert.deepEqual(await first, []);
  t.mock.timers.tick(14300);
  const third = m.shake('a', here);
  assert.deepEqual(await second, []);
  t.mock.timers.tick(6700);
  const friend = m.shake('b', {});
  t.mock.timers.tick(1000);
  assert.deepEqual(await third, ['b']);
  assert.deepEqual(await friend, ['a']);
  // Once a phone has said "nobody found", a later shake doesn't pair with it.
  const alone = m.shake('c', here);
  t.mock.timers.tick(15000);
  assert.deepEqual(await alone, []);
  const late = m.shake('d', here);
  t.mock.timers.tick(15000);
  assert.deepEqual(await late, []);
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
