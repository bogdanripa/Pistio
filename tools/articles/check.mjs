// Checks every article, without the network:   node tools/articles/check.mjs
import { problems, readPosts } from './posts.mjs';

const posts = readPosts(), wrong = posts.flatMap((p) => problems(p));
const titles = posts.map((p) => p.title.toLowerCase());
for (const p of posts) if (titles.filter((t) => t === p.title.toLowerCase()).length > 1) wrong.push(`${p.slug}: another article has the same title`);
if (wrong.length) { console.error(wrong.join('\n')); process.exit(1); }
console.log(`${posts.length} articles are fine`);
