// Was every source really opened again? The pull request must have a line for each link an article takes facts from:
//   - <what the article says> | <link> | <what the page says>
//   PR_BODY="..." node tools/articles/checked.mjs <slug> [<slug>...]
import { fileURLToPath } from 'node:url';
import { readPosts } from './posts.mjs';

/** The links of [p] whose facts have no line of proof in [body]. Links under "Useful links" only send people on. */
export function unchecked(p, body) {
  const rows = String(body).replace(/\r/g, '').split('\n').filter((l) => /^\s*- /.test(l)).map((l) => l.replace(/^\s*- /, '').split(' | ').map((c) => c.trim()));
  const facts = `${p.numbers || ''}\n${p.body.split(/^## /m).filter((s) => !s.startsWith('Useful links\n')).join('\n')}`;
  const links = [...new Set([...facts.matchAll(/\]\((https:\/\/[^)\s]+)\)/g)].map((m) => m[1]))].filter((u) => !u.includes('openstreetmap.org/copyright'));
  return links.filter((u) => !rows.some((r) => r.length >= 3 && r[0].length >= 5 && r[1] === u && r[2].length >= 5));
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const slugs = process.argv.slice(2), missing = readPosts().filter((p) => slugs.includes(p.slug)).flatMap((p) => unchecked(p, process.env.PR_BODY).map((u) => `${p.slug}: no line "- fact | ${u} | what the page says" in the pull request`));
  if (missing.length) { console.error(missing.join('\n')); process.exit(1); }
  console.log('every source has its line');
}
