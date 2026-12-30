// The search on /resorts/. It knows every ski area in the Pistio app and the towns near them, not only the ones with a page.
// Accents don't matter, nor one wrong letter in a longer word.

import { esc } from './render.js';

const flat = (s) => s.toLowerCase().replace(/ß/g, 'ss').replace(/ł/g, 'l').replace(/ø/g, 'o').replace(/æ/g, 'ae').replace(/đ/g, 'd').replace(/ı/g, 'i').normalize('NFD').replace(/\p{M}/gu, '').replace(/[’'`.]/g, '').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
/** Whether [a] and [b] differ by one letter: another, a missing one, one too many, or two swapped. */
function nearly(a, b) {
  if (Math.abs(a.length - b.length) > 1) return false;
  let i = 0; while (i < a.length && a[i] === b[i]) i++;
  return a.slice(i + 1) === b.slice(i + 1) || a.slice(i + 1) === b.slice(i) || a.slice(i) === b.slice(i + 1) || (a[i] === b[i + 1] && a[i + 1] === b[i] && a.slice(i + 2) === b.slice(i + 2));
}
/** How well [query] (flat) fits [name] (flat): 0 not at all. [loose]: with a wrong letter. */
export function fits(query, name, loose = false) {
  if (name === query) return 5;
  if (name.startsWith(query)) return 4;
  const words = name.split(' ');
  if (query.split(' ').every((w) => words.some((x) => x.startsWith(w)))) return 3;
  if (query.length > 3 && name.replace(/ /g, '').includes(query.replace(/ /g, ''))) return 2;
  return loose && query.split(' ').every((w) => words.some((x) => x.startsWith(w) || (w.length > 3 && (nearly(w, x) || nearly(w, x.slice(0, w.length)) || nearly(w, x.slice(0, w.length + 1)))))) ? 1 : 0;
}
const lands = new Intl.DisplayNames(['en'], { type: 'region' });
export const land = (c) => { try { return lands.of(c); } catch { return ''; } };
const SHOW = 8;
/** What fits [typed], best first: [{ id, name, country, town }]. [index]: search.json, [pages]: the ids with a page of their own and their names. */
export function find(typed, index, pages) {
  const query = flat(typed);
  if (query.length < 2) return [];
  index.flat ||= { areas: index.areas.map((a) => [a, flat(a[1])]), towns: index.towns.map((t) => [t, flat(t[0])]), own: [...pages].map(([id, name]) => [id, name, flat(name)]), of: new Map(index.areas.map((a) => [a[0], a])) };
  const { areas, towns, own, of } = index.flat;
  for (const loose of [false, true]) {
    const found = new Map(), add = (id, how, town) => { const had = found.get(id), a = of.get(id), n = how + (pages.has(id) ? 0.9 : 0); if (a && (!had || had.n < n)) found.set(id, { id, n, name: pages.get(id) || a[1], country: a[2], town }); };
    for (const [id, , name] of own) { const how = fits(query, name, loose); if (how) add(id, how); }
    for (const [a, name] of areas) { const how = fits(query, name, loose); if (how) add(a[0], how); }
    for (const [t, name] of towns) { const how = fits(query, name, loose); if (how) t[2].forEach((id, i) => add(id, how - 0.2 - i * 0.1, t[0])); }
    if (found.size) return [...found.values()].sort((a, b) => b.n - a.n || a.name.length - b.name.length || a.name.localeCompare(b.name)).slice(0, SHOW);
  }
  return [];
}

/** [line](id): the live status of a resort with a page. [load](): search.json, or null. [other](id): someone picked a ski area without a page. */
export function searchBox(form, meta, line, load, other) {
  const input = form.querySelector('input'), box = form.querySelector('.rz-found'), all = [...meta.resorts, ...(meta.quiet || [])], pages = new Map(all.map((r) => [r.id, r.name])), slugs = new Map(all.map((r) => [r.id, r.slug])), quiet = new Set((meta.quiet || []).map((r) => r.id)); let index = null, now = [];
  const show = (html) => { box.innerHTML = html; box.hidden = !html; };
  async function look() {
    const typed = input.value;
    if (flat(typed).length < 2) { now = []; return show(''); }
    index ||= await load();
    if (typed !== input.value) return;
    // Without the whole list, the resorts with a page still can be found.
    now = find(typed, index || { areas: all.map((r) => [r.id, r.name, '']), towns: [] }, pages);
    if (!now.length) return show(`<p role="status">No resort or town called “${esc(typed.trim())}”. Check the spelling, or look on the map.</p>`);
    show(`<ul class="rz-rows">${now.map((r, i) => {
      const page = slugs.get(r.id), l = page && (quiet.has(r.id) ? { state: 'none', text: 'piste map' } : line(r.id)), where = [r.town && flat(r.town) !== flat(r.name) ? `near ${r.town}` : '', r.country && land(r.country)].filter(Boolean).join(', '), small = page ? l.text : `${where}${where ? ' · ' : ''}no page yet`;
      const inside = `<i class="rz-dot ${page ? l.state : 'none'}"></i><span class="rz-name"><b>${esc(r.name)}</b><small>${esc(page && where ? `${where} · ${small}` : small)}</small></span>`;
      return `<li>${page ? `<a href="/resorts/${page}/" data-pick="${i}">${inside}</a>` : `<button type="button" data-pick="${i}">${inside}</button>`}</li>`;
    }).join('')}</ul>`);
  }
  const count = (id) => { if (!navigator.webdriver) fetch(`/api/resorts/${id}/searched`, { method: 'POST', keepalive: true }).catch(() => {}); };
  function pick(r) {
    count(r.id);
    const page = slugs.get(r.id);
    if (page) { location.href = `/resorts/${page}/`; return; }
    show(''); input.blur(); other(r.id);
  }
  input.addEventListener('focus', () => { load(); if (box.hidden && input.value) look(); });
  input.addEventListener('input', look);
  form.addEventListener('submit', async (e) => { e.preventDefault(); await look(); if (now[0]) pick(now[0]); });
  box.addEventListener('click', (e) => { const b = e.target.closest('[data-pick]'); if (!b) return; if (e.metaKey || e.ctrlKey || e.shiftKey) { count(now[b.dataset.pick].id); return; } e.preventDefault(); pick(now[b.dataset.pick]); });
  // Up and down go through the list, Escape leaves it.
  form.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') { show(''); input.focus(); return; }
    if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
    const all = [input, ...box.querySelectorAll('[data-pick]')], to = all[all.indexOf(document.activeElement) + (e.key === 'ArrowDown' ? 1 : -1)];
    if (to) { e.preventDefault(); to.focus(); }
  });
  document.addEventListener('pointerdown', (e) => { if (!form.contains(e.target)) box.hidden = true; });
  const before = new URLSearchParams(location.search).get('q');
  if (before) { input.value = before; look(); }
}
