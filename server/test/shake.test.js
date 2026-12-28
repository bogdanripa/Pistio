import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createShakeMatcher, distanceM } from '../shake.js';

test('distance', () => {
  assert.ok(Math.abs(distanceM({ lat: 46, lon: 10 }, { lat: 46.001, lon: 10 }) - 111) < 2);
});

const opts = { waitMs: 80, gatherMs: 20, looseGatherMs: 40, pickWaitMs: 80 };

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
  t.mock.timers.tick(2000);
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

// 28 December 2026, Poiana Brașov: two iPhones side by side, 6.6 s apart, both with a position, and nobody was found.
// One of the positions must have been old or wrong.
const here = { lat: 45.59, lon: 25.55, acc: 20 };
const lodge = { lat: 45.6, lon: 25.55, acc: 20 }; // 1.1 km away
const valley = { lat: 45.59, lon: 25.75, acc: 20 }; // 15 km away

test('a wrong position a kilometre off: still found when it can only be them', async () => {
  const m = createShakeMatcher(opts);
  const [a, b] = [m.shake('a', here), m.shake('b', lodge)];
  assert.deepEqual([await a, await b], [['b'], ['a']]);
  assert.deepEqual(m.outcome('a'), { others: 1, how: 'unsure', nearest_m: 1100 });
});

test('two pairs at one resort: positions that fit win, and the pair with a wrong one still meets', async () => {
  const m = createShakeMatcher(opts);
  const [a, b] = [m.shake('a', here), m.shake('b', here)];
  const [c, d] = [m.shake('c', lodge), m.shake('d', { ...lodge, lat: 45.62 })];
  assert.deepEqual([await a, await b, await c, await d], [['b'], ['a'], ['d'], ['c']]);
});

test('a guess gives way to the friend who is surely there, on both phones', async () => {
  const m = createShakeMatcher(opts);
  const stranger = m.shake('stranger', lodge);
  const a = m.shake('a', here); // only the stranger is shaking: a guess
  const b = m.shake('b', here); // the friend, a moment later
  assert.deepEqual([await a, await b, await stranger], [['b'], ['a'], []]);
});

test('unsure between two people: neither is guessed, and far away never counts', async () => {
  const m = createShakeMatcher(opts);
  const x = m.shake('x', { ...here, lat: 45.56 });
  const y = m.shake('y', { ...here, lat: 45.63 });
  const a = m.shake('a', here);
  assert.deepEqual([await x, await y, await a], [[], [], []]);
  const [n, f] = [m.shake('n', here), m.shake('f', valley)];
  assert.deepEqual([await n, await f], [[], []]);
});

test('asked again: a lost answer is given again, a new shake starts over', async () => {
  const m = createShakeMatcher(opts);
  await Promise.all([m.shake('a', here), m.shake('b', here)]);
  assert.deepEqual(await m.shake('a', here, new Set(), { again: true }), ['b']);
  assert.deepEqual(await m.shake('a', here), []);
  // Still nobody: asking again keeps looking, and a friend who shakes 25 s after me is found.
  assert.deepEqual(await m.shake('c', here, new Set(), { wait: 20 }), []);
  const c = m.shake('c', here, new Set(), { wait: 20, again: true });
  const d = m.shake('d', here);
  assert.deepEqual([await c, await d], [['d'], ['c']]);
});

test('confirming in short requests: they confirm between two of mine', async () => {
  const m = createShakeMatcher(opts);
  await Promise.all([m.shake('a', here), m.shake('b', here)]);
  assert.equal(await m.pick('a', 'b', { wait: 10 }), false);
  const b = m.pick('b', 'a');
  assert.equal(await m.pick('a', 'b', { wait: 10 }), true);
  assert.equal(await b, true);
});
