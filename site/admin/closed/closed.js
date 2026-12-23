// /admin/closed/: slopes and lifts reported as closed for good. Data and rules: server/closedways.js.
'use strict';
(() => {
  const { el, ask, day } = window.Staff, { button, link, text, section, card, open } = window.Desk;
  const people = (n) => `${n} ${n === 1 ? 'person' : 'people'}`;
  const title = (r) => r.name || (r.lift ? 'A lift with no name' : r.lift === false ? 'A slope with no name' : 'No name on the map');
  const osm = (r) => el('div', { className: 'links' }, ...r.ids.map((id, i) => link(r.ids.length > 1 ? `On the map, part ${i + 1}` : 'See it on the map', `https://www.openstreetmap.org/way/${id.slice(8)}`)));

  function reported(r) {
    const note = el('input', { maxLength: 500, placeholder: 'Website, or who told you' });
    const wrong = el('span', { className: 'err', hidden: true, textContent: 'Say how you know, so we can check it later.' });
    note.oninput = () => { wrong.hidden = true; note.removeAttribute('aria-invalid'); };
    const at = card(text('h3', title(r)), text('p', `${r.resort} · ${day(r.at)}`, 'meta'),
      el('div', { className: 'tags' }, text('span', `${people(r.closed)} say${r.closed === 1 ? 's' : ''} it’s gone`, 'tag alert'), ...(r.runs ? [text('span', `${people(r.runs)} say${r.runs === 1 ? 's' : ''} it runs`, 'tag good')] : []), ...(r.trusted ? [text('span', 'Reported by you', 'tag')] : [])),
      osm(r), el('label', { className: 'field' }, text('span', 'How do you know?', 'name'), note, wrong),
      el('div', { className: 'bar' },
        button('Take it off the map', () => {
          if (!note.value.trim()) { wrong.hidden = false; note.setAttribute('aria-invalid', 'true'); note.focus(); return; }
          decide(at, { ids: r.ids, area: r.area, closed: true, note: note.value.trim() }, ({ published }) => (published ? `${title(r)} is off the map.` : `Saved. ${title(r)} wasn’t on the published map.`));
        }, 'go'),
        button('It still runs', async () => { if (await ask(`Keep ${title(r)} on the map and delete the reports about it?`, 'It still runs')) decide(at, { ids: r.ids, area: r.area, closed: false }, `${title(r)} stays on the map.`); })));
    return at;
  }
  function decided(r) {
    const at = card(text('h3', title(r)), text('p', `${r.resort} · ${day(r.at)}`, 'meta'), text('p', r.note), osm(r),
      el('div', { className: 'bar' }, button('Put it back', async () => {
        if (await ask(`Put ${title(r)} back on everyone’s map?`, 'Put it back')) decide(at, { ids: r.ids, area: r.area, closed: false }, ({ published }) => (published ? `${title(r)} is back on the map.` : `Saved. ${title(r)} comes back when the resort’s map is next refreshed.`));
      })));
    return at;
  }
  const decide = open('closed', (l) => [section('Waiting for you', l.reported.map(reported), 'Nothing to decide.'), section('Off the map', l.decided.map(decided), 'Nothing was taken off yet.')]);
})();
