// What a resort's live status says at a given moment, in the words of the web pages (pistioapp.com/resorts). The same rules as the
// apps' LiveBoard.kt in shared/. No imports: the server, the Worker at Cloudflare (cloudflare/) and the pages themselves all use this file.
//
// [live] is an answer of GET /api/resorts/:id/live, or the copy of an older one: its `now` is when the server gave it.

/** An answer older than this says nothing about now (s). */
export const GOOD_FOR = 3 * 3600;

const formats = new Map(), kept = new Map();
/** The day ("2026-12-30") and the minutes after midnight at [t] (epoch s) in [tz]. */
export function localAt(t, tz) {
  // The same few moments are asked about for every lift and slope.
  const key = `${tz} ${t}`, known = kept.get(key);
  if (known) return known;
  if (!formats.has(tz)) formats.set(tz, new Intl.DateTimeFormat('en-CA', { timeZone: tz, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }));
  const p = Object.fromEntries(formats.get(tz).formatToParts(new Date(t * 1000)).map((x) => [x.type, x.value]));
  const at = { day: `${p.year}-${p.month}-${p.day}`, min: Number(p.hour) * 60 + Number(p.minute) };
  if (kept.size > 200) kept.clear();
  kept.set(key, at);
  return at;
}
const minutes = (hhmm) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));
export const clock = (min) => `${String(Math.floor(min / 60)).padStart(2, '0')}:${String(min % 60).padStart(2, '0')}`;
const WEEKDAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'], MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
export const weekday = (day) => WEEKDAYS[new Date(`${day}T12:00:00Z`).getUTCDay()];
/** "Sat 26 Dec, 14:34": the resort's own time. */
export function stamp(t, tz) { const { day, min } = localAt(t, tz); return `${dayName(day)}, ${clock(min)}`; }
/** "Wed 30 Dec", of "2026-12-30". */
export const dayName = (day) => `${weekday(day)} ${Number(day.slice(8))} ${MONTHS[Number(day.slice(5, 7)) - 1]}`;
/** "4 min ago", and the day and hour once that's more telling. */
export function ago(t, now, tz) {
  const s = Math.max(0, now - t);
  if (s < 90) return 'just now';
  if (s < 5400) return `${Math.round(s / 60)} min ago`;
  return localAt(t, tz).day === localAt(now, tz).day ? `at ${clock(localAt(t, tz).min)}` : stamp(t, tz);
}

/** What to show for [i] at [now]: 'open', 'closed', 'hold', 'scheduled', or null when it isn't known, or was said too long ago. */
export function statusAt(live, i, now) {
  const s = live.status;
  if (i.closedUntil && now < i.closedUntil) return i.status === 'hold' ? 'hold' : 'closed';
  const said = localAt(live.now, s.tz), here = localAt(now, s.tz);
  if (i.opens) {
    const at = minutes(i.opens), next = live.now + (at > said.min ? at - said.min : at - said.min + 1440) * 60;
    return now < next ? 'closed' : null;
  }
  if (s.stale || now - s.checkedAt > GOOD_FOR || localAt(s.checkedAt, s.tz).day !== here.day) return null;
  // The server had the hours when it answered; since then the lift may have closed.
  if (i.status === 'open' && !i.riddenAt && s.hours) {
    const closes = minutes(((i.kind === 'lift' && s.hours.lifts?.[i.id]) || s.hours.area).split('-')[1]);
    if (said.min < closes && here.min >= closes) return null;
  }
  return i.status === 'unknown' ? null : i.status;
}

const OPEN_FIRST = ['open', 'scheduled', 'hold', 'closed', null], CLOSED_FIRST = ['closed', 'hold', 'scheduled', 'open', null];
/**
 * The whole status at [now]: { mode, lifts, slopes, items, opens }.
 * - mode: 'now'; 'night' (every lift is closed by its hours, until [opens]); 'last' (nothing is known about now: was says how it was);
 *   'none' (never read).
 * - lifts, slopes: { open, total } or null when more isn't known than is open, as in the apps: "0 of 8" would say that nothing runs.
 * - items: each with `now` (statusAt) and, in 'last', how it `was`; the smaller group first, as that's what people look for.
 */
export function boardAt(live, now) {
  if (!live?.status) return { mode: 'none', lifts: null, slopes: null, items: [], opens: null };
  const all = live.status.items.map((i) => ({ ...i, now: statusAt(live, i, now) })), s = live.status;
  const lifts = all.filter((i) => i.kind === 'lift'), night = lifts.length > 0 && lifts.every((i) => i.now === 'closed' && i.opens && !(i.closedUntil > now));
  // Too long ago to call it live, even if a lift that was shut for the day surely still is.
  const old = s.stale || now - s.checkedAt > GOOD_FOR || localAt(s.checkedAt, s.tz).day !== localAt(now, s.tz).day, last = !night && (old || all.every((i) => i.now === null));
  const of = (i) => (last ? (i.was === 'unknown' ? null : i.was ?? null) : i.now);
  const items = ['lift', 'slope'].flatMap((kind) => {
    const list = all.filter((i) => i.kind === kind), open = list.filter((i) => of(i) === 'open').length, known = list.filter((i) => of(i) !== null).length;
    const order = open <= known - open ? OPEN_FIRST : CLOSED_FIRST;
    return list.toSorted((a, b) => order.indexOf(of(a)) - order.indexOf(of(b)));
  });
  const count = (kind) => { const list = items.filter((i) => i.kind === kind), known = list.filter((i) => of(i) !== null).length, open = list.filter((i) => of(i) === 'open').length; return !known || list.length - known > open ? null : { open, total: list.length }; };
  return { mode: last ? 'last' : night ? 'night' : 'now', lifts: count('lift'), slopes: count('slope'), items, opens: night ? lifts.map((i) => i.opens).sort()[0] : null };
}

/** The ids of our map's pieces that are closed today, not just for the night: all of the resort's lines about them say so. */
export function closedPieces(live, now) {
  const by = new Map();
  for (const i of live?.status?.items || []) for (const w of i.ways) by.set(w, (by.get(w) ?? true) && !!i.closedUntil && now < i.closedUntil);
  return new Set([...by].filter(([, shut]) => shut).map(([w]) => w));
}

export const WORDS = { open: 'Open', closed: 'Closed', hold: 'On hold', scheduled: 'Opens later' };
export const words = (i, now) => (i.now === null ? 'Not known' : i.now === 'closed' && i.opens && !(i.closedUntil > now) ? `Opens ${i.opens}` : WORDS[i.now]);
/** How it was when the list was last read. */
export const wasWords = (i) => ({ open: 'Was open', closed: 'Was closed', hold: 'Was on hold', scheduled: 'Was to open' })[i.was] || 'Not known';
