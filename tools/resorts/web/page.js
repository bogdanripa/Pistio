// What makes a resort's page live: the map, the status every minute, and a fresh read of the resort's board when a person is there.

import { boardAt } from '../../../server/liveboard.js';
import { pinMap, resortMap } from './map.js';
import { land, searchBox } from './search.js';
import { cardHtml, headHtml, listsHtml, otherHtml, placeHtml, resortLine, resortsHtml, sentence, weatherHtml, webcamsHtml } from './render.js';

const root = document.querySelector('.rz'), mapBox = root.querySelector('.rz-map'), here = root.dataset.slug, part = (name) => root.querySelector(`[data-part="${name}"]`);
const nowS = () => Math.floor(Date.now() / 1000), EVERY = 5 * 60_000, READ_AGAIN = 1800;
const given = () => { try { return JSON.parse(document.getElementById('rz-live').textContent.replace(/<!--.*?-->/g, '')); } catch { return null; } };
const json = async (url, init) => { const r = await fetch(url, init); if (!r.ok) throw new Error(`${url}: ${r.status}`); return r.json(); };
function fill(name, html) { const at = part(name); if (at && at.innerHTML !== html) at.innerHTML = html; }

/** The newest answer: through Cloudflare, which also has a copy when our server is off. */
function keepAsking(url, use) {
  let asked = Date.now();
  const ask = async () => { asked = Date.now(); try { use(await json(url)); } catch { use(null); } };
  // A board is read every 15 minutes at most: asking more often would only cost.
  setInterval(() => { if (!document.hidden) ask(); }, EVERY);
  document.addEventListener('visibilitychange', () => { if (!document.hidden && Date.now() - asked > 60_000) ask(); });
  return ask;
}
/** Calls [use] once a person does something on the page: robots only read it. */
function person(use) {
  if (navigator.webdriver) return;
  const kinds = ['pointerdown', 'pointermove', 'wheel', 'touchstart', 'keydown'], on = (e) => {
    // A mouse that lies still under a new page "moves" too.
    if (!e.isTrusted || (e.type === 'pointermove' && !e.movementX && !e.movementY)) return;
    use();
  };
  for (const k of kinds) addEventListener(k, on, { passive: true });
}

/** From a resort to the map of all of them and back, as one map: Back returns. A map on the full screen stays that way. */
function leave(to) { try { if (mapBox.classList.contains('full')) sessionStorage.setItem('rz-full', '1'); } catch { /* then it isn't */ } location.href = to; }
function wasFull() { try { const was = sessionStorage.getItem('rz-full'); sessionStorage.removeItem('rz-full'); return !!was; } catch { return false; } }

async function resortPage() {
  let live = given(), picked = null, looked = 0, map = null;
  const meta = await json(`/resorts/${here}/map.json`).catch(() => null);
  if (!meta) { mapBox.classList.add('failed'); return; }

  function render() {
    const now = nowS(), opened = [...root.querySelectorAll('details[data-more][open]')].map((d) => d.dataset.more), said = sentence(live, now, meta.name);
    if (!meta.quiet) fill('head', headHtml(live, now));
    fill('weather', weatherHtml(live, now, meta.tz)); fill('webcams', webcamsHtml(live)); fill('say', said ? `<p>${esc(said)}</p>` : '');
    // Not while someone goes through it with the keyboard: their place would be lost.
    if (!part('lists').contains(document.activeElement)) fill('lists', listsHtml(meta, live, now, opened));
    fill('card', !picked ? '' : picked.g ? cardHtml(meta, picked, live, now) : placeHtml(picked));
    mapBox.classList.toggle('dots', !!live && boardAt(live, now).items.some((i) => i.closedUntil > now));
    map?.live(live, now);
  }
  function pick(f, { move = false, address = true } = {}) {
    picked = f; map?.pick(f, move); render();
    if (address) history.replaceState(null, '', `/resorts/${here}/${f?.g ? `${f.s}/` : ''}`);
    document.title = f?.n ? `${f.n}, ${meta.name} · Pistio` : root.dataset.title;
  }
  const wayAt = (path) => { const s = path.split('/')[3]; return s ? meta.features.find((f) => f.s === s) : null; };
  map = resortMap(mapBox, meta, `/resorts/${here}/ground.jpg`, (f) => pick(f), () => leave(`/resorts/#${here}`));
  if (wasFull()) map.full(true);
  root.addEventListener('click', async (e) => {
    const a = e.target.closest('.rz-rows a');
    if (a && !e.metaKey && !e.ctrlKey && !e.shiftKey) {
      const f = wayAt(new URL(a.href).pathname);
      if (f) { e.preventDefault(); a.blur(); pick(f, { move: true }); if (mapBox.getBoundingClientRect().top < 0 || mapBox.getBoundingClientRect().bottom > innerHeight + 40) mapBox.scrollIntoView({ block: 'center', behavior: 'smooth' }); }
    }
    if (e.target.closest('[data-close]')) pick(null);
    const share = e.target.closest('[data-share]');
    if (share) {
      const url = location.origin + `/resorts/${here}/${picked ? `${picked.s}/` : ''}`;
      if (navigator.share && matchMedia('(pointer:coarse)').matches) navigator.share({ title: document.title, url }).catch(() => {});
      else { let done = true; try { await navigator.clipboard.writeText(url); } catch { done = false; } const words = share.querySelector('span'); if (done) { words.textContent = 'Link copied'; share.classList.add('said'); setTimeout(() => { words.textContent = 'Share'; share.classList.remove('said'); }, 2000); } else prompt('Link', url); }
    }
  });
  const first = wayAt(location.pathname);
  if (first) pick(first, { move: true, address: false }); else render();
  // No live status here: only the weather and the webcams, once, straight from our server. Without it the page goes without.
  if (meta.quiet) {
    if (!navigator.webdriver) try { live = { ...(await json(`/api/resorts/${root.dataset.id}/around`)), status: null }; render(); } catch { /* no weather, then */ }
    return;
  }
  const ask = keepAsking(`/resorts/${here}/live.json`, (a) => { if (a && a.now >= (live?.now ?? 0)) live = a; else if (!a && live) live = { ...live, copy: true }; render(); });
  if (!live) ask();
  setInterval(() => { if (!document.hidden) render(); }, 60_000);

  // Bogdan, 2026-12-30: "refreshing for visitors - only for humans please, not robots". The server has the same rules, and more.
  person(async () => {
    const now = nowS();
    // A resort we've just begun to monitor has no status yet: its first visitor gets the first one.
    if (now - looked < READ_AGAIN || !live || (live.status && now - live.status.checkedAt < READ_AGAIN)) return;
    // Outside these hours nobody reads boards (the server's LOOK).
    const hour = Number(new Intl.DateTimeFormat('en-GB', { hour: 'numeric', hourCycle: 'h23', timeZone: meta.tz }).format(new Date()));
    if (hour < 7 || hour >= 18) return;
    looked = now; root.classList.add('asking');
    // Someone else may have asked since this page was opened: then Cloudflare has it already, and our server isn't needed.
    await ask();
    if (live?.status && nowS() - live.status.checkedAt < READ_AGAIN) { root.classList.remove('asking'); render(); return; }
    try { const a = await json(`/api/resorts/${root.dataset.id}/look`, { method: 'POST' }); if (a.now >= (live?.now ?? 0)) live = a; } catch { /* the last status stays, with its time */ }
    root.classList.remove('asking'); render();
  });
}

