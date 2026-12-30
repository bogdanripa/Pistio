// The map of a resort's page and of /resorts/: the picture of the ground (ground.mjs) with everything else drawn on it, on one canvas.
// Places are in the ground's pixels. What a closed slope looks like: docs/design-system.md, "Dotted lines".

import { closedPieces } from '../../../server/liveboard.js';
import { TONES } from './render.js';

const INK = '#1C2F63', FONT = 'Manrope, system-ui, sans-serif';
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));

/**
 * A map one can move and zoom. [ground]: { px, blank, more: [{ src, box }] }, with pictures of what's around it; [box]: what must fit, [x0, y0, x1, y1]; [paint](ctx, view) draws on the ground;
 * [tap](x, y) in the ground's pixels, [reach] = a finger's width there. On a phone one finger scrolls the page and two move the map, until it's full screen.
 * [start]: { x, y } to open on, as close as it goes. [beyond]("out" or "in", px, py): someone zooms on where this map ends; { out: true, in: true } says at which ends.
 */
export function viewer(root, { ground, picture, box, paint, tap, max = 7, start = null, beyond = {} }) {
  const canvas = root.querySelector('canvas'), ctx = canvas.getContext('2d');
  // The biggest first: the closer pictures go on top. Each is fetched when it's first in view.
  const pictures = [...(ground.more || []), ...(ground.blank ? [] : [{ src: picture, box: [0, 0, ...ground.px] }])].sort((a, b) => b.box[2] - b.box[0] - a.box[2] + a.box[0]), reach = pictures[0]?.box || [0, 0, ...ground.px];
  let W = 0, H = 0, dpr = 1, min = 1, view = null, asked = 0, anim = null, touched = false, around = '238,243,252';

  const fit = (b, room = 1) => Math.min(W / Math.max(1, b[2] - b[0]), H / Math.max(1, b[3] - b[1])) * room;
  const whole = () => ({ s: Math.max(min, fit(box, 0.9)), x: (box[0] + box[2]) / 2, y: (box[1] + box[3]) / 2 });
  /** The ground's edge stays outside the window, as long as the ground is big enough. */
  function hold(v) {
    const s = clamp(v.s, min, Math.max(max, min)), keep = (at, size, a, b) => (size / s >= b - a ? (a + b) / 2 : clamp(at, a + size / s / 2, b - size / s / 2));
    return { s, x: keep(v.x, W, reach[0], reach[2]), y: keep(v.y, H, reach[1], reach[3]) };
  }
  function size() {
    const w = root.clientWidth, h = root.clientHeight;
    if (!w || !h || (w === W && h === H)) return;
    W = w; H = h; dpr = Math.min(window.devicePixelRatio || 1, 2.5);
    canvas.width = Math.round(W * dpr); canvas.height = Math.round(H * dpr);
    min = Math.min(Math.max(W / (reach[2] - reach[0]), H / (reach[3] - reach[1])), fit(box, 0.9));
    view = hold(touched && view ? view : start ? { ...start, s: max } : whole());
    draw();
  }
  function draw() { if (!asked) asked = requestAnimationFrame(() => { asked = 0; if (view) now(); }); }
  function now() {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.fillStyle = `rgb(${around})`; ctx.fillRect(0, 0, W, H);
    const at = (x, y) => [(x - view.x) * view.s + W / 2, (y - view.y) * view.s + H / 2];
    ctx.imageSmoothingQuality = 'high';
    pictures.forEach((p, i) => {
      const [x, y] = at(p.box[0], p.box[1]), [u, w] = at(p.box[2], p.box[3]);
      // From far away the big one is enough, and nothing needs fetching for a speck.
      if (u < 0 || w < 0 || x > W || y > H || (i && u - x < 260)) return;
      if (!p.image) { p.image = new Image(); p.image.onload = () => { p.ready = true; if (!i) around = tone(p.image); draw(); }; p.image.src = p.src; }
      if (!p.ready) return;
      ctx.drawImage(p.image, x, y, u - x, w - y);
      // Where the window is taller or wider than the picture, its edge fades into its own colour.
      if (!i && (y > 0 || w < H)) for (const [from, to] of [[y, y + 70], [w, w - 70]]) { const g = ctx.createLinearGradient(0, from, 0, to); g.addColorStop(0, `rgba(${around},1)`); g.addColorStop(1, `rgba(${around},0)`); ctx.fillStyle = g; ctx.fillRect(0, Math.min(from, to) - 1, W, 72); }
      if (!i && (x > 0 || u < W)) for (const [from, to] of [[x, x + 70], [u, u - 70]]) { const g = ctx.createLinearGradient(from, 0, to, 0); g.addColorStop(0, `rgba(${around},1)`); g.addColorStop(1, `rgba(${around},0)`); ctx.fillStyle = g; ctx.fillRect(Math.min(from, to) - 1, 0, 72, H); }
    });
    paint(ctx, { ...view, W, H, at });
    root.classList.toggle('least', !beyond.out && ends(-1)); root.classList.toggle('most', !beyond.in && ends(1));
  }
  /** Whether there's no more to zoom, out (-1) or in (1). */
  const ends = (way) => (way < 0 ? view.s <= min * 1.01 : view.s >= Math.max(max, min) * 0.99);
  /** A gesture that begins where the map ends, and goes on for a while, leaves it. One that only arrives there doesn't. */
  let pushed = null;
  function push(k, px, py, fresh) {
    if (fresh) pushed = { way: Math.sign(Math.log(k)), at: ends(Math.sign(Math.log(k))), k: 0 };
    const way = pushed.way;
    if (!pushed.at || !beyond[way < 0 ? 'out' : 'in'] || !ends(way)) return;
    pushed.k += Math.log(k);
    if (pushed.k * way > 0.6) { pushed.at = false; beyond[way < 0 ? 'out' : 'in'](px, py); }
  }
  function go(to, ms = 320) {
    const from = view, t0 = performance.now(), end = hold(to);
    cancelAnimationFrame(anim);
    if (matchMedia('(prefers-reduced-motion:reduce)').matches) { view = end; draw(); return; }
    const step = (t) => { const k = clamp((t - t0) / ms, 0, 1), e = 1 - (1 - k) ** 3; view = { s: from.s * (end.s / from.s) ** e, x: from.x + (end.x - from.x) * e, y: from.y + (end.y - from.y) * e }; draw(); if (k < 1) anim = requestAnimationFrame(step); };
    anim = requestAnimationFrame(step);
  }
  /** Zooms by [k], with the place under (px, py) staying where it is. */
  function zoom(k, px = W / 2, py = H / 2, smooth = false) {
    touched = true;
    const s = clamp(view.s * k, min, Math.max(max, min)), gx = view.x + (px - W / 2) / view.s, gy = view.y + (py - H / 2) / view.s, to = { s, x: gx - (px - W / 2) / s, y: gy - (py - H / 2) / s };
    if (smooth) go(to, 220); else { cancelAnimationFrame(anim); view = hold(to); draw(); }
  }

  const fingers = new Map(), beside = matchMedia('(min-width:900px)'); let moved = 0, two = null, rolled = -1e9, coasting = !!start;
  const place = (e) => { const r = canvas.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; };
  const middle = () => { const [a, b] = [...fingers.values()]; return { x: (a[0] + b[0]) / 2, y: (a[1] + b[1]) / 2, d: Math.hypot(a[0] - b[0], a[1] - b[1]) || 1 }; };
  canvas.addEventListener('pointerdown', (e) => { if (e.button > 0) return; fingers.set(e.pointerId, place(e)); if (e.pointerType === 'mouse') canvas.setPointerCapture(e.pointerId); if (fingers.size === 1) moved = 0; else { moved = 99; two = middle(); pushed = null; } cancelAnimationFrame(anim); });
  canvas.addEventListener('pointermove', (e) => {
    const was = fingers.get(e.pointerId), at = place(e);
    if (!was) { if (e.pointerType === 'mouse') canvas.style.cursor = tap(...inside(at), 9 / view.s, true) ? 'pointer' : ''; return; }
    fingers.set(e.pointerId, at);
    if (fingers.size === 2) {
      const m = middle(); touched = true;
      view = { ...view, x: view.x - (m.x - two.x) / view.s, y: view.y - (m.y - two.y) / view.s };
      if (m.d !== two.d) push(m.d / two.d, m.x, m.y, !pushed); zoom(m.d / two.d, m.x, m.y); two = m;
    } else if (fingers.size === 1) {
      moved += Math.hypot(at[0] - was[0], at[1] - was[1]);
      if (moved > 5) { touched = true; view = hold({ ...view, x: view.x - (at[0] - was[0]) / view.s, y: view.y - (at[1] - was[1]) / view.s }); draw(); }
    }
  });
  const inside = ([px, py]) => [view.x + (px - W / 2) / view.s, view.y + (py - H / 2) / view.s];
  const up = (e) => { const had = fingers.delete(e.pointerId); if (had && e.type === 'pointerup' && moved <= 8 && !fingers.size) tap(...inside(place(e)), (e.pointerType === 'mouse' ? 9 : 22) / view.s, false); };
  canvas.addEventListener('pointerup', up); canvas.addEventListener('pointercancel', up);
  // Safari zooms the whole page with two fingers unless told not to.
  canvas.addEventListener('touchmove', (e) => { if (e.touches.length > 1 && e.cancelable) e.preventDefault(); }, { passive: false });
  canvas.addEventListener('wheel', (e) => {
    // The gesture that led here from a resort's map still rolls on for a moment: it mustn't zoom this one too.
    if (coasting) { if (e.timeStamp < 600 || e.timeStamp - rolled < 180) { rolled = e.timeStamp; e.preventDefault(); return; } coasting = false; }
    // All the way out, the wheel scrolls the page again: unless the map stays beside the page and there's another one to go to.
    if (e.deltaY > 0 && ends(-1) && !(beyond.out && (e.ctrlKey || beside.matches || root.classList.contains('full')))) return;
    e.preventDefault(); if (!e.deltaY) return;
    const k = Math.exp(-clamp(e.deltaY * (e.deltaMode ? 24 : 1), -120, 120) * (e.ctrlKey ? 0.012 : 0.0032)), fresh = e.timeStamp - rolled > 180 || (pushed && Math.sign(Math.log(k)) !== pushed.way);
    rolled = e.timeStamp; push(k, ...place(e), fresh || !pushed); zoom(k, ...place(e));
  }, { passive: false });
  canvas.addEventListener('dblclick', (e) => zoom(2, ...place(e), true));
  root.addEventListener('click', (e) => {
    const b = e.target.closest('button[data-map]');
    if (!b) return;
    if (b.dataset.map === 'in') { if (ends(1) && beyond.in) beyond.in(W / 2, H / 2); else zoom(1.8, W / 2, H / 2, true); }
    // The whole resort in view is far enough: a last bit of zoom would look like a button that doesn't work.
    if (b.dataset.map === 'out') { if (beyond.out && view.s <= whole().s * 1.05) beyond.out(); else zoom(1 / 1.8, W / 2, H / 2, true); }
    if (b.dataset.map === 'full') full(!root.classList.contains('full'));
  });
  function full(on) {
    root.classList.toggle('full', on); document.documentElement.classList.toggle('rz-still', on);
    const b = root.querySelector('[data-map="full"]'); b.querySelector('span').textContent = on ? 'Close map' : 'Full map';
    touched = false; size();
  }
  addEventListener('keydown', (e) => { if (e.key === 'Escape' && root.classList.contains('full')) full(false); });
  new ResizeObserver(size).observe(root); size();
  document.fonts?.ready.then(draw);
  return {
    draw, zoom, full, s: () => view.s, on: (x, y) => [(x - view.x) * view.s + W / 2, (y - view.y) * view.s + H / 2],
    /** Brings [b] into view, above whatever covers the bottom [below] px. */
    show(b, below = 0, most = 2.6) { touched = true; const s = clamp(Math.min(W / Math.max(1, b[2] - b[0]), (H - below) / Math.max(1, b[3] - b[1])) * 0.62, Math.max(min, view.s), Math.max(most, view.s)); go({ s, x: (b[0] + b[2]) / 2, y: (b[1] + b[3]) / 2 + below / 2 / s }, 480); },
    whole() { go(whole()); },
  };
}

