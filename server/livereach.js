// Lifts that a resort's list says are closed although a slope only they lead to is open: then the list contradicts itself (live.js).
//
// Sinaia, 2026-12-28: Lăptici 1 open at 2000 m, and both lifts from 1400 to 2000 closed. One of them must be running, and nobody can
// tell which, so both are shown as "not known" (Bogdan's OK, 2026-12-28). In doubt nothing changes: a lift that is really closed
// must not look possible because of a slope people reach some other way.

/** People walk this far to or from a lift (m), over at most this much height, and climb this much between slopes that end near each other. */
const WALK_M = 150, WALK_H = 40, STEP_H = 10;
/** A slope whose top is this little above a place people get to is one they can walk up. */
const HIKE_H = 60;
/** A lift that isn't on the list, or not known, may bring people from a road or the next valley, unless it starts at least this much higher than the closed ones. */
const HIGHER_H = 50;
const BOTH_WAYS = new Set(['gondola', 'cable_car', 'funicular', 'mixed_lift']);
const NO_LIFT = new Set(['station', 'pylon', 'goods', 'zip_line']);

const metres = (a, b) => Math.hypot((a.lat - b.lat) * 111_320, (a.lon - b.lon) * 111_320 * Math.cos((a.lat * Math.PI) / 180));

/** The map's [elements] as places and the ways between them; null without heights: then nobody knows which way is down. */
function network(elements) {
  const nodes = new Map(elements.filter((e) => e.type === 'node').map((e) => [e.id, e])), lifts = [], slopes = new Map(), used = new Set(), stations = new Set(), ends = new Set();
  for (const e of elements) {
    if (e.type !== 'way' || !e.tags || !e.nodes) continue;
    const type = e.tags.aerialway || (e.tags.railway === 'funicular' ? 'funicular' : null), way = `osm-way-${e.id}`;
    if ((type && NO_LIFT.has(type)) || (!type && !e.tags['piste:type'])) continue;
    let line = e.nodes.map((id) => nodes.get(id)).filter(Boolean);
    if (line.length < 2) continue;
    if (line.some((n) => !Number.isFinite(n.h))) return null;
    if (line[0].h < line.at(-1).h !== !!type) line = line.toReversed(); // lifts go up, slopes down
    if (type) { lifts.push({ way, bottom: line[0], top: line.at(-1), both: BOTH_WAYS.has(type) }); for (const n of [line[0], line.at(-1)]) { used.add(n); stations.add(n); } }
    else { slopes.set(way, line); ends.add(line[0]).add(line.at(-1)); for (const n of line) used.add(n); }
  }
  const next = new Map([...used].map((n) => [n, []]));
  for (const line of slopes.values()) for (let i = 1; i < line.length; i++) next.get(line[i - 1]).push(line[i]);
  // Everything within a walk, looked up by squares of that size.
  const square = (n) => [Math.floor((n.lat * 111_320) / WALK_M), Math.floor((n.lon * 111_320 * Math.cos((n.lat * Math.PI) / 180)) / WALK_M)], squares = new Map();
  for (const n of used) { const k = square(n).join(); if (!squares.has(k)) squares.set(k, []); squares.get(k).push(n); }
  // Not from any point of a slope to any other: a long row of small steps would walk up the whole mountain.
  const walks = (n, m) => (stations.has(n) || stations.has(m) ? Math.abs(m.h - n.h) <= WALK_H : (ends.has(n) || ends.has(m)) && Math.abs(m.h - n.h) <= STEP_H);
  for (const n of used) {
    const [y, x] = square(n);
    // One square more to the sides: their width changes a little with the latitude.
    for (let dy = -1; dy <= 1; dy++) for (let dx = -2; dx <= 2; dx++) for (const m of squares.get(`${y + dy},${x + dx}`) || []) {
      if (m !== n && walks(n, m) && metres(n, m) <= WALK_M) next.get(n).push(m);
    }
  }
  return { lifts, slopes, next };
}

/** How many closed lifts it takes to each place from [starts]: a Map of place -> number. [closed]: the ways of the closed ones. */
function reach({ next, lifts }, starts, closed) {
  const rides = new Map(), add = (from, to, way) => { if (!rides.has(from)) rides.set(from, []); rides.get(from).push({ to, cost: closed.has(way) ? 1 : 0 }); };
  for (const l of lifts) { add(l.bottom, l.top, l.way); if (l.both) add(l.top, l.bottom, l.way); }
  const cost = new Map();
  let now = [...starts];
  for (let n = 0; now.length; n++) {
    const later = [];
    while (now.length) {
      const at = now.pop();
      if (cost.has(at)) continue;
      cost.set(at, n);
      now.push(...next.get(at));
      for (const r of rides.get(at) || []) (r.cost ? later : now).push(r.to);
    }
    now = later;
  }
  return cost;
}

/**
 * The ids of the lifts among [items] ({ id, kind, status, ways }) listed as closed that an open slope needs. [elements]: our map of the area.
 * People start at the lifts listed as open, so without one nobody can tell anything: the open slopes may be for ski touring (Graukogel).
 * Closed slopes count as ways to get around, and a lift on hold as running: it stopped a moment ago.
 */
export function doubtedLifts(items, elements) {
  const of = (kind, status) => items.filter((i) => i.kind === kind && i.status === status && i.ways.length);
  const open = new Set(of('lift', 'open').flatMap((i) => i.ways)), shut = of('lift', 'closed'), up = of('slope', 'open');
  if (!open.size || !shut.length || !up.length) return new Set();
  const net = network(elements);
  if (!net) return new Set();
  const closed = new Set(shut.flatMap((i) => i.ways)), running = net.lifts.filter((l) => open.has(l.way)), closedLifts = net.lifts.filter((l) => closed.has(l.way));
  const maybe = net.lifts.filter((l) => !open.has(l.way) && !closed.has(l.way));
  const ends = (l) => (l.both ? [l.bottom, l.top] : [l.bottom]);
  const cost = reach(net, running.flatMap(ends), closed), from = new Map(closedLifts.map((l) => [l, reach(net, l.both ? [l.top, l.bottom] : [l.top], closed)]));
  const doubted = new Set();
  for (const way of up.flatMap((i) => i.ways)) {
    const line = net.slopes.get(way);
    if (!line) continue;
    // Being at its foot doesn't get anyone onto it, unless it's a small one.
    const on = line.filter((n) => n === line[0] || n.h >= line.at(-1).h + HIKE_H), foot = line[0].h - line.at(-1).h <= HIKE_H ? line : on;
    const least = (c) => Math.min(...foot.map((n) => c.get(n) ?? Infinity)), needs = least(cost);
    if (needs === 0 || needs === Infinity) continue;
    const feeders = closedLifts.filter((l) => cost.get(l.bottom) + 1 + least(from.get(l)) === needs);
    const low = Math.min(...feeders.map((l) => l.bottom.h)) + HIGHER_H;
    if (maybe.some((l) => l.bottom.h < low) && least(reach(net, maybe.filter((l) => l.bottom.h < low).flatMap(ends), closed)) === 0) continue;
    for (const l of feeders) doubted.add(l.way);
  }
  return new Set(shut.filter((i) => i.ways.some((w) => doubted.has(w))).map((i) => i.id));
}