async function allPage() {
  let all = given();
  const meta = await json('/resorts/list.json').catch(() => null);
  if (!meta) { mapBox.classList.add('failed'); return; }
  const pins = meta.resorts.map((r) => ({ slug: r.slug, id: r.id, name: r.name.replace(/ \(.*/, ''), at: r.at, state: 'unknown', count: '' })), more = (meta.quiet || []).map((r) => ({ ...r, name: r.name.replace(/ \(.*/, '') }));
  // /resorts/#poiana-brasov: zoomed out of that resort, so it's in the middle, as close as this map goes.
  const home = [...pins, ...more].find((r) => r.slug === decodeURIComponent(location.hash.slice(1))) || null, open = (p) => leave(`/resorts/${p.slug}/`);
  const map = pinMap(mapBox, meta.ground, '/resorts/ground.jpg', pins, (p) => (p?.slug ? open(p) : other(p)), { home, onIn: open });
  map.others(more);
  if (wasFull()) map.full(true); else if (home && (mapBox.getBoundingClientRect().bottom > innerHeight)) mapBox.scrollIntoView({ block: 'end' });
  let loading = null, others = new Map();
  /** Every other ski area there is: after the page itself is there. */
  const load = () => (loading ||= json('/resorts/search.json').then((x) => {
    const own = new Set(pins.map((p) => p.id)), [x0, y0, w] = meta.ground.at, k = meta.ground.px[0] / w;
    others = new Map(x.areas.filter((a) => !own.has(a[0])).map(([id, name, country, lat, lon]) => { const s = Math.sin((lat * Math.PI) / 180); return [id, { id, name, country, at: [((lon + 180) / 360 - x0) * k, (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI) - y0) * k] }]; }));
    for (const r of more) others.set(r.id, { ...others.get(r.id), ...r, country: others.get(r.id)?.country });
    map.others([...others.values()]);
    return x;
  }).catch(() => { loading = null; return null; }));
  const quiet = new Map((meta.quiet || []).map((r) => [r.id, r]));
  function other(p, move) { map.pick(p, move); const own = quiet.get(p?.id); fill('card', p ? otherHtml(own?.name || p.name, land(p.country), own?.slug) : ''); if (p && move) mapBox.scrollIntoView({ block: 'nearest', behavior: 'smooth' }); }
  mapBox.addEventListener('click', (e) => { if (e.target.closest('[data-close]')) other(null); });
  if (document.readyState === 'complete') load(); else addEventListener('load', load);
  function render() {
    const now = nowS();
    for (const p of pins) { const r = all?.resorts?.[p.id], line = resortLine(r, now, all?.now ?? 0); p.state = line.state; p.count = line.state === 'open' && r.lifts ? `${r.lifts.open}/${r.lifts.total} lifts` : ''; }
    if (!part('resorts').contains(document.activeElement)) fill('resorts', resortsHtml(meta, all, now));
    map.draw();
  }
  searchBox(root.querySelector('.rz-search'), meta, (id) => resortLine(all?.resorts?.[id], nowS(), all?.now ?? 0), load, (id) => { const p = others.get(id); if (p) other(p, true); });
  const ask = keepAsking('/resorts/live.json', (a) => { if (a) all = a; render(); });
  render(); if (!all) ask();
}
(here ? resortPage() : allPage());
