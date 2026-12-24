// /admin/found/: places skiers added and ways skied where the map has nothing. Data and rules: server/foundplaces.js, server/foundslopes.js.
'use strict';
(() => {
  const { el, ask, day } = window.Staff, { button, link, text, section, card, open } = window.Desk;
  const COLOURS = [['', 'I don’t know'], ['novice', 'Green'], ['easy', 'Blue'], ['intermediate', 'Red'], ['advanced', 'Black'], ['expert', 'Double black']];
  const km = (m) => (m >= 1000 ? `${(m / 1000).toFixed(1)} km` : `${m} m`);
  const title = (r) => r.name || 'A slope with no name';

  /** The way itself (thick) over how each of the others skied it (thin), north up. */
  function drawing(r) {
    const all = [r.line, ...(r.others || [])], lats = all.flat().map((p) => p[0]), lons = all.flat().map((p) => p[1]);
    const k = Math.cos((lats[0] * Math.PI) / 180), [top, left] = [Math.max(...lats), Math.min(...lons)];
    const size = Math.max(top - Math.min(...lats), (Math.max(...lons) - left) * k) || 1, W = 240, at = (p) => [12 + ((p[1] - left) * k * W) / size, 12 + ((top - p[0]) * W) / size].map((x) => x.toFixed(1)).join();
    const make = (tag, attrs) => { const x = document.createElementNS('http://www.w3.org/2000/svg', tag); for (const [a, v] of Object.entries(attrs)) x.setAttribute(a, v); return x; };
    const svg = make('svg', { viewBox: `0 0 ${W + 24} ${W + 24}`, role: 'img', 'aria-label': 'The way they skied, north up. The dot is where it starts.', style: 'width:100%;max-width:264px;color:inherit' });
    for (const l of all.slice(1)) svg.append(make('polyline', { points: l.map(at).join(' '), fill: 'none', stroke: 'currentColor', 'stroke-opacity': '.35', 'stroke-width': '1.5' }));
    svg.append(make('polyline', { points: r.line.map(at).join(' '), fill: 'none', stroke: 'currentColor', 'stroke-width': '4', 'stroke-linejoin': 'round', 'stroke-linecap': 'round' }));
    const [cx, cy] = at(r.line[0]).split(','); svg.append(make('circle', { cx, cy, r: '7', fill: 'currentColor' }));
    return svg;
  }
  const maps = (r) => { const [lat, lon] = r.line[Math.floor(r.line.length / 2)]; return el('div', { className: 'links' },
    link('Satellite picture', `https://www.google.com/maps/@${lat},${lon},15z/data=!3m1!1e3`), link('OpenStreetMap', `https://www.openstreetmap.org/#map=16/${lat}/${lon}`)); };

  function found(r) {
    const name = el('input', { maxLength: 60, placeholder: '77 Fortini' });
    const colour = el('select', {}, ...COLOURS.map(([value, textContent]) => el('option', { value, textContent })));
    const at = card(text('h3', r.resort), text('p', `${km(r.metres)}${r.drop ? `, ${r.drop} m down` : ''}`, 'meta'),
      el('div', { className: 'tags' }, text('span', `${r.people} people`, 'tag good'), text('span', `${r.days} days`, 'tag')), drawing(r), maps(r),
      el('label', { className: 'field' }, text('span', 'Number and name, if you know', 'name'), name), el('label', { className: 'field' }, text('span', 'Color', 'name'), colour),
      el('div', { className: 'bar' },
        button('Put it on the map', () => decide(at, { area: r.area, id: r.id, add: true, name: name.value.trim(), colour: colour.value }, ({ published }) => (published ? 'It’s on everyone’s map.' : 'Saved. It goes on when the resort’s map is next refreshed.')), 'go'),
        button('Not a slope', async () => { if (await ask('Leave it off the map? We won’t be asked about this way again.', 'Not a slope')) decide(at, { area: r.area, id: r.id, add: false }, 'It stays off the map.'); })));
    return at;
  }
  function decided(r) {
    const at = card(text('h3', r.added ? title(r) : 'Not a slope'), text('p', `${r.resort} · ${km(r.metres)} · ${day(r.at)}`, 'meta'), drawing(r), maps(r),
      el('div', { className: 'bar' }, button(r.added ? 'Take it off the map' : 'Ask again', async () => {
        if (await ask(r.added ? `Take ${title(r)} off everyone’s map?` : 'Ask about it again once enough people ski it?', r.added ? 'Take it off' : 'Ask again')) decide(at, { remove: r.id }, r.added ? 'It’s off the map.' : 'Done.');
      })));
    return at;
  }

  const KINDS = [['RESTAURANT', 'Restaurant'], ['BAR', 'Bar or café'], ['TOILETS', 'Toilets']];
  const TOILETS = [['', 'Not said'], ['SLOPE_LEVEL', 'No stairs'], ['STAIRS', 'Up or down stairs'], ['NO_TOILETS', 'No toilets']];
  const word = (list, v) => list.find(([k]) => k === v)?.[1];
  const placeTitle = (p) => p.name || word(KINDS, p.kind);
  const placeMaps = (p) => el('div', { className: 'links' }, link('Satellite picture', `https://www.google.com/maps/place/${p.lat},${p.lon}/@${p.lat},${p.lon},250m/data=!3m1!1e3`),
    link('OpenStreetMap', `https://www.openstreetmap.org/?mlat=${p.lat}&mlon=${p.lon}#map=18/${p.lat}/${p.lon}`));
  const choice = (list, v) => { const s = el('select', {}, ...list.map(([value, textContent]) => el('option', { value, textContent }))); s.value = v || ''; return s; };
  const field = (label, control) => el('label', { className: 'field' }, text('span', label, 'name'), control);

  function place(p) {
    const name = el('input', { maxLength: 60, value: p.name || '' }), kind = choice(KINDS, p.kind), toilets = choice(TOILETS, p.toilets);
    const at = card(text('h3', placeTitle(p)), text('p', `${p.resort} · ${day(p.at)}`, 'meta'), placeMaps(p),
      field('Name on the sign', name), field('What it is', kind), field(p.kind === 'TOILETS' ? 'Stairs' : 'Its toilets', toilets),
      el('div', { className: 'bar' },
        button('Put it on the map', () => decide(at, { place: p.id, add: true, kind: kind.value, name: name.value.trim(), toilets: toilets.value }, ({ published }) => (published ? 'It’s on everyone’s map.' : 'Saved. It goes on when the resort’s map is next refreshed.')), 'go'),
        button('Leave it out', async () => { if (await ask(`Leave ${p.name || 'this place'} off everyone’s map? It stays on the map of whoever added it.`, 'Leave it out')) decide(at, { place: p.id, add: false }, 'It stays off the map.'); })));
    return at;
  }
  function placeOn(p) {
    const at = card(text('h3', placeTitle(p)), text('p', [p.resort, word(KINDS, p.kind), p.toilets && word(TOILETS, p.toilets), day(p.at)].filter(Boolean).join(' · '), 'meta'), placeMaps(p),
      el('div', { className: 'bar' }, button('Take it off the map', async () => { if (await ask(`Take ${p.name || 'this place'} off everyone’s map?`, 'Take it off')) decide(at, { place: p.id, add: false }, 'It’s off the map.'); })));
    return at;
  }

  const decide = open('found', (l) => [section('Places waiting for you', l.places.map(place), 'Nothing to decide.'), section('Slopes waiting for you', l.found.map(found), 'Nothing to decide.'),
    section('Places on the map', l.placesOn.map(placeOn), 'None yet.'), section('Slopes on the map', l.decided.filter((r) => r.added).map(decided), 'None yet.'),
    ...(l.decided.some((r) => !r.added) ? [section('Not slopes', l.decided.filter((r) => !r.added).map(decided), '')] : [])]);
})();
