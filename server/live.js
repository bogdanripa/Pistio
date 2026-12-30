// What the resort itself says is open: slopes and lifts, from its own live board (issue 217).
//
// - The server reads a resort's board only while skiers are there: every 15 minutes from 7:00 to 9:30 local time with someone
//   on the mountain or staying in the resort, every 30 minutes the rest of the day and night with someone on the mountain,
//   and once about half an hour after the lifts close with someone staying there.
// - Someone looking at a resort from elsewhere, between 7:00 and 18:00 there, also gets it read when the last read is half an hour
//   old, but only where we know how: it never calls the routine. Nobody there and nobody looking: no requests.
// - How to read a board is a connector (liveparse.js) in live-status/resorts/. When a resort with skiers has none, or it broke,
//   a job is written down and the Claude routine is called (LIVE_ROUTINE_URL, LIVE_ROUTINE_TOKEN). The routine follows
//   live-status/ROUTINE.md and sends a pull request; a workflow checks and merges it.
// - When the resort's own board is closed to us, a third party's may be read (thirdParty: its name). Skiers see whose it is
//   and how old (or that its age isn't known). It counts for routing like the resort's own (Bogdan, 2026-12-24: we rely on what we have).
// - What a board says goes together with the hours and with rides when an app asks (shownNow): boards often still say "open" at night.
// - Each call carries a secret made for that one job. It reads the job and reports on it, nothing else, and it's worthless
//   once the job is over. We keep only its hash.
// - No loops: after a failed run the resort waits 6 hours, then a day; after three in a row, two weeks. A resort that says no
//   (blocked) or has no board (unsupported) waits a month. And then only if skiers are there.

import crypto from 'node:crypto';
import { liveArea } from './areaids.js';
import { HERE_S } from './conditions.js';
import { reliable } from './briefing.js';
import { closedIn, wayName } from './closedways.js';
import { TEST_PREFIX, worldSql } from './testaccounts.js';
import { createRateLimiter } from './testflight.js';
import { ConnectorError, contextAt, readBoard, span } from './liveparse.js';
import { createLiveFetch } from './livefetch.js';
import { auditMatches, knownClosed } from './livematch.js';
import { doubtedLifts } from './livereach.js';

export const LIVE_SCHEMA = `
CREATE TABLE IF NOT EXISTS live_areas (
  area text PRIMARY KEY,
  tz text,
  last_try double precision,
  last_ok double precision,
  closing_day text,
  retry_after double precision,
  failures integer NOT NULL DEFAULT 0,
  first_failure double precision,
  last_error text,
  version text,
  snapshot jsonb,
  closures jsonb NOT NULL DEFAULT '{}',
  failed_runs integer NOT NULL DEFAULT 0,
  wait_until double precision
);
ALTER TABLE live_areas ADD COLUMN IF NOT EXISTS ridden jsonb NOT NULL DEFAULT '{}';
ALTER TABLE live_areas ADD COLUMN IF NOT EXISTS here_at double precision;
CREATE TABLE IF NOT EXISTS live_jobs (
  id bigserial PRIMARY KEY,
  area text NOT NULL,
  kind text NOT NULL CHECK (kind IN ('area_requested', 'area_not_working')),
  reason text NOT NULL,
  status text NOT NULL DEFAULT 'queued' CHECK (status IN ('queued', 'running', 'merging', 'done', 'failed', 'blocked', 'unsupported', 'cancelled')),
  skiers integer NOT NULL,
  version text,
  created_at double precision NOT NULL,
  call_at double precision NOT NULL,
  calls integer NOT NULL DEFAULT 0,
  started_at double precision,
  lease_until double precision,
  secret_hash text,
  session_url text,
  note text,
  pr integer,
  ended_at double precision
);
CREATE UNIQUE INDEX IF NOT EXISTS live_jobs_open ON live_jobs (area) WHERE status IN ('queued', 'running', 'merging');
`;

export const MORNING_S = 15 * 60, DAY_S = 30 * 60;
/** Three failed checks over at least this long before a connector that can't reach its source counts as broken. */
const FAILURES = 3, FAILING_S = 15 * 60;
/** Someone looking from elsewhere: the hours (there) in which that has a board read, and how long they wait for it: Campiglio takes 10 s, and the
 *  app gives up after 15. */
const LOOK = { from: 7 * 60, to: 18 * 60 }, LOOK_WAIT_MS = 12000;
/** A closed slope or lift stays closed for routing this long after the resort last said so (as in community.js). */
export const CLOSURE_S = 3 * 3600;
/** A board that says it was last updated longer ago than this isn't live. */
const STALE_S = 12 * 3600;
/** How long after failed runs 1, 2 and 3 (and later ones) before the next. */
export const WAITS_S = [6 * 3600, 24 * 3600, 14 * 86400];
const NO_BOARD_WAIT_S = 30 * 86400;
/** What the routine may cost us: runs at the same time and a day, and how long one may take. */
const MAX_RUNNING = 2, MAX_DAILY = 10, LEASE_S = 3600, MAX_RUN_S = 3 * 3600, MERGE_S = 24 * 3600;
/** Our pretend skiers count as skiers here (POST /api/auth/test, slot "live1"). Other test and review accounts don't. */
const PRETEND = `${TEST_PREFIX}live`;
const SKIER = `(${worldSql('user_id')} = 'real' OR user_id LIKE '${PRETEND}%')`;

