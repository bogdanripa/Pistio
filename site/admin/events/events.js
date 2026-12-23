// /admin/events/: what partners sent in, the listings, and the form for one event. Data and rules: server/eventadmin.js.
'use strict';
(() => {
  const { $, el, start, ask, day } = window.Staff, F = window.PistioForms, f = $('f');
  const call = (path, body) => window.Staff.call('events/' + path, body);
  let change = null, state = { events: [], submissions: [], choices: { categories: [], availability: [], countries: [] } }, current = null, reviewing = null, filter = null, audience = null, timer, photo = null;
  const WORDS = { incomplete: 'Something is missing: see the fields in red.', already_started: 'It has already started. Change the dates first.', cancel_first: 'People can still see it: cancel it first.', changed_meanwhile: 'Someone else changed it. Reload the page to see their version.',
    no_reason: 'Tell them why first.', bad_owner: 'Managed by: that isn’t an email address.', bad_image: 'The photo must be a JPEG, PNG or WebP.', no_rights: 'Confirm that we have the right to use the photo.' };
  const STATUS = { draft: 'Draft', published: 'Published', postponed: 'Postponed', cancelled: 'Cancelled', archived: 'Archived' };
  const PLACES = { unknown: 'Not known', available: 'Available', soldOut: 'Sold out' };
  const KIND = { festival: 'Festival', trip: 'Trip', concert: 'Concert', party: 'Party', race: 'Race', workshop: 'Course or camp', other: 'Something else' };
  const FIELD = { description: 'What happens', venue: 'Venue', organizer: 'Organizer', price: 'Price', url: 'Website', title: 'Title', category: 'Kind', locality: 'Resort or town', country: 'Country', startDate: 'First day', startTime: 'Starts at', endDate: 'Last day', endTime: 'Ends at', free: 'Free', audience: 'Who sees it' };
  const nation = (code) => state.choices.countries.find((c) => c[0] === code)?.[1] || code || '';
  /** 2027-03-13 as 13 Mar 2027, wherever it is in a text. */
  const dates = (s) => String(s ?? '').replace(/(\d{4})-(\d\d)-(\d\d)/g, (d) => new Date(`${d}T12:00Z`).toLocaleDateString('en-GB', { dateStyle: 'medium', timeZone: 'UTC' }));
  const option = ([value, textContent]) => el('option', { value, textContent });
  const say = (t, where = 'message') => { $(where).textContent = t; $(where).hidden = !t; };
  /** Says what went wrong with something pressed; signing in again says enough by itself. */
  const tell = (where) => (e) => { if (e.message !== 'sign_in') say(WORDS[e.message] || `It didn’t work (${e.message}). Nothing was changed.`, where); };
  const button = (textContent, onclick, className = '') => el('button', { type: 'button', textContent, onclick, className });

  // One list, filtered: what waits for us, what skiers see, what isn't finished, and what's over.
  const FILTERS = [['approve', 'To approve'], ['listed', 'Listed'], ['drafts', 'Drafts'], ['past', 'Past']];
  const EMPTY = { approve: 'Nothing to approve.', listed: 'Skiers don’t see any event right now.', drafts: 'No drafts.', past: 'Nothing here yet.' };
  const place = (e) => (e.status === 'draft' ? 'drafts' : ['cancelled', 'archived'].includes(e.status) || (e.status === 'published' && e.endsAt * 1000 < Date.now()) ? 'past' : 'listed');
  const shows = (e) => place(e) === filter;
  const inFilter = (k) => (k === 'approve' ? state.submissions : state.events.filter((e) => place(e) === k).sort((a, b) => ((a.startsAt ?? 0) - (b.startsAt ?? 0)) * (k === 'past' ? -1 : 1)));

  async function load() {
    state = await call('list'); filter ??= state.submissions.length ? 'approve' : 'listed'; list();
  }
  function list() {
    $('filter').replaceChildren(...FILTERS.map(([k, t]) => {
      const n = inFilter(k).length, b = button(t, () => { filter = k; list(); say('', 'said'); if (k === 'approve' && state.submissions.length && !reviewing && innerWidth > 900) review(state.submissions[0], false); });
      if (n) b.append(el('span', { className: k === 'approve' ? 'count' : 'n', textContent: n })); b.setAttribute('aria-pressed', String(k === filter)); return b;
    }));
    $('list').replaceChildren(...inFilter(filter).map((x) => {
      const sent = filter === 'approve', b = button('', () => (sent ? review(x) : edit(x)), 'item'); b.dataset.id = x.id;
      const kind = !sent ? STATUS[x.status] : x.change ? 'Change' : 'New';
      b.append(el('b', { textContent: x.data.title?.en || 'No title yet' }), el('span', {}, el('span', { className: `tag ${sent ? 'wait' : x.status}`, textContent: kind }), el('small', { textContent: [dates(x.data.startDate), x.data.locality || x.data.venue, x.going ? `${x.going} get updates` : ''].filter(Boolean).join(' · ') })));
      return b;
    }));
    if (!$('list').childElementCount) $('list').append(el('p', { className: 'empty', textContent: EMPTY[filter] })); mark();
  }
  const mark = () => $('list').querySelectorAll('.item').forEach((b) => (b.dataset.id === (reviewing ?? current)?.id ? b.setAttribute('aria-current', 'true') : b.removeAttribute('aria-current')));

  const shown = (k, v) => (!v ? 'nothing' : k === 'country' ? nation(v) : k === 'category' ? KIND[v] : dates(v));
  const REASONS = ['The date or the place isn’t clear.', 'Tell skiers more about what happens.', 'Please use a photo of the event itself.', 'It isn’t an event for skiers.'];

  /** What a partner sent in, as skiers would see it: approve it, or say why not. */
  function review(s, go = innerWidth <= 900 || $('review').getBoundingClientRect().top < 0) {
    const box = $('review'); reviewing = s ?? null; current = null; box.hidden = !s; $('editor').hidden = !!s; f.hidden = true; $('none').hidden = false; mark(); say('', 'said'); if (!s) return;
    const d = s.data, wrong = el('p', { className: 'err' }), why = el('textarea', { maxLength: 500, placeholder: 'What should they change?' }), missing = Object.values(s.problems);
    wrong.setAttribute('role', 'alert'); why.addEventListener('input', () => { wrong.textContent = ''; });
    /** Decides, then shows the next one. */
    const decide = async (path, body, done) => {
      const all = [...box.querySelectorAll('button')]; all.forEach((b) => { b.disabled = true; }); wrong.textContent = '';
      try { await call(path, { id: s.id, at: s.at, ...body }); await load(); window.Staff.counts(); review(state.submissions[0], false); say(done, 'said'); $('said').scrollIntoView({ behavior: 'smooth', block: 'center' }); }
      catch (e) { all.forEach((b) => { b.disabled = false; }); if (e.message !== 'sign_in') wrong.textContent = e.message === 'changed_meanwhile' ? 'It isn’t the same any more: the partner changed it, or someone else answered. Reload the page.' : WORDS[e.message] || `It didn’t work (${e.message}). Nothing was changed.`; }
    };
    const finish = async () => {
      const e = s.change && state.events.find((x) => x.id === s.change.event);
      if (e) { edit({ ...e, data: d }, true); change = s.id; return say(`The partner’s changes are filled in below. Nothing is saved yet.${s.change.photo ? ' Their new photo goes along when you save.' : ''}`); }
      try { const { event } = await call('submission', { id: s.id }); filter = 'drafts'; await load(); window.Staff.counts(); edit(state.events.find((x) => x.id === event.id) || event, true); } catch (x) { tell('said')(x); }
    };
    const same = d.title?.en === d.title?.ro && d.description?.en === d.description?.ro, when = dates([d.startDate, d.endDate].filter(Boolean).join(' to '));
    const facts = [['Organizer', d.organizer], ['Kind', KIND[d.category]], ['Ends at', d.endTime], ['Price', d.free ? 'Free' : d.price], ['Who sees it', s.who], ['They wrote to us', s.notes]].filter(([, v]) => v);
    box.replaceChildren(el('div', { className: 'head' }, el('h2', { textContent: s.change ? `A change to ${s.change.title}` : 'A new event' })), el('p', { className: 'from', textContent: `From ${s.owner}, ${day(s.at)}` }),
      ...(s.change ? [el('h3', { textContent: 'What changes' }), el('dl', { className: 'facts' }, ...[...s.change.fields.map(([k, was, is]) => [FIELD[k] || k, shown(k, was), shown(k, is)]), ...(s.change.photo ? [['Photo', '', 'A new one, below']] : [])].map(([t, was, is]) => el('div', {}, el('dt', { textContent: t }), el('dd', {}, ...(was ? [el('del', { textContent: was }), ' '] : []), el('ins', { textContent: is })))))] : []),
      el('h3', { textContent: 'As skiers will see it' }), el('div', { className: 'looks' }, ...(same ? ['en'] : ['en', 'ro']).map((l) => look(d, l, when, s.photo))), ...(same ? [el('p', { className: 'hint', textContent: 'It’s in one language, so everyone sees the same text. To translate it, edit it first.' })] : []),
      el('dl', { className: 'facts' }, ...facts.map(([t, v]) => el('div', {}, el('dt', { textContent: t }), el('dd', { textContent: v }))), ...(d.url ? [el('div', {}, el('dt', { textContent: 'Website' }), el('dd', {}, el('a', { href: d.url, target: '_blank', rel: 'noopener noreferrer', textContent: d.url })))] : [])),
      ...(missing.length ? [el('p', { className: 'stop', textContent: `It can’t go out yet: ${missing.join('. ')}. Edit it first.` })] : []),
      el('div', { className: 'bar decide' }, ...(missing.length ? [] : [button('Approve', () => decide('approve', {}, s.change ? 'Approved. Skiers see the change now.' : 'Approved. Skiers see it now.'), 'go')]), button('Edit it first', finish, missing.length ? 'go' : '')),
      el('h3', { textContent: 'Or send it back' }), el('div', { className: 'bar why' }, ...REASONS.map((r) => button(r, () => { why.value = [why.value.trim(), r].filter(Boolean).join(' '); wrong.textContent = ''; why.focus(); }))),
      el('label', { className: 'field' }, el('span', { className: 'name' }, 'Why ', el('small', { textContent: 'the partner reads this' })), why), wrong,
      el('div', { className: 'bar' }, button('Send it back', () => (why.value.trim() ? decide('sendback', { reason: why.value }, 'Sent back. The partner sees why at /partners.') : (wrong.textContent = WORDS.no_reason, why.focus())), 'bad')));
    if (go) box.scrollIntoView({ behavior: 'smooth' });
  }

  function edit(e, go = innerWidth <= 900 || $('editor').getBoundingClientRect().top < 0) {
    current = e; change = null; reviewing = null; $('review').hidden = true; $('editor').hidden = false; audience = e.data.audience ? structuredClone(e.data.audience) : null; f.hidden = false; $('none').hidden = true; f.reset(); problems({}); say(''); say('', 'said');
    const d = e.data, set = (n, v) => { const i = f.elements[n]; if (i.type === 'checkbox') i.checked = !!v; else i.value = v ?? ''; };
    for (const k of ['title', 'description', 'coverAlt']) for (const l of ['en', 'ro']) set(`${k}.${l}`, d[k]?.[l]);
    for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'tz', 'venue', 'locality', 'country', 'url', 'price', 'free']) set(k, d[k]);
    set('category', d.category || 'other'); set('availability', d.availability || 'unknown'); set('lat', d.pin?.lat); set('lon', d.pin?.lon); set('owner', e.owner); free();
    photo = null; pic.show(e.cover || null); $('rightsLine').hidden = true;
    $('heading').textContent = e.id ? d.title?.en || 'No title yet' : 'New event'; $('status').hidden = !e.id; $('status').textContent = STATUS[e.status] || ''; $('status').className = 'tag ' + (e.status || '');
    drawAudience(); actions(); check(); past(); mark(); if (go) $('editor').scrollIntoView({ behavior: 'smooth' });
  }
  function read() {
    const v = (n) => f.elements[n].value.trim(), d = {};
    for (const k of ['title', 'description', 'coverAlt']) d[k] = { en: v(`${k}.en`), ro: v(`${k}.ro`) };
    for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'tz', 'venue', 'locality', 'country', 'price', 'category', 'availability']) d[k] = v(k);
    d.url = F.webAddress(v('url')); d.free = f.elements.free.checked; d.audience = audience;
    const number = (n) => (v(n) ? Number(v(n).replace(',', '.')) : null); if (v('lat') || v('lon')) d.pin = { lat: number('lat'), lon: number('lon') };
    return d;
  }
  const free = () => { f.elements.price.disabled = f.elements.free.checked; f.elements.price.placeholder = f.elements.free.checked ? '' : '50 lei'; };

  // Everyone, or a list of conditions: any of them, or all.
  const select = (label, options, value, onchange) => { const s = el('select', { onchange: () => onchange(s.value) }, ...options.map(option)); s.value = value; s.setAttribute('aria-label', label); return el('span', { className: 'field' }, s); };
  function drawAudience() {
    const kind = !audience ? '' : audience.everyone ? 'everyone' : audience.any ? 'any' : 'all';
    $('audience').replaceChildren(select('Who sees it', [['', 'Choose…'], ['everyone', 'Everyone'], ['any', 'Skiers who fit any of these (OR)'], ['all', 'Skiers who fit all of these (AND)']], kind, (v) => {
      const list = audience?.any || audience?.all || [{ home: ['RO'] }]; audience = v === 'everyone' ? { everyone: true } : v ? { [v]: list } : null; drawAudience(); later();
    }), ...(kind === 'any' || kind === 'all' ? [group(audience[kind])] : []));
  }
  function group(list) {
    const again = () => { drawAudience(); later(); }, box = el('div', { className: 'group' });
    list.forEach((c, i) => {
      const k = Object.keys(c)[0], line = el('div', { className: 'cond' }, select('Condition', [['home', 'Lives in'], ['current', 'Is now in'], ['within', 'Is near the pin, in km']], k, (v) => { list[i] = { home: { home: ['RO'] }, current: { current: ['RO'] }, within: { within: 100 } }[v]; again(); }));
      if (k === 'within') { const km = el('input', { type: 'number', min: 1, value: c.within, oninput: () => { c.within = Number(km.value); later(); } }); km.setAttribute('aria-label', 'Kilometers'); line.append(el('span', { className: 'field km' }, km)); }
      else {
        c[k].forEach((code, n) => line.append(select('Country', [...(c[k].length > 1 ? [['', 'Remove']] : []), ...state.choices.countries], code, (v) => { if (v) c[k][n] = v; else c[k].splice(n, 1); again(); })));
        line.append(button('Or another country', () => { c[k].push(['RO', 'MD', 'AT', 'IT'].find((x) => !c[k].includes(x)) || 'FR'); again(); }));
      }
      line.append(button('Remove', () => { list.splice(i, 1); again(); }, 'bad')); box.append(line);
    });
    box.append(button('Add a condition', () => { list.push({ current: ['RO'] }); again(); })); return box;
  }

  const rows = (t, list) => t.replaceChildren(...list.map((r) => el('tr', {}, ...r.map((c) => el('td', { textContent: c })))));
  function problems(p) {
    f.querySelectorAll('.err').forEach((x) => x.remove()); f.querySelectorAll('[aria-invalid]').forEach((x) => { x.removeAttribute('aria-invalid'); x.removeAttribute('aria-describedby'); });
    for (const [k, textContent] of Object.entries(p)) {
      const both = [`${k}.en`, `${k}.ro`].map((n) => f.elements[n]).filter(Boolean), empty = both.filter((i) => !i.value.trim());
      const wrong = k === 'audience' ? [$('audience').querySelector('select')] : both.length ? (empty.length ? empty : both) : [f.elements[k === 'pin' ? 'lat' : k]].filter(Boolean);
      wrong.forEach((i, n) => {
        const line = el('span', { className: 'err', id: `err-${k}-${n}`, textContent });
        i.setAttribute('aria-invalid', 'true'); i.setAttribute('aria-describedby', line.id); i.closest('.field')?.append(line);
      });
    }
  }
  /** The event as its card in the app, in [l]. */
  const look = (d, l, when, cover) => el('div', { className: 'look' }, ...(cover ? [el('img', { src: cover, alt: d.coverAlt?.[l] || '' })] : []), el('div', {}, el('small', { textContent: [when, d.startTime].filter(Boolean).join(', ') || 'No date yet' }), el('b', { textContent: d.title?.[l] || 'No title yet' }),
    el('span', { textContent: [d.venue, d.locality, nation(d.country)].filter(Boolean).join(', ') }), ...(d.availability === 'soldOut' ? [el('p', { textContent: 'Sold out' })] : []), el('p', { textContent: d.description?.[l] || '' })));
  const later = () => { clearTimeout(timer); timer = setTimeout(check, 400); };
  async function check() {
    const of = current, d = read(), p = await call('preview', { data: d }).catch(() => null); if (!p || of !== current) return;
    // A new event isn't red all over before anyone typed a thing.
    problems(of.id || of.tried ? p.problems : Object.fromEntries(Object.entries(p.problems).filter(([k]) => f.elements[k]?.value))); $('summary').textContent = p.audience;
    rows($('times'), (p.times || []).map(([w, v]) => [w, dates(v)])); $('timesPart').hidden = !p.times; rows($('examples'), (p.examples || []).map(([w, y]) => [w, y ? 'Sees it' : 'Doesn’t see it']));
    $('noticesPart').hidden = !p.notices; $('notices').replaceChildren(...(p.notices || []).map((n) => el('div', { className: 'push' }, el('b', { textContent: n.title }), n.body)));
    const when = (p.times?.[0]?.[1] || ' / ').split(' / '), cover = photo ? photo.url : photo === false ? null : current.cover;
    $('cards').replaceChildren(...['en', 'ro'].map((l, i) => look(d, l, when[i], cover)));
    const pin = d.pin?.lat && d.pin?.lon; if (pin) $('map').href = `https://www.openstreetmap.org/?mlat=${d.pin.lat}&mlon=${d.pin.lon}#map=16/${d.pin.lat}/${d.pin.lon}`; $('map').hidden = !pin;
  }
  async function past() {
    const of = current; $('historyPart').hidden = !of.id; $('messagesPart').hidden = true; rows($('history'), []); if (!of.id) return;
    const { history, messages } = await call('history/' + of.id).catch(() => ({ history: [], messages: [] })), short = (v) => (v === null ? 'nothing' : typeof v === 'string' ? v : JSON.stringify(v)); if (of !== current) return;
    $('messagesPart').hidden = !messages.length; $('messages').replaceChildren(...messages.map((m) => el('div', { className: 'push' }, el('b', { textContent: `${day(m.at)}${m.removed ? ', taken down' : ''}` }), m.text, ...(m.removed ? [] : [el('div', { className: 'bar' }, button('Take it down', async () => {
      if (!await ask('Take it down? It leaves the event’s page. Notifications that went out stay on phones.', 'Take it down', { bad: true })) return;
      try { await call('unmessage', { event: of.id, message: m.id }); await load(); edit(state.events.find((x) => x.id === of.id) || of, false); say('Taken down.'); } catch (e) { tell('message')(e); }
    }, 'bad'))]))));
    rows($('history'), history.map((h) => [`${day(h.at)}\n${h.staff}`, [h.action.replace(/_/g, ' '), ...Object.entries(h.changes).map(([k, [a, b]]) => `${k}: ${short(a)} → ${short(b)}`)].join('\n')]));
  }

  function actions() {
    const s = current.status, b = (t, action, cls = '', question = '', no) => button(t, async () => { if (!question || await ask(question, t, { bad: cls === 'bad', no })) save(action); }, cls);
    const list = [b(s === 'published' ? 'Save the changes' : 'Save', 'save', s === 'published' ? 'go' : '', s === 'published' ? 'Save? New dates or a new place are sent to everyone going.' : '')];
    if (!s || s === 'draft') list.push(b('Publish now', 'publish', 'go', 'Publish it now? The people it matches get one notification about it.'));
    if (s === 'postponed' || s === 'cancelled') list.push(b('Publish again', 'publish', 'go', 'Publish it again? Everyone going is told.'));
    if (s === 'published') list.push(b('Postpone', 'postpone', 'bad', 'Postpone it? Everyone going is told, and it leaves the list in the app.'));
    if (s === 'published' || s === 'postponed') list.push(b('Cancel the event', 'cancel', 'bad', 'Cancel the event? Everyone going is told.', 'Keep the event'));
    if (s && s !== 'archived') list.push(b('Archive', 'archive', 'bad', 'Archive it? Its page disappears.'));
    if (current.id) list.push(button('Copy to a new event', () => { const d = structuredClone(current.data); for (const k of ['startDate', 'startTime', 'endDate', 'endTime']) delete d[k]; edit({ data: d }, true); }));
    $('actions').replaceChildren(...list);
  }
  async function save(action) {
    const all = [...$('actions').children]; all.forEach((b) => { b.disabled = true; });
    try {
      if (photo && !$('rights').checked) throw new Error('no_rights');
      let e = (await call('save', { id: current.id, version: current.version, data: read(), action, owner: f.elements.owner.value, submission: change || undefined })).event, note = { save: 'Saved.', publish: 'Published.', postpone: 'Postponed.', cancel: 'Cancelled.', archive: 'Archived.' }[action];
      try { if (photo || (photo === false && e.cover)) e = (await call('cover', { id: e.id, version: e.version, image: photo ? photo.base64 : null, rights: true })).event; } catch (x) { note = `${note} But the photo didn’t go through. ${WORDS[x.message] || ''}`; }
      await load(); if (!shows(e)) { filter = place(state.events.find((x) => x.id === e.id) || e); list(); } edit(state.events.find((x) => x.id === e.id) || e, false); say(note); window.Staff.counts();
    } catch (e) { current.tried = true; tell('message')(e); check(); }
    all.forEach((b) => { b.disabled = false; }); $('editor').scrollIntoView({ behavior: 'smooth' });
  }

  const pic = F.photoField(f.querySelector('.snap'), (p) => {
    photo = p === undefined ? null : p || false; $('rightsLine').hidden = !p; $('rights').checked = false; say(p === undefined ? 'We can’t read this photo. Try another one.' : ''); if (current) later();
  });
  F.suggestResorts(f.elements.locality, f.elements.country, (r) => { f.elements.lat.value = r.lat; f.elements.lon.value = r.lon; }); F.finishAddress(f.elements.url);
  f.elements.free.addEventListener('change', free); f.addEventListener('input', later); f.addEventListener('submit', (e) => e.preventDefault());
  $('new').onclick = () => edit({ data: { tz: 'Europe/Bucharest' } }, true);
  try { for (const z of Intl.supportedValuesOf('timeZone')) $('zones').append(el('option', { value: z })); } catch { /* typed by hand */ }

  start('events', async () => {
    try {
      await load(); if (filter === 'approve') review(state.submissions[0], false); f.elements.category.replaceChildren(...state.choices.categories.map((c) => option([c, KIND[c] || c]))); f.elements.availability.replaceChildren(...state.choices.availability.map((a) => option([a, PLACES[a] || a])));
      f.elements.country.replaceChildren(option(['', 'Choose…']), ...state.choices.countries.map(option));
    } catch (e) { tell('said')(e); }
  });
})();
