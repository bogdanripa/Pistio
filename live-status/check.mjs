// Checks everything the routine may change, without the network. The workflow runs main's copy of this file on a pull
// request before it merges it (.github/workflows/live-status.yml), so a pull request can't loosen its own checks.
//   node live-status/check.mjs [area id ...]            all resorts, or these
//   node live-status/check.mjs <area id> --expect       writes expected.json from fixture.json (after shortening it)

import { existsSync, lstatSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { AREA_ID, checkAnswer, contextAt, loadConnector, runConnector } from '../server/liveparse.js';

/** What a resort's folder may hold, and how big (bytes). */
const FILES = { 'notes.md': 16e3, 'connector.json': 200e3, 'connector.js': 40e3, 'fixture.json': 400e3, 'expected.json': 200e3 };
/** Things that look like a secret: a job's, Anthropic's, GitHub's, a sign-in token, a private key. */
const SECRET = /plj_[\w-]{20}|sk-ant-[\w-]{10}|gh[pousr]_\w{20}|github_pat_\w{20}|eyJ[\w-]{20,}\.eyJ[\w-]{10,}|-----BEGIN [A-Z ]*PRIVATE KEY/;

async function readFixture(dir, c) {
  const { t, responses } = JSON.parse(readFileSync(`${dir}/fixture.json`, 'utf8'));
  if (!Number.isFinite(t) || !Array.isArray(responses) || !responses.length) throw new Error('fixture.json needs t and responses');
  const ctx = contextAt(t, c.spec.timeZone);
  const asks = await runConnector(c.code, 'requests', { responses: [], ctx });
  if (!Array.isArray(asks) || !asks.length) throw new Error('requests() asks for nothing at the start');
  const more = await runConnector(c.code, 'requests', { responses, ctx });
  if (!Array.isArray(more) || more.length) throw new Error('requests() still wants more after the fixture\'s answers');
  return checkAnswer(await runConnector(c.code, 'read', { responses, ctx }), c.spec, t);
}

/** What's wrong in [root] (the live-status folder): a list of messages, empty when all is well. */
export async function problems(root, only = []) {
  const out = [];
  const guide = `${root}/ROUTINE.md`;
  if (existsSync(guide)) {
    const s = lstatSync(guide);
    if (!s.isFile() || s.size > 24e3) out.push('ROUTINE.md must be a plain file under 24 KB');
    else if (SECRET.test(readFileSync(guide, 'utf8'))) out.push('ROUTINE.md: something that looks like a secret');
  }
  for (const area of readdirSync(`${root}/resorts`).filter((n) => n !== 'README.md' && (!only.length || only.includes(n)))) {
    const dir = `${root}/resorts/${area}`;
    try {
      if (!AREA_ID.test(area) || !lstatSync(dir).isDirectory()) throw new Error('not a resort\'s folder');
      const names = readdirSync(dir);
      for (const n of names) {
        const s = lstatSync(`${dir}/${n}`);
        if (!Object.hasOwn(FILES, n) || !s.isFile() || s.size > FILES[n]) throw new Error(`${n}: unknown, not a plain file, or too big`);
        if (SECRET.test(readFileSync(`${dir}/${n}`, 'utf8'))) throw new Error(`${n}: something that looks like a secret`);
      }
      if (!names.includes('notes.md')) throw new Error('notes.md is missing');
      const c = loadConnector(dir, area);
      if (!c) { if (names.length > 1) throw new Error('fixtures without a connector'); continue; }
      const got = await readFixture(dir, c), want = JSON.parse(readFileSync(`${dir}/expected.json`, 'utf8'));
      if (JSON.stringify(got) !== JSON.stringify(want)) throw new Error('the fixture doesn\'t give expected.json');
      const ids = new Set(got.items.map((i) => i.id)), stray = Object.keys(c.spec.items).filter((id) => !ids.has(id));
      if (stray.length) throw new Error(`matched but not on the board: ${stray.slice(0, 5).join(', ')}`);
      const ways = Object.values(c.spec.items).flat(), twice = ways.filter((w, i) => ways.indexOf(w) !== i);
      if (twice.length) throw new Error(`matched to more than one on the board: ${twice.slice(0, 5).join(', ')}`);
      // Nothing is left out quietly.
      const notes = readFileSync(`${dir}/notes.md`, 'utf8'), silent = got.items.filter((i) => !c.spec.items[i.id]?.length && !notes.includes(i.name));
      if (silent.length) throw new Error(`not matched and not in the notes: ${silent.slice(0, 5).map((i) => i.name).join(', ')}`);
    } catch (e) { out.push(`${area}: ${e.message}`); }
  }
  return out;
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const root = fileURLToPath(new URL('.', import.meta.url)).replace(/\/$/, ''), args = process.argv.slice(2), areas = args.filter((a) => !a.startsWith('--'));
  if (args.includes('--expect')) {
    const dir = `${root}/resorts/${areas[0]}`;
    writeFileSync(`${dir}/expected.json`, `${JSON.stringify(await readFixture(dir, loadConnector(dir, areas[0])), null, 1)}\n`);
  }
  const found = await problems(root, areas);
  for (const p of found) console.error(`FAILED ${p}`);
  if (!found.length) console.log('all good');
  process.exit(found.length ? 1 : 0);
}
