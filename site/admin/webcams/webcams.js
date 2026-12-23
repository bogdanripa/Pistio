// /admin/webcams/: suggested and reported webcams, and all the others. Data and rules: server/conditions.js.
'use strict';
(() => {
  const { el, ask, day } = window.Staff, { button, link, text, section, card, open } = window.Desk;
  const REASONS = { broken: 'broken', wrong_place: 'in the wrong place', private: 'private', other: 'something else' };
  const STATUS = { pending: 'Not shown yet', live: 'Shown', hidden: 'Hidden' };
  const links = (w) => [w.pageUrl && link('Open its page', w.pageUrl), w.imageUrl && link('Open the picture', w.imageUrl)].filter(Boolean);
  const show = (at, w) => decide(at, { id: w.id, status: 'live' }, `${w.name} shows in the app.`);
  const hide = async (at, w, yes, question) => { if (await ask(question, yes)) decide(at, { id: w.id, status: 'hidden' }, `${w.name} doesn’t show in the app.`); };

  function toCheck(w) {
    const picture = w.imageUrl && el('img', { alt: `What ${w.name} shows`, loading: 'lazy', referrerPolicy: 'no-referrer' });
    if (picture) { picture.onerror = () => picture.replaceWith(text('p', 'The picture didn’t load.', 'meta')); picture.src = w.imageUrl; }
    const waiting = w.status === 'pending';
    const at = card(picture, text('h3', w.name), text('p', [w.resort, day(w.at)].filter(Boolean).join(' · '), 'meta'),
      el('div', { className: 'tags' }, text('span', waiting ? 'Suggested' : STATUS[w.status], 'tag'), ...Object.entries(w.reports).map(([k, n]) => text('span', `${n} × ${REASONS[k] || k}`, 'tag alert'))),
      el('div', { className: 'links' }, ...links(w)),
      el('div', { className: 'bar' }, button(waiting ? 'Approve' : w.status === 'live' ? 'Keep it' : 'Show it again', () => show(at, w), 'go'),
        button(waiting ? 'Turn down' : w.status === 'live' ? 'Hide it' : 'Keep it hidden', () => hide(at, w, waiting ? 'Turn it down' : 'Hide it', waiting ? `Turn down ${w.name}? You can still show it later.` : `Hide ${w.name} in the app?`), 'bad')));
    return at;
  }
  function row(w) {
    const at = el('li', {}, el('span', { className: 'who' }, text('b', w.name), text('small', [w.resort, STATUS[w.status]].filter(Boolean).join(' · '))), ...links(w).slice(0, 1),
      w.status === 'live' ? button('Hide', () => hide(at, w, 'Hide it', `Hide ${w.name} in the app?`)) : button('Show', () => show(at, w)));
    return at;
  }
  const plain = (s) => (s || '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
  let typed = ''; // kept when the list is drawn again
  function everyOther(list) {
    const rows = list.map((w) => [plain(`${w.name} ${w.resort || ''} ${STATUS[w.status]}`), row(w)]);
    const none = text('p', 'No webcam with that name or resort.', 'empty'), find = el('input', { type: 'search', placeholder: 'Name or resort', value: typed });
    const filter = () => { typed = find.value; let n = 0; for (const [words, li] of rows) { li.hidden = !words.includes(plain(typed.trim())); if (!li.hidden) n++; } none.hidden = n > 0; };
    find.oninput = filter; filter();
    return el('section', {}, text('h2', `All the others (${list.length})`), el('label', { className: 'field find' }, text('span', 'Find a webcam', 'name'), find), el('div', { className: 'panel' }, el('ul', { className: 'cams' }, ...rows.map((r) => r[1])), none));
  }
  const decide = open('webcams', ({ webcams }) => {
    const check = (w) => w.status === 'pending' || Object.keys(w.reports).length > 0;
    const others = webcams.filter((w) => !check(w)).sort((a, b) => (a.resort || '~').localeCompare(b.resort || '~') || a.name.localeCompare(b.name));
    return [section('Waiting for you', webcams.filter(check).map(toCheck), 'Nothing to check.'), ...(others.length ? [everyOther(others)] : [])];
  });
})();
