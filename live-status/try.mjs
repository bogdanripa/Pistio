// Runs a resort's connector against the resort's real site, exactly as the server does, and prints what skiers would see.
//   node live-status/try.mjs <area id>          look at it
//   node live-status/try.mjs <area id> --save   also keep the answers as fixture.json + expected.json, for check.mjs
// Look at the saved files before you commit them: they're public. Shorten long pages by hand, then run check.mjs --expect.

import { spawnSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { createLiveFetch } from '../server/livefetch.js';
import { loadConnector, readBoard } from '../server/liveparse.js';

const proxy = process.env.HTTPS_PROXY || process.env.https_proxy;
// Behind a proxy (Claude's containers) node has to be told to use it when it starts.
if (proxy && !process.env.NODE_USE_ENV_PROXY) {
  process.exit(spawnSync(process.execPath, process.argv.slice(1), { stdio: 'inherit', env: { ...process.env, NODE_USE_ENV_PROXY: '1' } }).status ?? 1);
}
const throughProxy = async (u, { method, headers, body }) => {
  const r = await fetch(u, { method, headers, body, redirect: 'manual', signal: AbortSignal.timeout(20000) });
  return { status: r.status, headers: Object.fromEntries(r.headers), body: Buffer.from(await r.arrayBuffer()) };
};

const [area, flag] = process.argv.slice(2);
if (!area) { console.error('usage: node live-status/try.mjs <area id> [--save]'); process.exit(2); }
const dir = fileURLToPath(new URL(`./resorts/${area}`, import.meta.url));
try {
  const c = loadConnector(dir, area);
  if (!c) throw new Error('no connector there yet');
  const t = Math.floor(Date.now() / 1000);
  const { responses, updatedAt, items } = await readBoard(c, { get: createLiveFetch(proxy ? { request: throughProxy } : {}), t });
  for (const i of items) console.log(`${i.kind.padEnd(5)} ${i.status.padEnd(9)} ${i.id} | ${i.name} | ${c.spec.items[i.id]?.join(' ') || 'NOT MATCHED'}`);
  for (const kind of ['lift', 'slope']) {
    const of = items.filter((i) => i.kind === kind);
    console.log(`${kind}s: ${of.filter((i) => i.status === 'open').length} of ${of.length} open, ${of.filter((i) => c.spec.items[i.id]?.length).length} matched to our map`);
  }
  console.log(`updated by ${c.spec.thirdParty || 'the resort'}: ${updatedAt ? new Date(updatedAt * 1000).toISOString() : 'not said'}`);
  for (const r of responses) console.log(`fetched ${r.url} (${r.body.length} characters)`);
  if (flag === '--save') {
    writeFileSync(`${dir}/fixture.json`, `${JSON.stringify({ t, responses }, null, 1)}\n`);
    writeFileSync(`${dir}/expected.json`, `${JSON.stringify({ updatedAt, items }, null, 1)}\n`);
    console.log('saved fixture.json and expected.json');
  }
} catch (e) { console.error(`FAILED ${e.message}`); process.exit(1); }
