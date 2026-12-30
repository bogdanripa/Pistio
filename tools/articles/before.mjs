// Read this before choosing a subject, so that we don't repeat ourselves:   node tools/articles/before.mjs
import { KINDS, readPosts } from './posts.mjs';

const posts = readPosts(), list = (l) => l.join('\n') || '(none yet)';
console.log(`THE LAST 30 ARTICLES\n${list(posts.slice(0, 30).map((p) => `${p.date}  ${p.type}${p.data?.name ? `, ${p.data.name}` : ''}: ${p.title}\n            ${p.description}`))}

SKI AREAS THAT HAVE THEIR ARTICLE (never a second one; link to it, or bring it up to date with "updated:")
${list(posts.filter((p) => p.kind === 'area').map((p) => `${p.data.name} (${p.data.id}): /articles/${p.slug}/`))}

LAST ONE OF EACH KIND
${Object.keys(KINDS).map((k) => `${k}: ${posts.find((p) => p.kind === k)?.date || 'never'}`).join('\n')}

QUESTIONS ALREADY ANSWERED
${list(posts.flatMap((p) => (p.body.match(/^### .+\?$/gm) || []).map((q) => `${q.slice(4)} (${p.slug})`)))}`);
