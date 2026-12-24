// Shake to add a friend: two people next to each other shake their phones together. The server finds
// who else shook within a few hundred metres while this phone was still looking (up to 15 s: nobody
// shakes in exactly the same second), and each phone shows them ("Add Dan?", or a list when several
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
  waitMs = 15000, gatherMs = 1000, pickWaitMs = 30000, pickTtlS = 120, maxDistanceM = 300,
  now = () => Date.now() / 1000,
} = {}) {
  let shakes = [];
  const seen = new Map(); // user -> { ids: Set, at }: who I may pick, from my last shake
  const picks = new Map(); // "me>them" -> { at, resolve }

  function near(a, b) {
    if (!hasPos(a) || !hasPos(b)) return null;
    const slack = Math.min(2000, Math.max(maxDistanceM, (a.acc || 0) + (b.acc || 0)));
    return distanceM(a, b) <= slack;
  }

  function settle(s) {
    if (s.done) return;
    s.done = true;
    clearTimeout(s.timer);
    clearTimeout(s.gather);
    seen.set(s.user, { ids: new Set(s.found), at: now() });
    s.resolve([...s.found]);
  }

  function meet(s, other) {
    if (s.done || s.found.includes(other)) return;
    s.found.push(other);
    // Give others shaking in the same second a moment to show up too.
    if (!s.gather) s.gather = setTimeout(() => settle(s), gatherMs);
  }

  /**
   * My shake: resolves with the ids of people who shook with me (empty after waitMs). [friends] are
   * people I'm already friends with: we never match each other, so three shaking together where two
   * are already friends each see only the new person.
   */
  function shake(user, pos = {}, friends = new Set()) {
    for (const s of shakes.filter((s) => s.user === user)) { settle(s); }
    // Everyone whose phone is still looking counts, however long ago they shook: their screen says so.
    shakes = shakes.filter((s) => !s.done);

    // Store reviewers, test accounts and real people never match each other (testaccounts.js).
    const others = shakes.filter((s) => !friends.has(s.user) && !s.friends.has(user) && worldOf(s.user) === worldOf(user));
    const close = others.filter((s) => near(s.pos, pos) === true);
    const unknown = others.filter((s) => near(s.pos, pos) === null);
    // With positions on both sides they must be close. Without, only a lone other shake counts.
    const matches = close.length ? close : (others.length === 1 && unknown.length === 1 ? unknown : []);

    const mine = { user, pos, friends, found: [], done: false };
    mine.promise = new Promise((resolve) => { mine.resolve = resolve; });
    mine.timer = setTimeout(() => settle(mine), waitMs);
    shakes.push(mine);
    for (const s of matches) { meet(s, user); meet(mine, s.user); }
    return mine.promise;
  }

  /**
   * I picked them after a shake. Resolves true as soon as they pick me too (now, or within
   * pickWaitMs), false otherwise. Throws 'not_shaken' if they weren't in my last shake.
   */
  function pick(user, them) {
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
      entry.timer = setTimeout(() => { if (picks.get(key) === entry) picks.delete(key); resolve(false); }, pickWaitMs);
      picks.set(key, entry);
    });
  }

  return { shake, pick, pending: () => shakes.filter((s) => !s.done).length };
}
