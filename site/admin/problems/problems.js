// /admin/problems/: what people sent with "Report a problem". Data and rules: server/problems.js.
'use strict';
(() => {
  const { el, ask, day } = window.Staff, { button, link, text, section, card, open } = window.Desk;
  const KINDS = { MAP_WRONG: 'The map is wrong', DANGER: 'Danger', HUT_INFO: 'About a hut', BAD_REPORT: 'A wrong live report', OFFENSIVE: 'Offensive', APP_BUG: 'Something in the app', OTHER: 'Something else' };
  /** Slopes, lifts and places carry their OpenStreetMap id: osm-way-1, osm-node-1. */
  const osm = (id, name) => { const m = /^osm-(way|node|relation)-(\d+)/.exec(id || ''); return m && link(name, `https://www.openstreetmap.org/${m[1]}/${m[2]}`); };
  const phone = (c) => c?.replace(/^ios\b/i, 'iPhone, app').replace(/^android\b/i, 'Android, app');
  function problem(p) {
    const links = [osm(p.wayId, 'The slope or lift on the map'), osm(p.poiId, 'The place on the map')].filter(Boolean);
    const at = card(text('h3', KINDS[p.kind] || p.kind), text('p', [p.resort, day(p.at), phone(p.client)].filter(Boolean).join(' · '), 'meta'), text('p', p.text || 'They didn’t write anything.', p.text ? '' : 'empty'),
      ...(links.length ? [el('div', { className: 'links' }, ...links)] : []),
      el('div', { className: 'bar' }, ...(p.line ? [button('Copy the line', async (e) => {
        await navigator.clipboard.writeText(JSON.stringify({ type: 'Feature', properties: { note: p.text }, geometry: { type: 'LineString', coordinates: p.line.map(([lat, lon]) => [lon, lat]) } }));
        e.target.textContent = 'Copied as GeoJSON';
      })] : []), button('Dealt with', async () => { if (await ask('Dealt with? The report is deleted, as our privacy page promises.', 'Delete it')) decide(at, { id: p.id, done: true }, 'The report is deleted.'); }, 'go')));
    return at;
  }
  const decide = open('problems', (l) => [section('Waiting for you', l.problems.map(problem), 'No reports.')]);
})();
