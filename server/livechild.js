// Runs one function of a resort's connector, in a process of its own (liveparse.js starts it): no files, no environment, no
// other processes, and inside a context that has nothing but plain JavaScript. JSON in on stdin, JSON out on stdout.

import vm from 'node:vm';

/** What every connector can use besides plain JavaScript. */
const HELPERS = `
/** The text of a piece of HTML: no tags, entities decoded, spaces tidied. */
function text(html) {
  const names = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ' };
  return String(html).replace(/<(script|style)[\\s\\S]*?<\\/\\1>/gi, ' ').replace(/<[^>]*>/g, ' ')
    .replace(/&(#x?[0-9a-f]+|\\w+);/gi, (all, e) => {
      if (e[0] !== '#') return names[e.toLowerCase()] ?? all;
      const n = /^#x/i.test(e) ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10);
      return n > 0 && n < 0x110000 ? String.fromCodePoint(n) : all;
    }).replace(/\\s+/g, ' ').trim();
}`;

const chunks = [];
for await (const c of process.stdin) chunks.push(c);
const { code, call, input } = JSON.parse(Buffer.concat(chunks).toString('utf8'));
let out;
try {
  const context = vm.createContext(Object.create(null), { codeGeneration: { strings: false, wasm: false } });
  // Data goes in and comes out as text, so the connector never holds an object of this process.
  const script = `"use strict";${HELPERS}\n${code}\n;(() => { const { responses, ctx } = JSON.parse(${JSON.stringify(JSON.stringify(input))}); return JSON.stringify(${call === 'read' ? 'read' : 'requests'}(responses, ctx)); })()`;
  const value = vm.runInContext(script, context, { timeout: 5000, filename: 'connector.js' });
  out = typeof value === 'string' ? { value } : { error: 'returned nothing' };
} catch (e) {
  let why = 'failed';
  try { why = `${e.name}: ${e.message}`.slice(0, 300); } catch { /* an error made to be unreadable */ }
  out = { error: why };
}
process.stdout.write(JSON.stringify(out));