/** A picture's colour on the whole: "r,g,b". */
function tone(image) { const c = document.createElement('canvas'); c.width = c.height = 1; const g = c.getContext('2d'); g.drawImage(image, 0, 0, 1, 1); return [...g.getImageData(0, 0, 1, 1).data].slice(0, 3).join(','); }

/** Which names fit: a box that touches one before it stays away. */
function room() {
  const taken = [];
  return (x, y, w, h, gap = 3) => { const b = [x - w / 2 - gap, y - h / 2 - gap, x + w / 2 + gap, y + h / 2 + gap]; if (taken.some((t) => b[0] < t[2] && b[2] > t[0] && b[1] < t[3] && b[3] > t[1])) return false; taken.push(b); return true; };
}
function text(ctx, words, x, y, { size = 12, weight = 800, colour = INK, halo = 3.5, align = 'center' } = {}) {
  ctx.font = `${weight} ${size}px ${FONT}`; ctx.textAlign = align; ctx.textBaseline = 'middle';
  if (halo) { ctx.lineWidth = halo; ctx.lineJoin = 'round'; ctx.strokeStyle = 'rgba(255,255,255,.92)'; ctx.strokeText(words, x, y); }
  ctx.fillStyle = colour; ctx.fillText(words, x, y);
}
const wide = (ctx, words, size, weight = 800) => { ctx.font = `${weight} ${size}px ${FONT}`; return ctx.measureText(words).width; };
function towns(ctx, v, places, free, from) {
  for (const p of places) {
    if (p.k > 2 && v.s < 0.7 + (p.k - 2) * 0.35) continue;
    const [x, y] = v.at(...p.at), size = p.k < 2 ? 15 : p.k === 2 ? 13 : 12, w = wide(ctx, p.n, size, 700);
    if (x < 0 || y < 0 || x > v.W || y > v.H || !free(x, y, w, size + 2, 5)) continue;
    text(ctx, p.n, x, y, { size, weight: 700, colour: from || '#42506F', halo: 4 });
  }
}
/** The towns of an area that goes across several, as in the app (shared PisteMapStyle): fewer from far away, with air around them. */
const TOWNS_UNTIL = 13.5;
function across(ctx, v, list, zoom, free) {
  for (const t of list) {
    const [x, y] = v.at(...t.at);
    if (zoom >= t.z && x > 0 && y > 0 && x < v.W && y < v.H && free(x, y, 7.5 * t.n.length + 26, 30, 0)) text(ctx, t.n, x, y, { size: 13, weight: 700, colour: '#051840', halo: 4 });
  }
}

