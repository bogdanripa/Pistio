// /admin/map/: how many skiers are live at each ski area, and how many were last seen there. Data and rules: server/usermap.js.
'use strict';
(() => {
  const { $, el, call, start } = window.Staff, L = window.L;
  const EVERY_MS = 30_000, EUROPE = [[36, -8], [60, 28]];
  const n = (x, one, many) => `${x.toLocaleString('en')} ${x === 1 ? one : many}`;
  const day = (d) => new Date(`${d}T12:00:00Z`).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
  const words = (r) => [r.live && `${r.live} live now`, r.seen && `${r.seen} last seen, latest ${day(r.last)}`].filter(Boolean).join(' · ');
  let map, pins, data, markers = new Map(), shown = '';

  function draw() {
    map = L.map('map', { minZoom: 1, maxZoom: 10, zoomSnap: 0.5, worldCopyJump: false, maxBounds: [[-65, -190], [85, 190]], attributionControl: false }).fitBounds(EUROPE);
    map.getContainer().querySelectorAll('.leaflet-control-zoom a').forEach((a) => a.addEventListener('keydown', (e) => { if (e.key === ' ') { e.preventDefault(); a.click(); } }));
    pins = L.layerGroup().addTo(map);
    // Our own outlines (Natural Earth, public domain), so no map service learns where our skiers are.
    fetch('/admin/map/world.json').then((r) => (r.ok ? r.json() : Promise.reject(new Error(r.status)))).then((world) => {
      const names = L.layerGroup();
      L.geoJSON(world, { renderer: L.canvas({ padding: 0.5 }), interactive: false, style: { color: '#a9badb', weight: 1, fillColor: '#fff', fillOpacity: 1 },
        onEachFeature: (f, layer) => {
          const big = f.geometry.coordinates.map((p) => L.latLngBounds(p[0].map(([x, y]) => [y, x]))).reduce((a, b) => (size(b) > size(a) ? b : a));
          if (size(big) > 1.5) names.addLayer(L.tooltip({ permanent: true, direction: 'center', className: 'country', interactive: false, opacity: 1 }).setLatLng(big.getCenter()).setContent(f.properties.name));
        } }).addTo(map);
      const label = () => { if (map.getZoom() >= 5) names.addTo(map); else names.remove(); };
      map.on('zoomend', label); label();
    }).catch(() => { $('notes').textContent += ' The map’s outlines didn’t load. Reload the page to try again.'; });
  }
  const size = (b) => (b.getNorth() - b.getSouth()) * (b.getEast() - b.getWest());

  function everyone() {
    if (data.resorts.length) map.fitBounds(data.resorts.map((r) => [r.lat, r.lon]), { padding: [60, 60], maxZoom: 6 });
    else map.fitBounds(EUROPE);
  }

  function pin(r) {
    const all = r.live + r.seen, px = Math.min(72, 48 + 4 * Math.floor(Math.sqrt(all - 1)));
    const icon = L.divIcon({ className: `spot${r.live ? ' live' : ''}`, html: r.live && r.seen ? `${r.live}<small>+${r.seen}</small>` : String(r.live || r.seen), iconSize: [px, px] });
    const m = L.marker([r.lat, r.lon], { icon, zIndexOffset: r.live ? 1000 : 0, alt: `${r.name}: ${words(r)}` });
    m.bindPopup(el('div', {}, el('b', { textContent: r.name }), words(r)));
    // Ski areas next to each other overlap: the one you picked comes to the front.
    m.on('popupopen', () => m.setZIndexOffset(2000)).on('popupclose', () => m.setZIndexOffset(r.live ? 1000 : 0));
    m.on('add', () => m.getElement()?.setAttribute('aria-label', `${r.name}: ${words(r)}`));
    return m;
  }

  function show(first) {
    const d = data, lead = $('lead'); lead.removeAttribute('aria-busy');
    lead.textContent = d.live ? `${n(d.live, 'skier is', 'skiers are')} live on the slopes right now.` : 'Nobody is live on the slopes right now.';
    $('where').hidden = false; if (first) draw();
    // Only when something changed: a popup or a focused row stays as it is.
    const now = JSON.stringify(d.resorts);
    if (now !== shown) {
      shown = now; pins.clearLayers(); markers = new Map();
      for (const r of d.resorts) { const m = pin(r); markers.set(r.name, m); pins.addLayer(m); }
      $('list').replaceChildren(el('h2', { textContent: 'By ski area' }), d.resorts.length
        ? el('ul', { className: 'rows' }, ...d.resorts.map((r) => {
          const b = el('button', { type: 'button', className: 'row', onclick: () => { const m = markers.get(r.name); map.setView([r.lat, r.lon], Math.max(map.getZoom(), 8)); m.openPopup(); $('map').scrollIntoView({ block: 'nearest' }); } }, el('b', { textContent: r.name }),
            ...(r.live ? [el('span', { className: 'tag on', textContent: `${r.live} live now` })] : []), ...(r.seen ? [el('span', { className: 'tag', textContent: `${r.seen} last seen` }), el('small', { textContent: `latest ${day(r.last)}` })] : []));
          return el('li', {}, b);
        })) : el('p', { className: 'empty', textContent: 'No skier has a known ski area yet.' }));
      $('all').hidden = !d.resorts.length;
      if (first) everyone();
    }
    $('notes').textContent = [`${n(d.live + d.seen, 'skier', 'skiers')} of ${d.skiers.toLocaleString('en')} on the map.`,
      d.unknown && `${n(d.unknown, 'has', 'have')} no known ski area: the apps only say where someone is during a ski day.`,
      d.off && `${n(d.off, 'has', 'have')} location sharing turned off, so they aren’t placed.`,
      'Live means their phone shared its place with friends in the last 30 minutes. Skiers with no friends on Pistio aren’t live: they show as last seen. Store robots and test accounts aren’t counted.'].filter(Boolean).join(' ');
  }

  let asking = false;
  async function load() {
    if (asking) return; asking = true;
    const first = !data;
    try { data = await call('map'); show(first); }
    catch (e) { if (e.message !== 'sign_in') { $('lead').removeAttribute('aria-busy'); $('lead').textContent = first ? 'The map didn’t load. Reload the page to try again.' : 'Couldn’t refresh. These are the last numbers we got.'; } }
    asking = false;
  }

  $('all').onclick = everyone;
  start('analytics', () => {
    load();
    setInterval(() => { if (!document.hidden && $('signin').hidden) load(); }, EVERY_MS);
    document.addEventListener('visibilitychange', () => { if (!document.hidden && $('signin').hidden) load(); });
  });
})();
