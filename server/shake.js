// Shake to add a friend: two people next to each other shake their phones together. The server finds
// who else shook within a few hundred metres while this phone was still looking (up to 15 s: nobody
// shakes in exactly the same second; newer apps ask again for half a minute), and each phone shows them ("Add Dan?", or a list when several
// shook at once). The friendship is made only when both pick each other. Shakes and picks are kept in
// memory only: they live for seconds, and the server is a single container. Nothing here is a
// continuous location: one position per shake.
import { worldOf } from './testaccounts.js';

const R = 6371000;
export function distanceM(a, b) {
  const rad = Math.PI / 180;
  const dLat = (b.lat - a.lat) * rad;
  const dLon = (b.lon - a.lon) * rad;
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(h));
}

const hasPos = (p) => p && Number.isFinite(p.lat) && Number.isFinite(p.lon);

export function createShakeMatcher({
  waitMs = 15000, gatherMs = 1000, looseGatherMs = 2000, pickWaitMs = 30000, pickTtlS = 120, maxDistanceM = 300, looseDistanceM = 5000,
  againS = 60, now = () => Date.now() / 1000,
} = {}) {
  let shakes = [];
  const seen = new Map(); // user -> { ids: Set, at, others, nearestM, how }: who I may pick, from my last shake
  const picks = new Map(); // "me>them" -> { at, resolve }

  /**
   * How two phones' positions fit: 'close' (next to each other), 'far', or 'unsure': one has no position, or they
   * are a few kilometres apart. A phone gives its last known position, which can be minutes old or plain wrong
   * indoors: on 28 December 2026 two friends side by side, both with a position, didn't find each other.
   */
  function fit(a, b) {
    if (!hasPos(a) || !hasPos(b)) return 'unsure';
    const d = distanceM(a, b);
    if (d <= Math.min(2000, Math.max(maxDistanceM, (a.acc || 0) + (b.acc || 0)))) return 'close';
    return d <= looseDistanceM ? 'unsure' : 'far';
  }

  function settle(s) {
    if (s.done) return;
    s.done = true;
    clearTimeout(s.timer);
    clearTimeout(s.gather);
    const ids = [...s.found.keys()];
    seen.set(s.user, { ids: new Set(ids), at: now(), others: s.others.size, nearestM: s.nearestM, how: ids.length ? s.found.get(ids[0]) : undefined });
    s.resolve(ids);
  }

  /** [s] sees [other]. Someone surely next to me replaces a guess, on both phones. */
  function meet(s, other, how) {
    if (s.done || s.found.has(other)) return;
    if (how === 'close') {
      for (const [id, h] of s.found) if (h === 'unsure') part(s, id);
    }
    s.found.set(other, how);
    // Give others shaking in the same second a moment to show up too; longer when it's a guess.
    if (how === 'close' && s.gatherHow === 'unsure') { clearTimeout(s.gather); s.gather = null; }
    if (!s.gather) { s.gatherHow = how; s.gather = setTimeout(() => settle(s), how === 'close' ? gatherMs : looseGatherMs); }
  }

  function part(s, id) {
    s.found.delete(id);
    const them = shakes.find((o) => o.user === id && !o.done);
    if (!them || !them.found.delete(s.user) || them.found.size) return;
    // Nobody left for them: they keep looking.
    clearTimeout(them.gather);
    them.gather = null;
  }

  /**
   * My shake: resolves with the ids of people who shook with me (empty after [wait] ms). [friends] are
   * people I'm already friends with: we never match each other, so three shaking together where two
   * are already friends each see only the new person. [again]: the phone asks once more for the same shake (its
   * last answer was empty or got lost on the way), so whoever that shake found is the answer.
   */
  function shake(user, pos = {}, friends = new Set(), { wait = waitMs, again = false } = {}) {
    for (const s of shakes.filter((s) => s.user === user)) { settle(s); }
    // Everyone whose phone is still looking counts, however long ago they shook: their screen says so.
    shakes = shakes.filter((s) => !s.done);
    for (const [id, l] of seen) if (now() - l.at > pickTtlS) seen.delete(id);

    const last = seen.get(user);
    if (again && last?.ids.size && now() - last.at <= againS && ![...last.ids].some((id) => friends.has(id))) return Promise.resolve([...last.ids]);

    // Store reviewers, test accounts and real people never match each other (testaccounts.js).
    const others = shakes.filter((s) => !friends.has(s.user) && !s.friends.has(user) && worldOf(s.user) === worldOf(user));
    const close = others.filter((s) => fit(s.pos, pos) === 'close');
    // Nobody surely next to me: the only other one it can be, not counting who is far away or has found their friend.
    const maybe = others.filter((s) => fit(s.pos, pos) === 'unsure' && ![...s.found.values()].includes('close'));
    const matches = close.length ? close : maybe.length === 1 ? maybe : [];
    const how = close.length ? 'close' : 'unsure';

    const mine = { user, pos, friends, found: new Map(), others: new Set(), nearestM: undefined, done: false };
    mine.promise = new Promise((resolve) => { mine.resolve = resolve; });
    mine.timer = setTimeout(() => settle(mine), wait);
    shakes.push(mine);
    for (const s of others) {
      const d = hasPos(s.pos) && hasPos(pos) ? distanceM(s.pos, pos) : undefined;
      for (const [x, y] of [[s, mine], [mine, s]]) {
        x.others.add(y.user);
        if (d !== undefined) x.nearestM = Math.min(x.nearestM ?? Infinity, d);
      }
    }
    for (const s of matches) { meet(s, user, how); meet(mine, s.user, how); }
    return mine.promise;
  }

  /** For the logs: how my last shake went. How many others were shaking and how far the nearest was, never where. */
  function outcome(user) {
    const l = seen.get(user);
    return l ? { others: l.others, how: l.how, nearest_m: l.nearestM === undefined ? undefined : Math.round(l.nearestM / 100) * 100 } : {};
  }

  /**
   * I picked them after a shake. Resolves true as soon as they pick me too (now, or within
   * [wait] ms), false otherwise. Throws 'not_shaken' if they weren't in my last shake.
   */
  function pick(user, them, { wait = pickWaitMs } = {}) {
    const t = now();
    for (const [k, p] of picks) if (t - p.at > pickTtlS) { picks.delete(k); p.resolve(false); }
    const s = seen.get(user);
    if (!s || t - s.at > pickTtlS || !s.ids.has(them)) return Promise.reject(new Error('not_shaken'));
    const theirs = picks.get(`${them}>${user}`);
    if (theirs) {
      picks.delete(`${them}>${user}`);
      theirs.resolve(true);
      return Promise.resolve(true);
    }
    const key = `${user}>${them}`;
    picks.get(key)?.resolve(false);
    return new Promise((resolve) => {
      const entry = { at: t, resolve: (v) => { clearTimeout(entry.timer); resolve(v); } };
      entry.timer = setTimeout(() => { if (picks.get(key) === entry) picks.delete(key); resolve(false); }, wait);
      picks.set(key, entry);
    });
  }

  return { shake, pick, outcome, pending: () => shakes.filter((s) => !s.done).length };
}
