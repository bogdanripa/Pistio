// The website's articles (articles/, tools/articles): what's published passes its own checks, and what mustn't be is refused.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { label } from '../../tools/articles/map.mjs';
import { unchecked } from '../../tools/articles/checked.mjs';
import { leftovers, problems, readPosts, repeats, wrongDays } from '../../tools/articles/posts.mjs';

const posts = readPosts(), good = posts.find((p) => p.slug === 'find-your-friends-skiing');
const change = (over) => problems({ ...good, ...over, text: over.body || good.text }).join('\n');

test('every article passes, and none repeats another', () => assert.deepEqual([...posts.flatMap((p) => problems(p)), ...repeats(posts)], []));

test('an article without a word about Pistio, sources or questions is refused', () => {
  assert.match(change({ body: good.body.replace('## With Pistio', '## Bye') }), /With Pistio/);
  assert.match(change({ body: good.body.replace('## Sources', '## Bye') }), /Sources/);
  assert.match(change({ body: good.body.replace('## Questions', '## Bye') }), /Questions/);
});

test('only text, HTML, odd links and secrets are refused', () => {
  assert.match(change({ screen: undefined }), /screen/);
  assert.match(change({ photo: 'nothing-there', caption: 'x' }), /no photo called/);
  assert.match(change({ body: `${good.body}\n\n<script>alert(1)</script>` }), /no HTML/);
  assert.match(change({ body: `${good.body}\n\n[x](javascript:alert)` }), /isn't https/);
  assert.match(change({ body: `${good.body}\n\nghp_${'a'.repeat(36)}` }), /secret/);
});

test('a story must read as made up, and send people to mountain rescue', () => {
  const said = change({ kind: 'story', body: good.body.replace(/112/g, '') });
  assert.match(said, /Imagine/); assert.match(said, /112/);
});

test('a ski area needs its numbers, a real photo and links to the resort', () => {
  const said = change({ kind: 'area', data: null });
  for (const what of [/its numbers/, /a real photo/, /Useful links/]) assert.match(said, what);
});

test('what once got published by mistake is refused from now on', () => {
  for (const said of ['Photo: No machine-readable author provided. Ana assumed (based on copyright claims)., Public domain',
    'Resorts and maps count differently: we measure about 23 km, others say 20 km.', 'Our map goes higher.', 'The chairlift was closed when we looked on 30 December.',
    'On 30 December, 9 of 13 lifts were open.', 'The angles in degrees are our own conversion.', 'Length: undefined km']) assert.notDeepEqual(leftovers(said), [], said);
  for (const said of ['The men race on 2 January, with runs at 10:00 and 13:00.', 'Lifts run from 9:00 to 16:00.', 'So the plan is... lunch.', '© OpenStreetMap contributors.']) assert.deepEqual(leftovers(said), [], said);
  assert.match(change({ body: `${good.body}\n\nWe measured 23 km.` }), /how we work/);
});

test('a weekday must fit its date', () => {
  assert.deepEqual(wrongDays('Saturday 2 January, Sunday 3 January 2027', '2026-12-30'), []);
  assert.deepEqual(wrongDays('Sunday 2 January', '2026-12-30'), ['Sunday 2 January is a Saturday']);
});

test('the same ski area, title or question twice is refused', () => {
  const area = posts.find((p) => p.kind === 'area'), again = { ...area, slug: 'again', title: 'Something else entirely', body: '' };
  assert.match(repeats([again, area]).join(), /already has an article/);
  assert.match(repeats([{ ...good, slug: 'again', body: '' }, good]).join(), /nearly the same title/);
  assert.match(repeats([{ ...good, slug: 'again', title: 'Zebra' }, good]).join(), /already answered/);
});

test('every source needs a line that says what its page says', () => {
  const p = { body: 'A pass is [50 euros](https://a.example/prices).\n\n## Useful links\n\n- [Home](https://a.example/)\n' };
  assert.deepEqual(unchecked(p, ''), ['https://a.example/prices']);
  assert.deepEqual(unchecked(p, '- a pass is 50 euros | https://a.example/prices | Daily skipass, adults: 50,00'), []);
});

test('a slope\'s name says nothing twice', () => {
  assert.equal(label({ ref: '12', name: '12 Abfahrt "Rote 8er"' }), '12 Abfahrt "Rote 8er"');
  assert.equal(label({ name: 'Family Run Absolut - Family' }), 'Family Run Absolut');
  assert.equal(label({ ref: '4', name: 'achterjet' }), '4 Achterjet');
  assert.equal(label({ ref: '1', name: '10 Foo' }), '1 10 Foo');
  assert.equal(label({ ref: '7' }), '7');
});
