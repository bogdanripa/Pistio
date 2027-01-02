// Resorts' live status connectors: loading them, running them, and checking what they say before anyone sees it.
//
// A connector is a folder live-status/resorts/<area id>/ with
// - connector.json: { area, name, source, thirdParty?, hosts, timeZone, closes?, hours? (one, or a list by part of the season), expect: { lifts, slopes }, items: { <operator's id>: [our way ids] } }
// - connector.js: two plain functions. requests(responses, ctx) says what to fetch next ([] when it has everything) and
//   read(responses, ctx) turns the answers into { updatedAt?, listDay?, items: [{ id, name, kind, status }] }. listDay ("2026-12-30"): the
//   day on a list that has no time. The connector says itself how old a list it still believes; skiers see the day, or its age.
// Claude writes them after reading web pages, so they run in a locked process (livechild.js) and never fetch anything themselves.

import { spawn } from 'node:child_process';
import crypto from 'node:crypto';
import { existsSync, lstatSync, readdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export const KINDS = ['lift', 'slope'];
export const STATUSES = ['open', 'closed', 'hold', 'scheduled', 'unknown'];
export const AREA_ID = /^[a-z0-9][a-z0-9-]{1,79}$/;
const HOST = /^(?=.{4,253}$)([a-z0-9]([a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,}$/;
const CHILD = fileURLToPath(new URL('./livechild.js', import.meta.url));
const ROUNDS = 4, MAX_REQUESTS = 10, MAX_OUT = 1024 * 1024, KILL_MS = 15000;

/** The connector or its source is at fault: [code] is bad_connector | bad_answer. */
export class ConnectorError extends Error {
  constructor(code, detail) { super(`${code}: ${detail}`); this.code = code; }
}
const bad = (why) => { throw new ConnectorError('bad_connector', why); };

const time = (s) => /^([01]\d|2[0-3]):[0-5]\d$/.test(s);
/** "08:30-16:30" -> { opens, closes }, or null. */
export const span = (s) => { const [opens, closes, more] = String(s).split('-'); return time(opens) && time(closes) && !more && opens < closes ? { opens, closes } : null; };
/** The hours of [spec] on [date]: its only ones, or of several parts of the season, in order, the first that hasn't ended (else the last). Null without any. */
export const hoursOn = (spec, date) => { const all = [spec?.hours ?? []].flat(); return all.find((h) => date <= h.until) ?? all.at(-1) ?? null; };
const zone = (tz) => { try { return !!new Intl.DateTimeFormat('en', { timeZone: tz }); } catch { return false; } };

/** Throws unless [spec], a connector.json, is one for [area]. */
export function checkSpec(spec, area) {
  if (!spec || typeof spec !== 'object' || spec.area !== area || !AREA_ID.test(area)) bad('area');
  if (typeof spec.name !== 'string' || !spec.name || spec.name.length > 80) bad('name');
  if (!Array.isArray(spec.hosts) || !spec.hosts.length || spec.hosts.length > 5 || !spec.hosts.every((h) => typeof h === 'string' && HOST.test(h))) bad('hosts');
  let source; try { source = new URL(spec.source); } catch { bad('source'); }
  if (source.protocol !== 'https:') bad('source');
  // Not the resort's own board: whose it is, in the words skiers will see.
  if (spec.thirdParty !== undefined && (typeof spec.thirdParty !== 'string' || !spec.thirdParty.trim() || spec.thirdParty.length > 60)) bad('thirdParty');
  if (typeof spec.timeZone !== 'string' || !zone(spec.timeZone)) bad('timeZone');
  if (spec.closes !== undefined && !time(spec.closes)) bad('closes');
  if (spec.hours !== undefined) {
    const all = [spec.hours].flat();
    if (!all.length || all.length > 12) bad('hours');
    all.forEach((h, i) => {
      const { area: usual, lifts = {}, until } = h || {};
      if (!span(usual) || !lifts || typeof lifts !== 'object' || !Object.values(lifts).every(span) || !/^20\d\d-\d\d-\d\d$/.test(until) || (i && until <= all[i - 1].until)) bad('hours');
    });
  }
  if (!KINDS.every((k) => Number.isInteger(spec.expect?.[`${k}s`]) && spec.expect[`${k}s`] >= 0) || spec.expect.lifts + spec.expect.slopes < 1) bad('expect');
  const items = spec.items && typeof spec.items === 'object' && !Array.isArray(spec.items) ? Object.entries(spec.items) : bad('items');
  if (items.length > 2000 || !items.every(([, w]) => Array.isArray(w) && w.length <= 200 && w.every((x) => /^osm-way-\d{1,15}$/.test(x)))) bad('items');
  return spec;
}

/** A regular file's text, or null. A link could point at anything on the server. */
export function plainFile(path, max = 512 * 1024) {
  if (!existsSync(path)) return null;
  const s = lstatSync(path);
  if (!s.isFile() || s.size > max) bad(`${path.split('/').at(-1)} is not a plain small file`);
  return readFileSync(path, 'utf8');
}

/** One folder's connector: { area, spec, code, version }, or null when it only has notes. */
export function loadConnector(dir, area) {
  if (!lstatSync(dir).isDirectory()) bad('not a folder');
  const json = plainFile(`${dir}/connector.json`), code = plainFile(`${dir}/connector.js`, 64 * 1024);
  if (json === null && code === null) return null;
  if (json === null || code === null) bad('connector.json and connector.js go together');
  let spec; try { spec = JSON.parse(json); } catch { bad('connector.json is not JSON'); }
  return { area, spec: checkSpec(spec, area), code, version: crypto.createHash('sha256').update(json).update('\0').update(code).digest('hex').slice(0, 12) };
}

/** Every connector, by area. A broken folder is left out and never stops the others. */
export function loadConnectors(root, log = console) {
  const all = new Map();
  if (!root || !existsSync(root)) return all;
  for (const area of readdirSync(root).filter((n) => AREA_ID.test(n))) {
    try { const c = loadConnector(`${root}/${area}`, area); if (c) all.set(area, c); } catch (e) { log.error(`live: connector ${area}`, e.message); }
  }
  return all;
}

/** Calls requests() or read() of [code] in the locked process. */
export function runConnector(code, call, input) {
  return new Promise((resolve, reject) => {
    const p = spawn(process.execPath, ['--permission', `--allow-fs-read=${CHILD}`, '--max-old-space-size=128', CHILD], { env: {}, cwd: '/', stdio: ['pipe', 'pipe', 'ignore'] });
    let out = '', done = false;
    const end = (f, v) => { if (!done) { done = true; clearTimeout(timer); p.kill('SIGKILL'); f(v); } };
    const fail = (why) => end(reject, new ConnectorError('bad_connector', why));
    const timer = setTimeout(() => fail('took too long'), KILL_MS);
    p.stdout.setEncoding('utf8');
    p.stdout.on('data', (d) => { out += d; if (out.length > MAX_OUT) fail('said too much'); });
    p.on('error', (e) => fail(e.message)); p.stdin.on('error', () => {});
    p.on('close', () => {
      if (done) return;
      try {
        const r = JSON.parse(out);
        if (typeof r.value !== 'string') return fail(`${call}: ${String(r.error).slice(0, 300)}`);
        end(resolve, JSON.parse(r.value));
      } catch { fail(`${call} stopped without an answer`); }
    });
    p.stdin.end(JSON.stringify({ code, call, input }));
  });
}

const clean = (s, max) => (typeof s === 'string' ? s.replace(/[\x00-\x1f\x7f]/g, ' ').trim().slice(0, max) : '');

/** What read() returned, checked and tidied: { updatedAt (epoch s or null), listDay (only when it's not today), items }. Throws bad_answer rather than show half a board. */
export function checkAnswer(answer, spec, t) {
  const no = (why) => { throw new ConnectorError('bad_answer', why); };
  if (!answer || !Array.isArray(answer.items) || !answer.items.length || answer.items.length > 2000) no('no items');
  const seen = new Set();
  const items = answer.items.map((i) => {
    const id = clean(i?.id, 120), name = clean(i?.name, 120);
    if (!id || !name) no('an item without id or name');
    if (!KINDS.includes(i.kind) || !STATUSES.includes(i.status)) no(`${id}: kind ${clean(String(i.kind), 20)}, status ${clean(String(i.status), 20)}`);
    if (seen.has(id)) no(`${id} is there twice`);
    seen.add(id);
    return { id, name, kind: i.kind, status: i.status };
  });
  for (const k of KINDS) {
    const n = items.filter((i) => i.kind === k).length;
    if (n < spec.expect[`${k}s`] / 2) no(`${n} ${k}s where ${spec.expect[`${k}s`]} are expected`);
  }
  if (items.every((i) => i.status === 'unknown')) no('every status is unknown');
  let updatedAt = null;
  if (answer.updatedAt !== undefined && answer.updatedAt !== null) {
    updatedAt = Date.parse(answer.updatedAt) / 1000;
    if (!Number.isFinite(updatedAt) || updatedAt > t + 6 * 3600 || !/(Z|[+-]\d\d:?\d\d)$/.test(answer.updatedAt)) no('updatedAt is not a past time with its zone');
  }
  let listDay = null;
  if (answer.listDay !== undefined && answer.listDay !== null) {
    const day = /^20\d\d-\d\d-\d\d$/.test(answer.listDay) ? Date.parse(`${answer.listDay}T12:00:00Z`) / 1000 : NaN;
    if (!Number.isFinite(day) || updatedAt !== null) no('listDay is a day, and only without updatedAt');
    // Builds of the app that don't know listDay show an age: that of the day's noon.
    if (answer.listDay < contextAt(t, spec.timeZone).localDate) { listDay = answer.listDay; updatedAt = day; }
  }
  return { updatedAt, ...(listDay && { listDay }), items };
}

/** What a connector is told about now. */
export function contextAt(t, tz) {
  const p = Object.fromEntries(new Intl.DateTimeFormat('en-CA', { timeZone: tz, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
    .formatToParts(new Date(t * 1000)).map((x) => [x.type, x.value]));
  return { now: new Date(t * 1000).toISOString(), localDate: `${p.year}-${p.month}-${p.day}`, localTime: `${p.hour}:${p.minute}` };
}

/** Fetches and reads one resort's board: { updatedAt, items, responses }. Throws FetchError or ConnectorError. */
export async function readBoard({ spec, code }, { get, t }) {
  const ctx = contextAt(t, spec.timeZone), responses = [];
  for (let round = 0; ; round++) {
    const asks = await runConnector(code, 'requests', { responses, ctx });
    if (!Array.isArray(asks)) throw new ConnectorError('bad_connector', 'requests() must return a list');
    if (!asks.length) break;
    if (round >= ROUNDS || responses.length + asks.length > MAX_REQUESTS) throw new ConnectorError('bad_connector', 'too many requests');
    // One at a time: it's someone else's server.
    for (const ask of asks) responses.push(await get(ask, spec.hosts));
  }
  if (!responses.length) throw new ConnectorError('bad_connector', 'requests() asked for nothing');
  return { ...checkAnswer(await runConnector(code, 'read', { responses, ctx }), spec, t), responses };
}