/** The slopes that are dotted: closed today, and pieces the resort's list doesn't have that lead nowhere without those (shared LoosePieces.kt). */
export function dotted(features, live, now, places = []) {
  const shut = closedPieces(live, now);
  if (!shut.size) return shut;
  const listed = new Set((live.status.items || []).flatMap((i) => i.ways)), all = features.flatMap((f) => f.g.map((g) => ({ id: g.i, lift: f.k === 'lift', area: g.a, p: g.p })));
  const near = (x, y, q, reach) => { for (let i = 0; i + 3 < q.length; i += 2) if (away(x, y, q[i], q[i + 1], q[i + 2], q[i + 3]) < reach) return true; return false; };
  const joins = new Map(), loose = all.filter((a) => !a.lift && !a.area && !listed.has(a.id) && a.p.length >= 4);
  for (const a of loose) {
    joins.set(a, [[a.p[0], a.p[1]], a.p.slice(-2)].map(([x, y]) => ({
      town: places.some((t) => t.k < 4 && Math.hypot(t.at[0] * 10 - x, t.at[1] * 10 - y) < 350),
      with: all.filter((o) => o !== a && o.p.length >= 4 && (o.lift ? [[o.p[0], o.p[1]], o.p.slice(-2)].some(([u, w]) => Math.hypot(u - x, w - y) < 120) : near(x, y, o.p, 14))),
    })));
  }
  const out = new Set(shut);
  for (let again = true; again;) {
    again = false;
    for (const a of loose) {
      if (out.has(a.id)) continue;
      const ends = joins.get(a);
      if (!ends.some((e) => e.with.some((o) => out.has(o.id))) || ends.every((e) => e.town || e.with.some((o) => !out.has(o.id)))) continue;
      out.add(a.id); again = true;
    }
  }
  return out;
}
/** The apps' badges for places (PisteMapStyle.kt, LiftIcons.SKIS): a hut, a B, a pair of skis, or WC, green where no stairs lead to it. */
const PLACE = { food: '#8A4B16', bar: '#7A3E9D', rent: '#006B7D', wc: '#4A5560', flat: '#13915F' };
const SKIS = 'M8.6 4 L9.4 1.7 L10.6 0.4 L11.8 1.6 L11.6 3.9 L11 5.8 L5.1 23.8 L2.5 23 Z M5.4 9.7 L10.5 11.4 L9 16.2 L3.9 14.5 Z M17.6 4 L18.4 1.7 L19.6 0.4 L20.8 1.6 L20.6 3.9 L20 5.8 L14.1 23.8 L11.5 23 Z M14.4 9.7 L19.5 11.4 L18 16.2 L12.9 14.5 Z';
let skis = null;
function placeBadge(ctx, p, x, y, picked) {
  const [w, h, r] = p.k === 'wc' ? [22, 15, 2.5] : [20, 20, 3.5], box = (more, colour) => { ctx.beginPath(); ctx.roundRect(x - w / 2 - more, y - h / 2 - more, w + more * 2, h + more * 2, r + more * 0.7); ctx.fillStyle = colour; ctx.fill(); };
  if (picked) { box(7, '#fff'); box(5, '#00D8CC'); }
  box(1.5, '#fff'); box(0, PLACE[p.k === 'wc' && p.w === 'flat' ? 'flat' : p.k]);
  ctx.fillStyle = '#fff';
  if (p.k === 'food') { ctx.beginPath(); ctx.moveTo(x - 6, y - 0.5); ctx.lineTo(x, y - 6.5); ctx.lineTo(x + 6, y - 0.5); ctx.closePath(); ctx.fill(); ctx.fillRect(x - 4, y - 1, 8, 7); }
  else if (p.k === 'rent') { ctx.save(); ctx.translate(x - 7, y - 7); ctx.scale(14 / 24, 14 / 24); ctx.fill(skis ||= new Path2D(SKIS)); ctx.restore(); }
  else text(ctx, p.k === 'bar' ? 'B' : 'WC', x, y + 0.5, { size: p.k === 'bar' ? 12 : 10, colour: '#fff', halo: 0 });
}
/** From a point to a piece of line. */
function away(x, y, x1, y1, x2, y2) { const dx = x2 - x1, dy = y2 - y1, k = clamp(((x - x1) * dx + (y - y1) * dy) / (dx * dx + dy * dy || 1), 0, 1); return Math.hypot(x - x1 - k * dx, y - y1 - k * dy); }

