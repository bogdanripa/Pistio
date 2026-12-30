// The slopes and lifts of a resort's page, out of our published map: each with a name for its address, its length, its drop and its
// pieces' lines, on the ground's grid (ground.mjs). A slope in several pieces is one line in the lists and has one address.

import { LIFTS, colours, height, label, lengthOf, longestWay, offPiste } from '../articles/map.mjs';
import { x01 } from '../articles/picture.mjs';
import { y01 } from './ground.mjs';
import { latinTags } from './latin.mjs';
import { slugOf } from './list.mjs';

const KIND = { cable_car: 'Cable car', gondola: 'Gondola', mixed_lift: 'Gondola and chairs', chair_lift: 'Chairlift', drag_lift: 'Drag lift', 't-bar': 'T-bar', 'j-bar': 'Drag lift', platter: 'Drag lift', rope_tow: 'Rope tow', magic_carpet: 'Magic carpet', funicular: 'Funicular' };
/** Lines are kept in tenths of the ground's pixels. */
export const GRID = 10;

/** [listed]: the pieces the resort's own list is matched to: on the page also when they reach outside the area's box. */
export function features(elements, area, ground, listed = new Set()) {
  const nodes = new Map(elements.filter((e) => e.type === 'node').map((n) => [n.id, n])), routes = new Map();
  for (const e of elements) if (e.type === 'relation' && e.tags?.['piste:type'] === 'downhill') for (const m of e.members || []) if (m.type === 'way') routes.set(m.ref, e.tags);
  const [a, b, c, d] = area.box, own = (p) => p.lat >= a && p.lat <= c && p.lon >= b && p.lon <= d, colour = colours(area.country);
  const px = (p) => [Math.round(((x01(p.lon) - ground.x) / ground.w) * ground.px[0] * GRID), Math.round(((y01(p.lat) - ground.y) / ground.h) * ground.px[1] * GRID)];
  /** Without the points nobody would see: closer than half a pixel to the last. */
  const line = (pts) => { const out = []; pts.map(px).forEach((q, i, all) => { const o = out.at(-1); if (!o || i === all.length - 1 || Math.hypot(q[0] - o[0], q[1] - o[1]) >= GRID / 2) out.push(q); }); return out.flat(); };

  const groups = new Map();
  for (const w of elements) {
    if (w.type !== 'way' || w.tags?.disused === 'yes' || w.tags?.abandoned === 'yes') continue;
    const id = `osm-way-${w.id}`, t = latinTags({ ...(w.tags?.aerialway ? {} : routes.get(w.id)), ...w.tags }, area.country), pts = (w.nodes || []).map((n) => nodes.get(n)).filter(Boolean);
    if (pts.length < 2 || !(pts.some(own) || listed.has(id))) continue;
    const type = LIFTS[t.aerialway] ? t.aerialway : t.railway === 'funicular' ? 'funicular' : null, slope = !type && t['piste:type'] === 'downhill';
    if (!type && !slope) continue;
    if (slope && offPiste(t) && !listed.has(id)) continue;
    const name = type ? (t.name || t.ref || '').trim() : label(t), tone = slope ? colour[t['piste:difficulty']] || 'unrated' : null;
    const area2 = slope && (t.area === 'yes' || t['area:piste'] === 'yes' || (pts.length > 3 && pts[0] === pts.at(-1)));
    const key = name ? `${type ? 'lift' : 'slope'}|${name}|${tone}` : id;
    if (!groups.has(key)) groups.set(key, { kind: type ? 'lift' : 'slope', name, type, tone, pieces: [] });
    groups.get(key).pieces.push({ id, pts, area: area2 });
  }

  const taken = new Set(), out = [];
  for (const g of [...groups.values()].sort((x, y) => (x.pieces[0].id < y.pieces[0].id ? -1 : 1))) {
    const lines = g.pieces.filter((p) => !p.area), pieces = lines.length ? lines : g.pieces;
    const ends = g.kind === 'lift' ? [pieces[0].pts[0], pieces.at(-1).pts.at(-1)] : lines.length ? (({ start, end }) => [start, end])(longestWay(pieces)) : [];
    const m = g.kind === 'lift' ? pieces.reduce((s, p) => Math.max(s, lengthOf(p.pts)), 0) : lines.length ? longestWay(pieces).d : 0;
    const h = ends.map((p) => p && height(p)), drop = h.length === 2 && h.every((x) => x !== null && x !== undefined) ? Math.abs(Math.round(h[0] - h[1])) : null;
    const what = g.kind === 'lift' ? 'lift' : `${g.tone === 'unrated' ? '' : `${g.tone}-`}slope`, number = pieces[0].id.replace('osm-way-', '');
    let slug = (g.name && slugOf(g.name)) || `${what}-${number}`;
    // Two of one name: the colour or kind tells them apart, then the number, which stays the same too.
    if (/^\d+$/.test(slug)) slug = `${what}-${slug}`;
    if (taken.has(slug)) slug = `${slug}-${what}`;
    if (taken.has(slug)) slug = `${slug}-${number}`;
    taken.add(slug);
    out.push({ s: slug, n: g.name, k: g.kind, ...(g.tone ? { c: g.tone } : {}), ...(g.type ? { t: KIND[g.type] } : {}), m: Math.round(m), ...(drop ? { d: drop } : {}), ids: pieces.concat(g.pieces.filter((p) => !pieces.includes(p))).map((p) => p.id),
      g: pieces.map((p) => ({ i: p.id, ...(p.area ? { a: 1 } : {}), p: line(p.pts) })) });
  }
  return out;
}
