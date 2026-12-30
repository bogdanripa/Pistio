// Checks every article, without the network:   node tools/articles/check.mjs
import { problems, readPosts, repeats } from './posts.mjs';

const posts = readPosts(), wrong = [...posts.flatMap((p) => problems(p)), ...repeats(posts)];
if (wrong.length) { console.error(wrong.join('\n')); process.exit(1); }
console.log(`${posts.length} articles are fine`);