/** The box around [features]' lines, in the ground's pixels. */
export function boxOf(features) {
  const b = [Infinity, Infinity, -Infinity, -Infinity];
  for (const f of features) for (const { p } of f.g) for (let i = 0; i < p.length; i += 2) { b[0] = Math.min(b[0], p[i] / 10); b[1] = Math.min(b[1], p[i + 1] / 10); b[2] = Math.max(b[2], p[i] / 10); b[3] = Math.max(b[3], p[i + 1] / 10); }
  return b;
}

/** A resort's map. [onPick](feature, place or null) after a tap. */
export function resortMap(root, map, picture, onPick, onOut) {
  const { features, ground, places = [] } = map; let shut = new Set(), picked = null, shown = [];
  for (const f of features) { f.box = boxOf([f]); f.line = f.g.reduce((a, b) => (b.p.length > a.p.length ? b : a)); f.number = f.n.match(/^(\d{1,3}[a-z]?)\b/i)?.[1] || null; }
  const slopes = features.filter((f) => f.k === 'slope'), lifts = features.filter((f) => f.k === 'lift');
  function trace(ctx, v, p) { ctx.beginPath(); for (let i = 0; i < p.length; i += 2) { const [x, y] = v.at(p[i] / 10, p[i + 1] / 10); if (i) ctx.lineTo(x, y); else ctx.moveTo(x, y); } }
  const seen = (f, v) => { const [x0, y0] = v.at(f.box[0], f.box[1]), [x1, y1] = v.at(f.box[2], f.box[3]); return x1 > -20 && y1 > -20 && x0 < v.W + 20 && y0 < v.H + 20; };
  /** The place [k] of the way along a line. */
  function along(p, k) {
    let all = 0; const parts = []; for (let i = 0; i + 3 < p.length; i += 2) { const d = Math.hypot(p[i + 2] - p[i], p[i + 3] - p[i + 1]); parts.push(d); all += d; }
    let left = all * k; for (let i = 0; i < parts.length; i++) { if (left <= parts[i]) { const q = parts[i] ? left / parts[i] : 0; return [(p[i * 2] + (p[i * 2 + 2] - p[i * 2]) * q) / 10, (p[i * 2 + 1] + (p[i * 2 + 3] - p[i * 2 + 1]) * q) / 10]; } left -= parts[i]; }
    return [p[0] / 10, p[1] / 10];
  }

  function paint(ctx, v) {
    const width = clamp(3.4 * Math.sqrt(v.s), 2.4, 7.5), show = features.filter((f) => seen(f, v)); ctx.lineCap = 'round'; ctx.lineJoin = 'round';
    const each = (list, off, use) => { for (const f of list) if (show.includes(f)) for (const g of f.g) if (shut.has(g.i) === off) use(f, g); };
    const stroke = (g, colour, w, dash) => { trace(ctx, v, g.p); ctx.strokeStyle = colour; ctx.lineWidth = w; ctx.setLineDash(dash || []); ctx.stroke(); ctx.setLineDash([]); };
    for (const f of slopes) if (show.includes(f)) for (const g of f.g) if (g.a) { trace(ctx, v, g.p); ctx.globalAlpha = shut.has(g.i) ? 0.12 : 0.3; ctx.fillStyle = TONES[f.c]; ctx.fill(); ctx.globalAlpha = 1; }
    if (picked?.g) for (const g of picked.g) { stroke(g, '#fff', width + 13); stroke(g, '#00D8CC', width + 9); }
    ctx.globalAlpha = 0.55;
    each(slopes, true, (f, g) => { if (!g.a) stroke(g, TONES[f.c], width * 0.6, [0.01, width * 1.35]); });
    each(lifts, true, (_, g) => stroke(g, INK, width * 0.6, [0.01, width * 1.35]));
    ctx.globalAlpha = 1;
    each(slopes, false, (_, g) => { if (!g.a) stroke(g, '#fff', width + 2.6); });
    each(slopes, false, (f, g) => { if (!g.a) stroke(g, TONES[f.c], width); });
    each(lifts, false, (_, g) => stroke(g, '#fff', width * 0.62 + 2.4));
    each(lifts, false, (_, g) => stroke(g, INK, width * 0.62));
    // A lift is told from a black slope by its stations.
    each(lifts, false, (_, g) => { for (const i of [0, g.p.length - 2]) { const [x, y] = v.at(g.p[i] / 10, g.p[i + 1] / 10); ctx.beginPath(); ctx.arc(x, y, clamp(width * 0.85, 2.6, 5.5), 0, 7); ctx.fillStyle = '#fff'; ctx.fill(); ctx.lineWidth = 2; ctx.strokeStyle = INK; ctx.stroke(); } });

    const free = room(), off = (f) => f.g.every((g) => shut.has(g.i));
    free(v.W - 28, v.H - 80, 56, 160); // the buttons
    if (picked?.g && picked.n) mark(ctx, v, picked, free, off(picked), true);
    // Which valley is which, until one fills the screen; from there on the villages of the ground.
    const level = Math.log2(v.s * ground.w), zoom = ground.towns ? level : 99, near = zoom >= TOWNS_UNTIL;
    // Badges where they fit, from the app's zooms on, before the slopes' numbers, which find another spot on their line. Plain toilets come last.
    const badges = [], put = (list) => { for (const p of list) { const [x, y] = v.at(...p.at); if ((level >= p.z || p === picked) && x > -12 && y > -12 && x < v.W + 12 && y < v.H + 12 && !badges.includes(p) && (free(x, y, 26, 26, 0) || p === picked)) badges.push(p); } };
    if (picked && !picked.g) put([picked]);
    if (near) towns(ctx, v, ground.places.filter((p) => p.k < 3), free); else across(ctx, v, ground.towns, zoom, free);
    put(places.filter((p) => p.k !== 'wc' || p.w === 'flat'));
    const inOrder = [...show].filter((f) => f !== picked && f.n).sort((a, b) => off(a) - off(b) || b.m - a.m);
    for (const f of inOrder) if (f.k === 'slope' && f.number) mark(ctx, v, f, free, off(f));
    for (const f of inOrder) if (!f.number) mark(ctx, v, f, free, off(f));
    put(places);
    for (const p of badges) placeBadge(ctx, p, ...v.at(...p.at), p === picked);
    shown = badges;
    if (near) towns(ctx, v, ground.places.filter((p) => p.k > 2), free);
    for (const p of ground.peaks) {
      const [x, y] = v.at(...p.at), words = `${p.n ? `${p.n} ` : ''}${p.m}`, w = wide(ctx, words, 11, 700);
      if ((v.s < 0.55 && !p.n) || !free(x, y + 6, w, 26)) continue;
      ctx.beginPath(); ctx.moveTo(x, y - 5); ctx.lineTo(x + 5, y + 3); ctx.lineTo(x - 5, y + 3); ctx.closePath(); ctx.fillStyle = '#6B7796'; ctx.fill(); text(ctx, words, x, y + 12, { size: 11, weight: 700, colour: '#5C6886' });
    }
  }
  /** A slope's number, or a name: on its line, where there's room. */
  function mark(ctx, v, f, free, off, must = false) {
    const across = Math.hypot(f.box[2] - f.box[0], f.box[3] - f.box[1]) * v.s;
    if (!must && across < (f.number ? 16 : 26)) return;
    const name = f.number ? f.n.slice(f.number.length).trim() : f.n, size = 12, full = name && (must || across > wide(ctx, name, size) * 1.25);
    if (!f.number && !full) return;
    for (const k of [0.5, 0.35, 0.65, 0.2, 0.8]) {
      const [x, y] = v.at(...along(f.line.p, k));
      if (x < 10 || y < 10 || x > v.W - 10 || y > v.H - 10) continue;
      const colour = f.k === 'lift' ? (off ? '#8390AC' : INK) : TONES[f.c];
      if (f.number) {
        const w = Math.max(20, wide(ctx, f.number, 12) + 9);
        if (!free(x, y, w, 20) && !must) continue;
        ctx.beginPath(); ctx.roundRect(x - w / 2, y - 10, w, 20, off ? 10 : 6); ctx.fillStyle = off ? '#fff' : colour; ctx.fill(); ctx.lineWidth = 2; ctx.strokeStyle = off ? colour : '#fff'; ctx.stroke();
        text(ctx, f.number, x, y + 0.5, { size: 12, colour: off ? colour : '#fff', halo: 0 });
        if (full && across > 140) { const long = wide(ctx, name, size); if (free(x + w / 2 + 6 + long / 2, y, long, 16) || must) text(ctx, name, x + w / 2 + 5, y, { size, colour, align: 'left' }); }
      } else {
        if (!free(x, y, wide(ctx, name, size), 16) && !must) continue;
        text(ctx, name, x, y, { size, colour });
      }
      return;
    }
  }

  // Close enough for the app's last badges (zoom 15), also in the biggest areas.
  const v = viewer(root, { ground, picture, box: boxOf(features), max: Math.max(7, 2 ** 15.2 / ground.w), beyond: { out: onOut }, paint, tap(x, y, reach, only) {
    let best = null, least = reach * 1.1;
    for (const p of shown) { const d = Math.hypot(x - p.at[0], y - p.at[1]) - 4 / v.s(); if (d < least) { least = d; best = p; } }
    if (best) { if (!only) onPick(best); return best; }
    least = reach;
    for (const f of features) {
      if (x < f.box[0] - reach || y < f.box[1] - reach || x > f.box[2] + reach || y > f.box[3] + reach) continue;
      for (const { p } of f.g) for (let i = 0; i + 3 < p.length; i += 2) { const d = away(x, y, p[i] / 10, p[i + 1] / 10, p[i + 2] / 10, p[i + 3] / 10); if (d < least) { least = d; best = f; } }
    }
    if (!only) onPick(best);
    return best;
  } });
  return {
    live(live, now) { shut = dotted(features, live, now, ground.places); v.draw(); },
    pick(f, move) { picked = f; if (f?.g && move) v.show(f.box, 90); v.draw(); },
    full: v.full,
  };
}