/**
 * Ski areas made of others in our catalog, too big for a published map and a status of their own (validBox): whoever is there may be at
 * any of [parts], so each of those is read, and the answer is theirs put together. Written by hand: some boxes in the catalog are just too wide.
 * Ski amadé: Snow Space, Shuttleberg, Zauchensee, Radstadt-Altenmarkt, Filzmoos, Schladming-Dachstein, Hochkönig, Großarl-Dorfgastein
 * and Gastein's three. Dolomiti Superski: Cortina, Kronplatz, Alta Badia, Val Gardena, Seiser Alm, Val di Fassa, Carezza, Arabba,
 * Marmolada, Drei Zinnen, Latemar, Cermis, San Martino, Gitschberg, Plose, San Pellegrino, Lusia, Civetta.
 * Planai, Flachau, Lagazuoi and other areas inside one of these aren't listed again.
 */
const GROUPS = {
  'ska-53a8bb068a': { tz: 'Europe/Vienna', parts: ['ska-ebc3833ff7', 'ska-95848269aa', 'ska-c1bb413462', 'ska-6d993fe595', 'ska-f9f0996b40', 'ska-1fd29b0215', 'ska-31ba9e7c28',
    'ska-fc89413ef2', 'ska-8ebbe708c3', 'ska-b6b13fdcf2', 'ska-44685c4951'] },
  'ska-e7e3d13c43': { tz: 'Europe/Rome', parts: ['ska-56ced770e4', 'ska-0295b1657f', 'ska-04d84a3789', 'ska-fca6e2a279', 'ska-dcb15d6d85', 'ska-9b2093b6f5', 'ska-4962137f68',
    'ska-ab79617040', 'ska-a848fe66f4', 'ska-3768b8c925', 'ska-748fee00e4', 'ska-6cec3bb376', 'ska-11b4273361', 'ska-6ff57b9fc9', 'ska-525c3d6dae', 'ska-26affab63c', 'ska-4984dcad2a', 'ska-00e3880c19'] },
};
const groupOf = (id) => (Object.hasOwn(GROUPS, id) ? GROUPS[id] : null);
/**
 * The other way round: ski areas of our catalog that lie inside a bigger one whose board has them all. They have no connector. Their
 * status is the bigger one's, only what is on their own map (onMapOf), and whoever is there has the bigger one's board read.
 * Les 3 Vallées: Courchevel, Méribel, Val Thorens, Val Thorens - Orelle and Orelle. Zermatt - Breuil-Cervinia: Valtournenche.
 * Val di Fassa: Belvedere - Col Rodella - Passo Pordoi, Buffaure - Ciampac and Vigo di Fassa - Ciampedie.
 */
const INSIDE = { 'ska-23365b5cea': 'ska-68b126bc31', 'ska-e13d9d82f7': 'ska-68b126bc31', 'ska-b66cd0bd82': 'ska-68b126bc31', 'ska-3ab7375c47': 'ska-68b126bc31', 'ska-13ba869607': 'ska-68b126bc31',
  'ska-097fee0cf5': 'ska-fc76f378a2', 'ska-ae637e469a': 'ska-9b2093b6f5', 'ska-3bfbf3fc95': 'ska-9b2093b6f5', 'ska-8ff7c34b93': 'ska-9b2093b6f5' };
const wholeOf = (id) => (Object.hasOwn(INSIDE, id) ? INSIDE[id] : null);
/** The areas with a status of their own that [id] stands for. */
export const partsOf = (id) => groupOf(id)?.parts ?? [wholeOf(id) ?? liveArea(id)];

/** Of a bigger area's [status], what is on the map with [ways] (way id -> tags); null when that is nothing. */
export function onMapOf(status, ways) {
  const items = status.items.filter((i) => i.ways.some((w) => ways.has(Number(w.replace('osm-way-', '')))));
  const count = (kind) => { const of = items.filter((i) => i.kind === kind); return { open: of.filter((i) => i.status === 'open').length, total: of.length, mapped: of.length }; };
  return items.length ? { ...status, items, lifts: count('lift'), slopes: count('slope') } : null;
}
/** A ski day whose start we hear of up to this much later is most likely still going on: phones send their logs once they have signal. */
const DAY_LATE_S = 4 * 3600;
/** As old as an answer may be for the apps to go by it (LiveBoard.GOOD_FOR in shared/). */
const GOOD_FOR_S = 3 * 3600;

const hash = (s) => crypto.createHash('sha256').update(s).digest('hex');
const minutesOf = (hhmm) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3));

/**
 * Why the board should be read now: 'morning' | 'day' | 'closing', or null. [mountain], [town]: how many people are there;
 * [local]: { localDate, localTime }; [closes]: when the lifts close, if known; [settled]: from when a list without a time counts as
 * today's (settledAt), so one that couldn't be believed in the morning is read once more; [row]: the area's live_areas row.
 */
export function dueNow({ t, local, mountain, town, closes = null, settled = null, row = {} }) {
  if (row.retry_after > t) return null;
  const at = minutesOf(local.localTime), since = row.last_try ? t - row.last_try : Infinity;
  const morning = at >= 7 * 60 && at < 9 * 60 + 30;
  // The sweep runs every minute: up to 30 s early keeps 7:00, 7:15, 7:30 from sliding.
  if ((mountain || (morning && town)) && since >= (morning ? MORNING_S : DAY_S) - 30) return morning ? 'morning' : 'day';
  if (town && settled !== null && row.snapshot?.carried && at >= settled && (!closes || at < minutesOf(closes)) && since >= DAY_S - 30) return 'settled';
  if (closes && town && row.closing_day !== local.localDate) {
    const after = at - minutesOf(closes);
    if (after >= 30 && after < 60) return since >= MORNING_S ? 'closing' : null;
  }
  return null;
}

/** The closures in force: { id: until }. A newer open ends one, closed or on hold renews it, silence leaves it as it was. */
export function closuresAfter(before, items, t, stale = false) {
  const now = Object.fromEntries(Object.entries(before || {}).filter(([, until]) => until > t));
  if (stale) return now;
  for (const i of items) {
    if (i.status === 'open') delete now[i.id];
    else if (i.status === 'closed' || i.status === 'hold') now[i.id] = t + CLOSURE_S;
  }
  return now;
}

