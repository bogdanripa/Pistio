// The staff's map of skiers, /admin/map/ (site/admin/map): how many are live at each ski area, and how many were last
// seen there. Numbers per ski area only: never a name, an ID or a position, because the privacy page promises that only
// friends see where someone is. staff.js has checked who asks.
//
// Live: the phone shared a position, or was in touch while sharing, in the last half hour. The apps do that only during
// a ski day inside a ski area, and only when a friend could see it.
// Last seen: the newest of a position still here, a ski day noted from one (ski_visits), and a finished day with runs in
// the logs. Not used: a resort somebody only looked at in the app, and resort_stays (the privacy page: "never shown to
// anyone"). Someone who turned sharing off is counted, but not placed.
// Who counts as a skier: account_kinds (overview.js).

const LIVE_S = 30 * 60;
const CACHE_MS = 20_000;

/** [resorts]: resortNames() of staff.js. */
export function userMapReport(q, resorts) {
  let made = null, at = 0;

  async function work() {
    const t = Date.now() / 1000;
    const people = (await q(`WITH skiers AS (SELECT id FROM account_kinds WHERE kind = 'skier')
      SELECT s.id, COALESCE(l.paused, false) AS off, l.area, l.lat, l.lon, greatest(l.updated_at, l.seen_at) AS at
      FROM skiers s LEFT JOIN locations l ON l.user_id = s.id`)).rows;
    const days = (await q(`WITH skiers AS (SELECT id FROM account_kinds WHERE kind = 'skier'), seen AS (
        SELECT user_id, area, first_at AS at FROM ski_visits
        UNION ALL SELECT user_id, area, extract(epoch FROM ts)::float8 FROM logs
          WHERE category = 'recording' AND event = 'day_finished' AND area IS NOT NULL AND data->>'runs' ~ '^[1-9]')
      SELECT DISTINCT ON (user_id) user_id, area, at FROM seen WHERE user_id IN (SELECT id FROM skiers) ORDER BY user_id, at DESC`)).rows;
    const lastDay = new Map(days.map((d) => [d.user_id, d]));

    const found = new Map();
    let live = 0, placed = 0, off = 0;
    for (const p of people) {
      if (p.off) { off++; continue; }
      const shared = p.lat !== null && !(p.lat === 0 && p.lon === 0);
      const area = shared ? (resorts.place(p.area) ? p.area : resorts.nearest(p.lat, p.lon)) : null;
      const day = lastDay.get(p.id);
      const best = area && !(day && day.at > p.at) ? { area, at: p.at } : day;
      const place = best && resorts.place(best.area);
      if (!place) continue;
      const isLive = best.area === area && p.at > t - LIVE_S;
      const r = found.get(best.area) ?? { name: place.name, lat: place.lat, lon: place.lon, live: 0, seen: 0, last: 0 };
      if (isLive) { r.live++; live++; } else { r.seen++; r.last = Math.max(r.last, best.at); }
      placed++; found.set(best.area, r);
    }
    return { at: Math.round(t), skiers: people.length, live, seen: placed - live, off, unknown: people.length - placed - off,
      // The day is enough: with one skier at a resort, a time would say more about them than we need.
      resorts: [...found.values()].map(({ last, ...r }) => ({ ...r, last: last ? new Date(last * 1000).toISOString().slice(0, 10) : null }))
        .sort((a, b) => b.live - a.live || b.seen - a.seen || a.name.localeCompare(b.name)) };
  }

  // Open tabs ask every half minute; together they cost one reading.
  return () => {
    if (!made || Date.now() - at > CACHE_MS) { at = Date.now(); const mine = work(); made = mine; mine.catch(() => { if (made === mine) made = null; }); }
    return made;
  };
}
