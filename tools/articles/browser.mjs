// A headless Chromium: Playwright's if it's installed here, else playwright-core with the machine's own Chrome.

import { execFileSync } from 'node:child_process';
import { createRequire } from 'node:module';

export async function browser() {
  const from = [import.meta.url];
  try { from.push(`${execFileSync('npm', ['root', '-g'], { encoding: 'utf8' }).trim()}/x.js`); } catch { /* no npm: the local ones will do */ }
  for (const at of from) for (const name of ['playwright', 'playwright-core']) {
    let kit;
    try { kit = createRequire(at)(name); } catch { continue; }
    return kit.chromium.launch(name === 'playwright-core' ? { channel: 'chrome' } : {});
  }
  throw new Error('no Playwright here: npm install --no-save playwright-core, on a machine with Chrome');
}