/** A ride counts against a board that gives no time and was read up to this much later: such boards lag. */
const RIDE_S = 3600;
/** A board read this many minutes before opening speaks for the day. */
const EARLY_MIN = 15;

/**
 * What to show and leave out of routes at [t]: the [snapshot]'s items with { closedUntil?, opens?, riddenAt? }.
 * - A real ride ([ridden]: item id -> when) opens a lift again, until a newer word from the board.
 * - Outside its [hours] a lift is closed, unless the resort itself said open after closing time: an evening session. A slope has no
 *   hours of its own: its "open" from the day just isn't known any more. A board can keep the day's "open" for a while under a time
 *   that moves on by itself, so that word only counts once the board has closed at least half of the lifts whose day is over.
 * - From a third party that gives no time, lifts that said open yesterday are only believed once one of them changed today, or the
 *   morning is well on its way (carriedOver).
 * - A lift listed as closed that an open slope needs (doubted, livereach.js) isn't known: the list contradicts itself.
 * - An open from well before today's opening isn't today's. Read in the last quarter of an hour before, it counts: the next read is
 *   as far away, and a lift would be "not known" just when people get on it.
 * - A board read outside opening hours with not one lift (or slope) open says it's night, not that anything is closed today.
 */
export function shownNow({ snapshot, closures, ridden = {}, hours = null, tz, t }) {
  const now = contextAt(t, tz), checked = contextAt(snapshot.checkedAt, tz), said = snapshot.updatedAt && !snapshot.thirdParty ? contextAt(snapshot.updatedAt, tz) : null;
  const known = hours && now.localDate <= hours.until ? hours : null;
  const day = known && span(known.area), atNight = day && (checked.localTime < day.opens || checked.localTime >= day.closes);
  const night = (kind) => atNight && !snapshot.items.some((i) => i.kind === kind && i.status === 'open'), asleep = { lift: night('lift'), slope: night('slope') };
  const over = known && said?.localDate === now.localDate ? snapshot.items.filter((i) => i.kind === 'lift' && said.localTime >= (span(known.lifts?.[i.id]) || day).closes) : [];
  const evening = over.length > 0 && over.filter((i) => i.status !== 'open').length * 2 >= over.length;
  return snapshot.items.map(({ doubted, openOn: _, ...i }) => {
    const rode = i.kind === 'lift' && ridden[i.id] > (snapshot.updatedAt ?? snapshot.checkedAt - RIDE_S) && t - ridden[i.id] < CLOSURE_S ? ridden[i.id] : null;
    const h = known && span((i.kind === 'lift' && known.lifts?.[i.id]) || known.area);
    const out = { ...i };
    if (snapshot.carried && i.kind === 'lift' && i.status === 'open') out.status = 'unknown';
    if (rode && out.status !== 'open') Object.assign(out, { status: 'open', riddenAt: rode });
    else if (asleep[i.kind]) { if (i.status !== 'unknown') out.status = 'unknown'; }
    else if (doubted) out.status = 'unknown';
    else if (closures[i.id] > t) out.closedUntil = closures[i.id];
    const extended = h && evening && said.localTime >= h.closes;
    if (h && (now.localTime < h.opens || now.localTime >= h.closes) && !extended && !(rode && contextAt(rode, tz).localTime >= h.closes)) {
      if (i.kind === 'lift') Object.assign(out, { status: 'closed', opens: h.opens });
      else if (out.status === 'open') out.status = 'unknown';
    } else if (out.status === 'open' && !rode && (checked.localDate !== now.localDate || (h && minutesOf(checked.localTime) < minutesOf(h.opens) - EARLY_MIN))) out.status = 'unknown';
    return out;
  });
}

/**
 * Whether a list without a time may still be yesterday's. Lifts start anew each morning, so when not one of them says anything else
 * than on the day before, nobody may have looked at them yet. The first change of the day shows that someone has. On many days the
 * same lifts run as the day before and nothing ever changes: from [settled] on, the list counts as today's (Sinaia, 2026-12-26).
 */
export function carriedOver(before, items, t, tz, settled) {
  if (!before || minutesOf(contextAt(t, tz).localTime) >= settled) return false;
  const was = new Map(before.items.filter((i) => i.kind === 'lift').map((i) => [i.id, i.status]));
  if (items.some((i) => i.kind === 'lift' && was.has(i.id) && was.get(i.id) !== i.status)) return false;
  return contextAt(before.checkedAt, tz).localDate !== contextAt(t, tz).localDate || !!before.carried;
}

/** Minutes after midnight from when a list without a time counts as today's: an hour and a half after the lifts open. */
export function settledAt(spec) {
  const day = spec.hours && span(spec.hours.area);
  return minutesOf(day?.opens ?? '08:30') + 90;
}

/**
 * One status for a group out of its parts' ([{ area, status }], as for one area). The apps judge a status as a whole, by one age: so
 * what a part said too long ago is "not known" here, and the age is that of the oldest part that still counts.
 */
