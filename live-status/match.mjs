// Compares the names on a resort's board with the names on our map. Needs the job's answer saved to a file outside the
// repository (its ourWays), and expected.json (try.mjs --save).
//   node live-status/match.mjs <area id> /tmp/job.json           what is sure, what needs a look, what's left over on both sides
//   node live-status/match.mjs <area id> /tmp/job.json --write   also adds the sure ones to connector.json (never replaces yours)

import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { auditMatches, knownClosed, proposeMatches } from '../server/livematch.js';

const [area, job, flag] = process.argv.slice(2);
if (!area || !job) { console.error('usage: node live-status/match.mjs <area id> <the job\'s answer, a file> [--write]'); process.exit(2); }
const dir = fileURLToPath(new URL(`./resorts/${area}`, import.meta.url));
const { ourWays: ours, closedForGood = [] } = JSON.parse(readFileSync(job, 'utf8'));
if (!ours?.length) { console.error('FAILED no ourWays in that file'); process.exit(1); }
const { items } = JSON.parse(readFileSync(`${dir}/expected.json`, 'utf8'));
const spec = JSON.parse(readFileSync(`${dir}/connector.json`, 'utf8'));
const show = (o) => `"${o.name ?? 'no name'}" (${[o.type, o.difficulty].filter(Boolean).join(', ')}) ${o.ways.join(' ')}`;

const found = proposeMatches(items, ours);
if (flag === '--write') {
  const used = new Set(Object.values(spec.items).flat());
  for (const { item, sure } of found) if (sure && !spec.items[item.id] && !sure.ways.some((w) => used.has(w))) spec.items[item.id] = sure.ways;
  writeFileSync(`${dir}/connector.json`, `${JSON.stringify(spec, null, 2)}\n`);
}
const { errors, doubts } = auditMatches(items, spec.items, ours);
console.log('\n# Theirs');
for (const { item, sure, candidates } of found) {
  const mine = spec.items[item.id]?.length;
  if (!mine && knownClosed(item, closedForGood)) { console.log(`CLOSED   ${item.kind} ${item.id} "${item.name}": closed for good, leave it out`); continue; }
  console.log(`${mine ? 'matched ' : sure ? 'SURE    ' : candidates.length ? 'LOOK    ' : 'NOTHING '} ${item.kind} ${item.id} "${item.name}"${mine ? ` -> ${spec.items[item.id].join(' ')}` : ''}`);
  if (!mine) for (const c of candidates) console.log(`           ${c.how === 'same' ? 'same name' : 'alike'}${c.fits ? '' : ', another type of lift'}: ${show(c)}`);
}
const matched = new Set(Object.values(spec.items).flat());
console.log('\n# Ours, matched to nothing');
for (const o of ours) if (!o.ways.some((w) => matched.has(w))) console.log(`${o.kind} ${show(o)}`);
console.log('\n# Matches to explain in the notes (Matched by hand), or to take out');
for (const d of doubts) console.log(`${d.id} "${d.name}": ${d.why} ${d.ways.join(' ')}`);
for (const e of errors) console.error(`FAILED ${e.id} "${e.name}": ${e.why} ${e.ways.join(' ')}`);
process.exit(errors.length ? 1 : 0);