/**
 * The map of all the resorts. [pins], those with a page: [{ id, slug, name, at, state, count }]. The others come later (rest): small dots.
 * [onPick](pin or other) after a tap, or null. [home]: the resort it opens on. [onIn](pin or other): someone zooms on, over a resort with a page (it has a slug).
 */
export function pinMap(root, ground, picture, pins, onPick, { home = null, onIn } = {}) {
  let rest = [], picked = null;
  const xs = pins.map((p) => p.at[0]), ys = pins.map((p) => p.at[1]), DOT = { open: '#0B9E6E', closed: '#FF4D2E', night: '#3B4A78', old: '#7C89A8', unknown: '#7C89A8' }; let groups = [];
  /** Pins that would cover each other are one, until there's room. */
  function group(v) {
    const out = [];
    for (const p of pins) { const [x, y] = v.at(...p.at), near = out.find((g) => Math.hypot(g.x - x, g.y - y) < 40); if (near) { near.of.push(p); near.x += (x - near.x) / near.of.length; near.y += (y - near.y) / near.of.length; } else out.push({ x, y, of: [p] }); }
    return out;
  }
  function paint(ctx, v) {
    groups = group(v).map((g) => ({ ...g, gx: v.x + (g.x - v.W / 2) / v.s, gy: v.y + (g.y - v.H / 2) / v.s })); const free = room();
    for (const g of groups) free(g.x, g.y, 32, 32, 0);
    const r = clamp(1.2 + Math.log2(v.s + 1) * 1.5, 1.5, 5.5), shown = [];
    ctx.beginPath();
    for (const p of rest) { const [x, y] = v.at(...p.at); if (x < -9 || y < -9 || x > v.W + 9 || y > v.H + 9) continue; shown.push([p, x, y]); ctx.moveTo(x + r, y); ctx.arc(x, y, r, 0, 7); }
    ctx.lineWidth = r > 3 ? 2 : 1; ctx.strokeStyle = '#fff'; ctx.stroke(); ctx.fillStyle = '#5B6C99'; ctx.fill();
    // One with a page of its own is a bit more than a dot.
    ctx.beginPath(); for (const [p, x, y] of shown) if (p.slug) { ctx.moveTo(x + r + 1.5, y); ctx.arc(x, y, r + 1.5, 0, 7); } ctx.stroke(); ctx.fillStyle = INK; ctx.fill();
    if (home) { const [x, y] = v.at(...home.at), q = pins.includes(home) ? 19 : r + 8; ctx.beginPath(); ctx.arc(x, y, q, 0, 7); ctx.fillStyle = '#00D8CC'; ctx.fill(); if (!pins.includes(home)) { ctx.beginPath(); ctx.arc(x, y, r + 4, 0, 7); ctx.fillStyle = '#fff'; ctx.fill(); ctx.beginPath(); ctx.arc(x, y, r + 1.5, 0, 7); ctx.fillStyle = INK; ctx.fill(); } }
    const names = [];
    for (const g of groups) if (g.of.length === 1) {
      const [p] = g.of, w = wide(ctx, p.name, 13), low = p.count ? wide(ctx, p.count, 11, 700) : 0, most = Math.max(w, low), h = p.count ? 32 : 18;
      const spot = [[1, 0], [-1, 0], [0, 1], [0, -1]].find(([dx, dy]) => { const x = g.x + dx * (most / 2 + 19), y = g.y + dy * (h / 2 + 17); return x - most / 2 > 4 && x + most / 2 < v.W - 4 && free(x, y, most, h, 2); });
      if (spot) names.push([p, g.x + spot[0] * (most / 2 + 19), g.y + spot[1] * (h / 2 + 17)]);
    }
    if (picked) {
      const [x, y] = v.at(...picked.at);
      ctx.beginPath(); ctx.arc(x, y, r + 7, 0, 7); ctx.fillStyle = '#00D8CC'; ctx.fill(); ctx.beginPath(); ctx.arc(x, y, r + 3, 0, 7); ctx.fillStyle = '#fff'; ctx.fill(); ctx.beginPath(); ctx.arc(x, y, r + 0.5, 0, 7); ctx.fillStyle = '#5B6C99'; ctx.fill();
      free(x, y, 22, 22, 0); free(x, y - 25, wide(ctx, picked.name, 13), 16, 2); text(ctx, picked.name, x, y - 24, { size: 13, colour: '#051840', halo: 4 });
    }
    towns(ctx, v, ground.places, free, '#8A96B2');
    if (v.s > 2.2) for (const [p, x, y] of shown.toSorted((a, b) => !!b[0].slug - !!a[0].slug)) { const w = wide(ctx, p.name, 12, 700); if (p !== picked && w < 190 && free(x, y + r + 9, w, 14, 2)) text(ctx, p.name, x, y + r + 9, { size: 12, weight: 700, colour: p.slug ? '#051840' : '#42506F' }); }
    for (const g of groups) {
      const many = g.of.length > 1, states = g.of.map((p) => p.state), state = ['open', 'closed', 'night'].find((s) => states.includes(s)) || 'old', r = many ? 16 : 11;
      ctx.beginPath(); ctx.arc(g.x, g.y, r + 3, 0, 7); ctx.fillStyle = '#fff'; ctx.shadowColor = 'rgba(5,24,64,.35)'; ctx.shadowBlur = 8; ctx.fill(); ctx.shadowBlur = 0;
      ctx.beginPath(); ctx.arc(g.x, g.y, r, 0, 7); ctx.fillStyle = many ? INK : DOT[state]; ctx.fill();
      if (many) text(ctx, String(g.of.length), g.x, g.y + 0.5, { size: 15, colour: '#fff', halo: 0 });
      if (many && states.includes('open')) { ctx.beginPath(); ctx.arc(g.x + 12, g.y - 12, 5, 0, 7); ctx.fillStyle = DOT.open; ctx.fill(); ctx.lineWidth = 2; ctx.strokeStyle = '#fff'; ctx.stroke(); }
    }
    for (const [p, x, y] of names) { text(ctx, p.name, x, y - (p.count ? 7 : 0), { size: 13, colour: '#051840', halo: 4 }); if (p.count) text(ctx, p.count, x, y + 9, { size: 11, weight: 700, colour: p.state === 'open' ? '#08734F' : '#42506F', halo: 4 }); }
  }
  /** The resort with a page nearest to a place on the screen, if it's right there. */
  function under(px, py) {
    const near = [...pins, ...rest.filter((p) => p.slug)].map((p) => { const [x, y] = v.on(...p.at); return [p, Math.hypot(x - px, y - py)]; }).sort((a, b) => a[1] - b[1])[0];
    if (near?.[1] < 60) onIn(near[0]);
  }
  const v = viewer(root, { ground, picture, max: 10, start: home && { x: home.at[0], y: home.at[1] }, beyond: { in: onIn && under }, box: [Math.min(...xs) - 60, Math.min(...ys) - 40, Math.max(...xs) + 60, Math.max(...ys) + 40], paint, tap(x, y, reach, only) {
    const near = groups.map((g) => [g, Math.hypot(g.gx - x, g.gy - y)]).filter(([, d]) => d < reach * 2).sort((a, b) => a[1] - b[1])[0]?.[0];
    if (!near) {
      let other = null, least = reach;
      for (const p of rest) { const d = Math.hypot(p.at[0] - x, p.at[1] - y); if (d < least) { least = d; other = p; } }
      if (!only) onPick(other);
      return other;
    }
    if (only) return near;
    if (near.of.length === 1) onPick(near.of[0]);
    else { const px = near.of.map((p) => p.at[0]), py = near.of.map((p) => p.at[1]), pad = 6; v.show([Math.min(...px) - pad, Math.min(...py) - pad, Math.max(...px) + pad, Math.max(...py) + pad], 0, 10); }
    return near;
  } });
  return {
    draw: v.draw, full: v.full,
    others(list) { rest = list; v.draw(); },
    pick(p, move) { picked = p; if (p && move) v.show([p.at[0] - 8, p.at[1] - 8, p.at[0] + 8, p.at[1] + 8], 90, 5); v.draw(); },
  };
}