export function together(parts, t) {
  const fresh = parts.filter(({ status: s }) => !s.stale && t - s.checkedAt <= GOOD_FOR_S && contextAt(s.checkedAt, s.tz).localDate === contextAt(t, s.tz).localDate);
  const told = fresh.length ? fresh : parts, main = told.toSorted((a, b) => b.status.items.length - a.status.items.length)[0].status;
  const all = parts.toSorted((a, b) => fresh.includes(b) - fresh.includes(a)).flatMap((p) => p.status.items.map((i) => ({ ...i, id: `${p.area}:${i.id}`, ...(fresh.includes(p) || i.closedUntil || i.opens ? {} : { status: 'unknown' }) })));
  // Maps overlap, so two parts can have the same lift: told once, by the part that knows best.
  const twin = (a, b) => a.kind === b.kind && a.name === b.name && a.ways.some((w) => b.ways.includes(w));
  const items = all.filter((i, n) => !all.slice(0, n).some((o) => twin(o, i)));
  const count = (kind) => { const of = items.filter((i) => i.kind === kind); return { open: of.filter((i) => i.status === 'open').length, total: of.length, mapped: of.filter((i) => i.ways.length).length }; };
  const timed = parts.filter((p) => p.status.hours), days = timed.map((p) => span(p.status.hours.area)), others = new Set(told.map((p) => p.status.thirdParty).filter(Boolean));
  const hours = timed.length ? {
    area: `${days.map((d) => d.opens).sort()[0]}-${days.map((d) => d.closes).sort().at(-1)}`,
    // The group's day is the longest of its parts', so every lift says its own.
    lifts: Object.fromEntries(timed.flatMap((p) => p.status.items.filter((i) => i.kind === 'lift').map((i) => [`${p.area}:${i.id}`, p.status.hours.lifts?.[i.id] ?? p.status.hours.area]))),
    until: timed.map((p) => p.status.hours.until).sort()[0],
  } : null;
  return {
    source: main.source, thirdParty: [...others].join(', ') || null, updatedAt: told.some((p) => p.status.updatedAt === null) ? null : Math.min(...told.map((p) => p.status.updatedAt)),
    checkedAt: Math.min(...told.map((p) => p.status.checkedAt)), stale: !fresh.length, tz: main.tz, hours, lifts: count('lift'), slopes: count('slope'), failing: parts.some((p) => p.status.failing), items,
  };
}

/** The call to the routine's own address. Answers its session's address; throws with .status when it said no. */
export function createRoutine(env, fetchImpl = fetch) {
  const url = env.LIVE_ROUTINE_URL, token = env.LIVE_ROUTINE_TOKEN;
  if (!url || !token) return null;
  if (!/^https:\/\/api\.anthropic\.com\/v1\/claude_code\/routines\/[\w-]+\/fire$/.test(url)) { console.error('live: LIVE_ROUTINE_URL is not a routine address'); return null; }
  return async (text) => {
    const r = await fetchImpl(url, {
      method: 'POST', signal: AbortSignal.timeout(30000), redirect: 'error', body: JSON.stringify({ text }),
      headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', 'anthropic-version': '2023-06-01', 'anthropic-beta': 'experimental-cc-routine-2026-04-01' },
    });
    if (!r.ok) throw Object.assign(new Error(`routine ${r.status}`), { status: r.status });
    return (await r.json().catch(() => ({}))).claude_code_session_url || null;
  };
}

