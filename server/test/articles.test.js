// The website's articles (articles/, tools/articles): what's published passes its own checks, and what mustn't be is refused.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { problems, readPosts } from '../../tools/articles/posts.mjs';

const posts = readPosts(), good = posts.find((p) => p.slug === 'find-your-friends-skiing');
const change = (over) => problems({ ...good, ...over, text: over.body || good.text }).join('\n');

test('every article passes', () => assert.deepEqual(posts.flatMap((p) => problems(p)), []));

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