export function liveRoutes({ q, HttpError, readJson, str, now, env = {}, connectors = new Map(), boxes = new Map(), maps = null, resorts, weather = async () => null,
  notifyAdmin = async () => {}, onRead = () => {}, get = createLiveFetch(), routine = createRoutine(env), limit = createRateLimiter({ max: 120, windowMs: 3600 * 1000 }) }) {
  const record = (event, data) => console.log(JSON.stringify({ category: 'live', event, ...data }));
  const api = env.LIVE_API || 'https://pistioapp.com/api/live/job';
  const middle = (area) => { const [a, b, c, d] = boxes.get(area); return { lat: Number(((a + c) / 2).toFixed(4)), lon: Number(((b + d) / 2).toFixed(4)) }; };

  /** Who is where: area -> { mountain, town, tz, group? }. Counts only, and only ski areas of our catalog. [group]: nobody is known to
   *  be right there, only somewhere in that group. */
  async function skiers(t) {
    const out = new Map();
    const at = (area) => { if (!out.has(area)) out.set(area, { mountain: 0, town: 0, tz: null }); return out.get(area); };
    /** Calls [note] with the entry of the area [id], or of every part of the group [id]. */
    const each = (id, note) => {
      const group = groupOf(id);
      for (const area of partsOf(id)) {
        if (!boxes.has(area)) continue;
        const isNew = !out.has(area), who = at(area);
        if (group && isNew) Object.assign(who, { group: id, tz: group.tz }); else if (!group) delete who.group;
        note(who);
      }
    };
    const here = await q(`SELECT area, count(*)::int AS n FROM locations WHERE area IS NOT NULL AND NOT paused AND day_start IS NOT NULL
      AND greatest(updated_at, coalesce(seen_at, 0)) > $1 AND NOT (lat = 0 AND lon = 0) AND ${SKIER} GROUP BY area`, [t - HERE_S]);
    for (const r of here.rows) each(r.area, (who) => { who.mountain += r.n; });
    // Skiers nobody can see live send no position, only that someone is at this ski area (GET /api/live with here=1, or a ski day that starts).
    for (const r of (await q('SELECT area FROM live_areas WHERE here_at > $1', [t - HERE_S])).rows) each(r.area, (who) => { who.mountain ||= 1; });
    for (const s of (await q(`SELECT area, tz, monitored, seen_at FROM resort_stays WHERE seen_at > $1 AND ${SKIER}`, [t - 36 * 3600])).rows) {
      if (reliable(s, t)) each(s.area, (who) => { who.town++; who.tz = s.tz; });
    }
    return out;
  }

  /** The area's time zone: the connector's, a stay's, or what the weather service says for its middle. */
  async function zoneOf(area, row, there) {
    const known = connectors.get(area)?.spec.timeZone || row.tz || there.tz;
    if (known) return known;
    const w = await weather(middle(area)).catch(() => null);
    return w?.compare?.tz || null;
  }

  // --- Jobs for the routine -------------------------------------------------------------------------

  /** Writes a job down unless the area has an open one or is waiting. */
  async function want(area, kind, reason, row, count, t) {
    // Nobody there, only someone looking from elsewhere: a repair can wait for skiers.
    if (row.wait_until > t || !count) return;
    const r = await q(`INSERT INTO live_jobs (area, kind, reason, skiers, version, created_at, call_at) VALUES ($1, $2, $3, $4, $5, $6, $6)
      ON CONFLICT (area) WHERE status IN ('queued', 'running', 'merging') DO NOTHING RETURNING id`, [area, kind, reason.slice(0, 500), count, connectors.get(area)?.version ?? null, t]);
    if (r.rowCount) record('job', { area, kind, id: r.rows[0].id });
  }

  /** Ends a job, once. A failed one makes the area wait longer each time; the third in a row tells us. */
  async function finish(job, status, t, { note = null } = {}) {
    const r = await q(`UPDATE live_jobs SET status = $2, ended_at = $3, secret_hash = NULL, note = coalesce($4, note)
      WHERE id = $1 AND status IN ('queued', 'running', 'merging') RETURNING note`, [job.id, status, t, note]);
    if (!r.rowCount) return;
    record('job_ended', { area: job.area, id: job.id, status });
    if (status === 'done') { await q('UPDATE live_areas SET failed_runs = 0, wait_until = NULL WHERE area = $1', [job.area]); return; }
    const place = `${resorts.name(job.area)} (${job.area})`;
    if (status === 'failed') {
      const n = (await q('UPDATE live_areas SET failed_runs = failed_runs + 1 WHERE area = $1 RETURNING failed_runs AS n', [job.area])).rows[0]?.n ?? 1;
      await q('UPDATE live_areas SET wait_until = $2 WHERE area = $1', [job.area, t + WAITS_S[Math.min(n, WAITS_S.length) - 1]]);
      if (n === WAITS_S.length) notifyAdmin(`Live status: three failed tries for ${place}\n${r.rows[0].note || ''}\nIt waits two weeks now.`).catch(() => {});
    } else if (status === 'blocked' || status === 'unsupported') {
      await q('UPDATE live_areas SET wait_until = $2, failed_runs = 0 WHERE area = $1', [job.area, t + NO_BOARD_WAIT_S]);
      notifyAdmin(`Live status: ${status === 'blocked' ? 'the resort says no to robots' : 'no live board found'}, ${place}\n${r.rows[0].note || ''}\nNotes: https://github.com/bogdanripa/Pistio/tree/main/live-status/resorts/${job.area}`).catch(() => {});
    }
  }

  /** Calls the routine for what's queued, busiest first, and ends the runs nobody heard from. */
  async function callRoutine(t) {
    for (const j of (await q(`SELECT * FROM live_jobs WHERE status = 'running' AND lease_until < $1`, [t])).rows) await finish(j, 'failed', t, { note: j.note || 'The routine stopped answering.' });
    for (const j of (await q(`SELECT * FROM live_jobs WHERE status = 'merging'`)).rows) {
      if ((connectors.get(j.area)?.version ?? null) === j.version && j.lease_until < t) await finish(j, 'failed', t, { note: `Pull request ${j.pr} never went live.` });
    }
    if (!routine) return;
    for (const j of (await q(`SELECT * FROM live_jobs WHERE status = 'queued' AND call_at <= $1 ORDER BY skiers DESC, id`, [t])).rows) {
      const { rows: [c] } = await q(`SELECT count(*) FILTER (WHERE status = 'running')::int AS running, count(*) FILTER (WHERE started_at > $1)::int AS day FROM live_jobs`, [t - 86400]);
      if (c.running >= MAX_RUNNING || c.day >= MAX_DAILY) return;
      const secret = `plj_${crypto.randomBytes(32).toString('base64url')}`;
      // Written down first: a second server, or a call whose answer got lost, must never start a second run.
      const mine = await q(`UPDATE live_jobs SET status = 'running', secret_hash = $2, started_at = $3, lease_until = $4, calls = calls + 1 WHERE id = $1 AND status = 'queued'`, [j.id, hash(secret), t, t + LEASE_S]);
      if (!mine.rowCount) continue;
      try {
        const session = await routine(JSON.stringify({ job: Number(j.id), kind: j.kind, area: j.area, name: resorts.name(j.area), api, secret }));
        await q('UPDATE live_jobs SET session_url = $2 WHERE id = $1', [j.id, str(session, 200)]);
        record('routine_called', { area: j.area, id: j.id, kind: j.kind });
      } catch (e) {
        record('routine_refused', { area: j.area, id: j.id, status: e.status ?? null });
        // No answer at all: it may have started, so the lease decides. A clear no: again later.
        if (!e.status) continue;
        const again = t + Math.min(6 * 3600, 600 * 2 ** j.calls);
        await q(`UPDATE live_jobs SET status = 'queued', secret_hash = NULL, started_at = NULL, call_at = $2 WHERE id = $1 AND status = 'running'`, [j.id, again]);
        if ([400, 401, 403, 404].includes(e.status) && j.calls === 0) notifyAdmin(`Live status: the routine can't be started (${e.status})\nCheck its token: https://claude.ai/code/routines`).catch(() => {});
        return;
      }
    }
  }

  // --- Reading boards ---------------------------------------------------------------------------------

  const save = (area, fields) => {
    const names = Object.keys(fields);
    return q(`INSERT INTO live_areas (area, ${names.join(', ')}) VALUES ($1, ${names.map((_, i) => `$${i + 2}`).join(', ')})
      ON CONFLICT (area) DO UPDATE SET ${names.map((n) => `${n} = EXCLUDED.${n}`).join(', ')}`, [area, ...Object.values(fields)]);
  };

  /**
   * Marks the lifts of [snapshot] that can't all be closed (doubtedLifts). Not one that was open earlier today (openOn, kept from the
   * snapshot [before]): it did stop, and the slope is still open for those who are up there.
   */
  async function noteDoubts(area, snapshot, before, tz) {
    const today = contextAt(snapshot.checkedAt, tz).localDate, was = new Map((before?.items || []).map((i) => [i.id, i.openOn])), lifts = snapshot.items.filter((i) => i.kind === 'lift');
    for (const i of lifts) {
      const openOn = i.status === 'open' && !snapshot.carried ? today : was.get(i.id);
      if (openOn === today) i.openOn = today;
    }
    const some = (kind, status) => snapshot.items.some((i) => i.kind === kind && i.status === status);
    if (snapshot.stale || snapshot.carried || !some('slope', 'open') || !some('lift', 'open') || !some('lift', 'closed')) return;
    const map = await maps?.elements(area).catch(() => null), doubted = map ? doubtedLifts(snapshot.items, map) : new Set();
    for (const i of lifts) if (doubted.has(i.id) && i.openOn !== today) i.doubted = true;
    if (doubted.size) record('lifts_doubted', { area, lifts: [...doubted] });
  }

  async function refresh(area, connector, row, there, t) {
    const started = Date.now(), { spec, version } = connector;
    const open = (await q(`SELECT * FROM live_jobs WHERE area = $1 AND status IN ('queued', 'running', 'merging')`, [area])).rows[0];
    const fresh = open?.status === 'merging' && open.version !== version;
    try {
      const { updatedAt, items: board } = await readBoard(connector, { get, t });
      // Closed for good, but still on the resort's list: it's not on our map, and not worth a line here either.
      const gone = await closedIn(q, area), items = board.filter((i) => spec.items[i.id]?.length || !knownClosed(i, gone));
      const stale = updatedAt !== null && t - updatedAt > STALE_S;
      // A match that can't be right never reaches the map: the slope or lift stays on the list, without a place.
      const ours = await waysOf(area), { errors, doubts } = ours ? auditMatches(items, spec.items, ours) : { errors: [], doubts: [] };
      const wrong = new Set(errors.flatMap((x) => x.ways.map((w) => `${x.id} ${w}`)));
      const placed = new Map(items.map((i) => [i.id, (spec.items[i.id] || []).filter((w) => !wrong.has(`${i.id} ${w}`))]));
      const count = (kind) => { const of = items.filter((i) => i.kind === kind); return { open: of.filter((i) => i.status === 'open').length, total: of.length, mapped: of.filter((i) => placed.get(i.id).length).length }; };
      const thirdParty = spec.thirdParty ?? null;
      const snapshot = { source: spec.source, thirdParty, updatedAt, checkedAt: t, stale, ...(thirdParty && updatedAt === null && carriedOver(row.snapshot, items, t, spec.timeZone, settledAt(spec)) ? { carried: true } : {}), lifts: count('lift'), slopes: count('slope'), items: items.map((i) => ({ ...i, ways: placed.get(i.id) })) };
      await noteDoubts(area, snapshot, row.snapshot, spec.timeZone);
      await save(area, { last_ok: t, failures: 0, first_failure: null, last_error: null, retry_after: null, version, snapshot: JSON.stringify(snapshot), closures: JSON.stringify(closuresAfter(row.closures, items, t, stale)) });
      onRead(area);
      record('refreshed', { area, version, ms: Date.now() - started, stale, carried: !!snapshot.carried, lifts: snapshot.lifts, slopes: snapshot.slopes, wrongMatches: errors.length, doubtfulMatches: doubts.length });
      if (errors.length) {
        const why = `Wrong matches: ${errors.map((x) => `${x.name}: ${x.why}`).join('; ')}`.slice(0, 500);
        if (fresh) await finish(open, 'failed', t, { note: why }); else await want(area, 'area_not_working', why, row, there.mountain + there.town, t);
      } else if (fresh) await finish(open, 'done', t);
      else if (open?.status === 'queued') await finish(open, 'cancelled', t);
    } catch (e) {
      const code = e.code || 'server_error', broken = e instanceof ConnectorError || code === 'not_allowed';
      const failures = (row.failures || 0) + 1, first = row.failures ? row.first_failure : t;
      const busy = code === 'http_429' || code === 'http_503';
      await save(area, { failures: busy ? row.failures || 0 : failures, first_failure: busy ? row.first_failure ?? null : first, last_error: String(e.message).slice(0, 500), retry_after: e.retryAfter ? t + e.retryAfter : busy ? t + 3600 : null });
      record('refresh_failed', { area, version, code, failures, ms: Date.now() - started });
      if (!e.code) { console.error('live:', area, e); return; }
      if (busy) return;
      if (fresh && broken) await finish(open, 'failed', t, { note: `The new connector failed on the server: ${e.message}`.slice(0, 2000) });
      else if (broken || (failures >= FAILURES && t - first >= FAILING_S)) await want(area, 'area_not_working', e.message, row, there.mountain + there.town, t);
    }
  }

  const looks = new Map();
  /** Someone ([me]; [visitor]: a person on the resort's web page, without an account) looks at [area] from elsewhere: reads its board if the last
   *  read is old. Everyone who looks meanwhile waits for the same read. */
  async function look(area, me, t, visitor = false) {
    const connector = connectors.get(area), at = connector && minutesOf(contextAt(t, connector.spec.timeZone).localTime);
    if (!connector || at < LOOK.from || at >= LOOK.to) return;
    if (!looks.has(area)) {
      looks.set(area, (async () => {
        const row = (await q(`INSERT INTO live_areas (area, tz, last_try) SELECT $1, $3, $4 FROM (SELECT $2::text AS user_id) me WHERE ${visitor ? 'true' : SKIER}
          ON CONFLICT (area) DO UPDATE SET tz = EXCLUDED.tz, last_try = EXCLUDED.last_try
          WHERE coalesce(live_areas.last_try, 0) <= $5 AND coalesce(live_areas.retry_after, 0) <= $4 RETURNING *`, [area, me, connector.spec.timeZone, t, t - DAY_S + 30])).rows[0];
        if (row) await refresh(area, connector, row, { mountain: 0, town: 0 }, t);
      })().catch((e) => console.error('live:', area, e)).finally(() => looks.delete(area)));
    }
    let timer;
    await Promise.race([looks.get(area), new Promise((done) => { timer = setTimeout(done, LOOK_WAIT_MS); })]);
    clearTimeout(timer);
  }

  let running = false;
  /** Once a minute: which boards to read, and which jobs to hand to the routine. */
  async function tick() {
    if (running) return;
    running = true;
    try {
      const t = now(), there = await skiers(t);
      const rows = new Map((await q('SELECT * FROM live_areas WHERE area = ANY($1)', [[...there.keys()]])).rows.map((r) => [r.area, r]));
      // For a group the routine looks at one part after the other, so its parts don't use up the day's runs all at once.
      const busy = new Set((await q(`SELECT area FROM live_jobs WHERE status IN ('queued', 'running', 'merging')`)).rows.flatMap((j) => Object.keys(GROUPS).filter((g) => GROUPS[g].parts.includes(j.area))));
      await Promise.all([...there].map(async ([area, who]) => {
        try {
          const row = rows.get(area) || {}, tz = await zoneOf(area, row, who);
          if (!tz) return;
          const local = contextAt(t, tz), connector = connectors.get(area);
          const why = dueNow({ t, local, ...who, closes: connector?.spec.closes, settled: connector ? settledAt(connector.spec) : null, row });
          if (!why) return;
          if (who.group && !connector) {
            if (why === 'closing' || busy.has(who.group) || row.wait_until > t) return;
            busy.add(who.group);
          }
          await save(area, { tz, last_try: t, ...(why === 'closing' ? { closing_day: local.localDate } : {}) });
          if (connector) await refresh(area, connector, row, who, t);
          // The check after closing never starts work on a new resort.
          else if (why !== 'closing') await want(area, 'area_requested', 'Skiers are there and we have no connector.', row, who.mountain + who.town, t);
        } catch (e) { console.error('live:', area, e); }
      }));
      await callRoutine(t);
    } finally { running = false; }
  }

  // --- What the routine and the apps ask ----------------------------------------------------------------

  /** The running job the request's secret belongs to. */
  async function jobOf(req) {
    const secret = /^Bearer (plj_[\w-]{43})$/.exec(req.headers.authorization || '')?.[1];
    const job = secret && (await q(`SELECT * FROM live_jobs WHERE secret_hash = $1 AND status = 'running' AND lease_until > $2`, [hash(secret), now()])).rows[0];
    if (!job) throw new HttpError(401, 'no_job');
    if (!limit(job.id)) throw new HttpError(429, 'slow_down');
    return job;
  }

  /** Our slopes and lifts there, so the resort's can be matched to them: one line per name, with its pieces. */
  async function waysOf(area) {
    const tags = await maps?.ways(area).catch(() => null);
    if (!tags) return null;
    const all = new Map();
    for (const [id, t] of tags) {
      const type = t.aerialway || (t.railway === 'funicular' ? 'funicular' : t['piste:type']);
      if (!type || ['station', 'pylon', 'goods', 'zip_line'].includes(type)) continue;
      const { name, lift } = wayName(t), key = name ? `${lift} ${name} ${t['piste:difficulty'] || ''}` : id;
      if (!all.has(key)) all.set(key, { kind: lift ? 'lift' : 'slope', name, type, difficulty: t['piste:difficulty'], ways: [] });
      all.get(key).ways.push(`osm-way-${id}`);
    }
    return [...all.values()];
  }

  /** Someone rode these lifts ({ liftId, measuredAt, alone }): open again, as for skiers' own reports (community.js openRidden). */
  async function ridden(id, rides) {
    const sure = rides.filter((r) => r.alone);
    if (sure.length) for (const area of partsOf(id)) await rode(area, sure);
  }

  async function rode(area, sure) {
    const row = (await q('SELECT snapshot FROM live_areas WHERE area = $1', [area])).rows[0], at = {};
    for (const i of row?.snapshot?.items || []) {
      const last = Math.max(0, ...sure.filter((r) => i.ways.includes(r.liftId)).map((r) => r.measuredAt));
      if (i.kind === 'lift' && last) at[i.id] = last;
    }
    if (Object.keys(at).length) await q('UPDATE live_areas SET ridden = ridden || $2::jsonb WHERE area = $1', [area, JSON.stringify(at)]);
  }

  /** A phone's log line [e] says its ski day started: someone is at that ski area, also with sharing off (privacy.html). Never written down who. */
  async function dayStarted(me, e) {
    const area = liveArea(e.area);
    if (!me || e.category !== 'recording' || e.event !== 'start' || !(boxes.has(area) || groupOf(area)) || now() - e.ts > DAY_LATE_S) return;
    await q(`INSERT INTO live_areas (area, here_at) SELECT $1, $3 FROM (SELECT $2::text AS user_id) me WHERE ${SKIER}
      ON CONFLICT (area) DO UPDATE SET here_at = EXCLUDED.here_at`, [area, me, now()]);
  }

  /** What the apps hear about one area; null when it was never read. */
  async function statusOf(area, t) {
    const row = (await q('SELECT tz, snapshot, closures, ridden, last_error FROM live_areas WHERE area = $1', [area])).rows[0], spec = connectors.get(area)?.spec;
    if (!row?.snapshot) return null;
    const tz = spec?.timeZone || row.tz || 'UTC', items = shownNow({ ...row, hours: spec?.hours, tz, t });
    const count = (kind, was) => ({ ...was, open: items.filter((i) => i.kind === kind && i.status === 'open').length });
    return { ...row.snapshot, tz, hours: spec?.hours ?? null, lifts: count('lift', row.snapshot.lifts), slopes: count('slope', row.snapshot.slopes), failing: row.last_error !== null, items };
  }

  /** The areas we can read, for the web pages (resortpages.js). */
  const known = () => [...connectors.keys()].filter((area) => boxes.has(area));
  /** statusOf, plus how each slope and lift `was` at the last read: a page says so when nothing is known about now. */
  async function forPage(area, t) {
    const s = await statusOf(area, t);
    if (!s) return null;
    const was = new Map((await q('SELECT snapshot FROM live_areas WHERE area = $1', [area])).rows[0].snapshot.items.map((i) => [i.id, i.status]));
    const { failing: _, ...rest } = s;
    return { ...rest, items: s.items.map((i) => ({ ...i, was: was.get(i.id) ?? 'unknown' })) };
  }
  /** A person opened the page of [area]. Whether its board was read just now. */
  async function visit(area, t) {
    await look(area, null, t, true);
    return ((await q('SELECT last_ok FROM live_areas WHERE area = $1', [area])).rows[0]?.last_ok ?? 0) >= t;
  }

  const routes = {
    /** For the routine: its job. Bearer the job's secret. */
    'GET /api/live/job': async (req) => {
      const j = await jobOf(req), row = (await q('SELECT * FROM live_areas WHERE area = $1', [j.area])).rows[0] || {};
      const before = (await q(`SELECT status, note, pr, ended_at FROM live_jobs WHERE area = $1 AND id <> $2 ORDER BY id DESC LIMIT 5`, [j.area, j.id])).rows;
      return {
        job: Number(j.id), kind: j.kind, reason: j.reason, area: j.area, name: resorts.name(j.area), center: middle(j.area), box: boxes.get(j.area), timeZone: row.tz ?? null,
        skiers: j.skiers, connectorVersion: j.version, failedRunsInARow: row.failed_runs ?? 0, endsAt: new Date(j.lease_until * 1000).toISOString(),
        lastError: j.kind === 'area_not_working' ? row.last_error : null, lastWorked: row.last_ok ? new Date(row.last_ok * 1000).toISOString() : null,
        earlierRuns: before.map((b) => ({ ...b, ended_at: b.ended_at && new Date(b.ended_at * 1000).toISOString() })), ourWays: await waysOf(j.area), closedForGood: await closedIn(q, j.area),
      };
    },
    /** For the routine: { status: working | done | failed | blocked | unsupported, note, pr? }. done needs its pull request; working asks for more time. */
    'POST /api/live/job': async (req) => {
      const j = await jobOf(req), b = await readJson(req, 16384), t = now();
      const note = str(b?.note, 4000), pr = Number.isSafeInteger(b?.pr) && b.pr > 0 && b.pr < 1e9 ? b.pr : null;
      if (!['working', 'done', 'failed', 'blocked', 'unsupported'].includes(b?.status) || !note || (b.status === 'done' && !pr)) throw new HttpError(400, 'bad_report');
      if (b.status === 'working') {
        const until = Math.min(j.started_at + MAX_RUN_S, t + LEASE_S);
        await q('UPDATE live_jobs SET note = $2, lease_until = greatest(lease_until, $3), pr = coalesce($4, pr) WHERE id = $1', [j.id, note, until, pr]);
        return { ok: true, endsAt: new Date(Math.max(until, j.lease_until) * 1000).toISOString() };
      }
      if (b.status === 'done') await q(`UPDATE live_jobs SET status = 'merging', secret_hash = NULL, note = $2, pr = $3, lease_until = $4 WHERE id = $1`, [j.id, note, pr, t + MERGE_S]);
      else { if (pr) await q('UPDATE live_jobs SET pr = $2 WHERE id = $1', [j.id, pr]); await finish(j, b.status, t, { note }); }
      record('job_report', { area: j.area, id: j.id, status: b.status, pr });
      return { ok: true };
    },
    /** For the apps: what the resort last said, or a third party (thirdParty: its name, to show with updatedAt; without one its age isn't known). closedUntil: leave it out of routes until then.
     *  opens: closed by its hours, until then. riddenAt: open because someone just rode it. hours: the resort's, per item id, until a date.
     *  here=1: I'm at this ski area now, which has it read regularly. We write down when someone last said so, never who.
     *  Without it: I'm looking from elsewhere, and an old answer is read again first (look). */
    'GET /api/live': async (req, me) => {
      const asked = new URL(req.url, 'http://x').searchParams, id = asked.get('area'), area = liveArea(id);
      if (!boxes.has(area) && !groupOf(area)) throw new HttpError(400, 'bad_area');
      const t = now(), parts = partsOf(area);
      if (asked.get('here') === '1') await q(`INSERT INTO live_areas (area, here_at) SELECT $1, $3 FROM (SELECT $2::text AS user_id) me WHERE ${SKIER}
        ON CONFLICT (area) DO UPDATE SET here_at = EXCLUDED.here_at`, [area, me, t]);
      else await Promise.all(parts.map((p) => look(p, me, t)));
      const told = (await Promise.all(parts.map(async (p) => ({ area: p, status: await statusOf(p, t) })))).filter((p) => p.status);
      // read: we know how to read its board, so an answer without a fresh status is worth asking for again soon.
      let status = !told.length ? null : groupOf(area) ? together(told, t) : told[0].status;
      const ways = status && wholeOf(area) && await maps?.ways(area).catch(() => null);
      if (ways) status = onMapOf(status, ways);
      return { area: id, now: t, read: parts.some((p) => connectors.has(p)), status };
    },
  };

  return { routes, tick, ridden, dayStarted, known, forPage, visit, open: new Set(['GET /api/live/job', 'POST /api/live/job']) };
}
