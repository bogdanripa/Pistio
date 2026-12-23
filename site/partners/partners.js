// /partners/: an organizer's own events: add one, change it, see how many are going and write to them. Data and rules: server/partners.js.
'use strict';
(() => {
  const { $, el, start, ask, day } = window.Staff, F = window.PistioForms, f = $('f');
  const call = (path, body) => window.Staff.call('events/' + path, body);
  const MAX = 300;
  let state = { events: [], sent: [], choices: { categories: [], countries: [] } }, open = null, editing = null, photo, timer;
  const drafts = new Map(); // a message being written, by event: drawing the page again must not lose it
  const KIND = { festival: 'Festival', trip: 'Trip', concert: 'Concert', party: 'Party', race: 'Race', workshop: 'Course or camp', other: 'Something else' };
  const WORDS = { one_an_hour: 'One message an hour. Try again a little later.', over: 'This event is over.', empty: 'Write something first.', too_long: `At most ${MAX} characters.`, already_taken: 'We’re already working on this one. Reload the page to see how it stands.',
    too_many_requests: 'That’s a lot in one hour. Try again later.', too_many_waiting: 'Ten events are waiting for us already. Give us a moment to look at them.', unknown_event: 'This event isn’t yours any more. Reload the page.', changed_meanwhile: 'It was changed a moment ago. Reload the page and try again.' };
  const button = (textContent, onclick, className = '') => el('button', { type: 'button', textContent, onclick, className });
  const text = (tag, textContent, className = '') => el(tag, { textContent, className });
  let quiet;
  const say = (t, where = 'said') => { $(where).textContent = t; $(where).hidden = !t; if (where === 'said' && t) { clearTimeout(quiet); quiet = setTimeout(() => { $('said').hidden = true; }, 10000); } };
  const tell = (where) => (e) => { if (e.message !== 'sign_in') say(WORDS[e.message] || (e instanceof TypeError ? 'You seem to be offline. What you typed is still here.' : 'It didn’t work. Nothing was changed. Try again.'), where); };
  const name = (d) => d.title?.en || d.title?.ro || 'No name yet';
  const date = (s) => new Date(`${s}T12:00Z`).toLocaleDateString('en-GB', { dateStyle: 'medium', timeZone: 'UTC' });
  const when = (d) => (d.startDate ? date(d.startDate) + (d.endDate ? ` to ${date(d.endDate)}` : '') + (d.startTime ? `, ${d.startTime}` : '') : 'No date yet');
  const nation = (code) => state.choices.countries.find((c) => c[0] === code)?.[1] || '';
  const people = (n) => (n === 1 ? '1 person' : `${n} people`);
  const clock = (t) => new Date(t * 1000).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' });

  /** What an event is right now: [label, class]. */
  const status = (x) => (x.status === 'new' || x.status === 'draft' ? ['Being checked', 'wait'] : x.status === 'dismissed' ? ['Not listed', 'cancelled'] : x.status === 'cancelled' ? ['Cancelled', 'cancelled']
    : x.over && x.status !== 'postponed' ? ['Over', ''] : x.status === 'postponed' ? ['Postponed', 'postponed'] : x.soldOut ? ['Sold out', 'published'] : ['Live', 'published']);
  const tag = (x) => { const [t, c] = status(x); return text('span', t, `tag ${c}`); };
  const all = () => [...state.sent, ...state.events];

  async function load() {
    state = await call('list');
    $('list').replaceChildren(...all().map((x) => {
      const b = button('', () => leave(() => show(x.id, true)), 'item'); b.dataset.id = x.id;
      b.append(text('b', name(x.data)), el('span', {}, tag(x), text('small', [x.data.startDate && date(x.data.startDate), x.data.locality].filter(Boolean).join(' · ')), ...(x.going ? [text('small', `${x.going} going`)] : [])));
      return b;
    }));
    $('side').hidden = !all().length; $('page').classList.toggle('alone', !all().length);
    $('first').textContent = all().length ? 'Add an event' : 'Add your first event';
  }
  const mark = () => $('list').querySelectorAll('.item').forEach((b) => (b.dataset.id === open ? b.setAttribute('aria-current', 'true') : b.removeAttribute('aria-current')));
  const only = (id) => { for (const x of ['none', 'event', 'editor']) $(x).hidden = x !== id; };
  const toTop = () => { if (innerWidth <= 900 || $('main').getBoundingClientRect().top < 0) $('main').scrollIntoView({ behavior: 'smooth' }); };

  /** Draws the event [id], or the empty page. */
  function show(id, go = false) {
    const x = all().find((y) => y.id === id); open = x?.id ?? null; editing = null; clearTimeout(timer); mark(); say('');
    if (!x) return only('none');
    $('event').replaceChildren(...('going' in x ? eventParts(x) : sentParts(x))); only('event'); if (go) toTop();
  }
  /** Asks before throwing away what's typed in the form. */
  async function leave(then) { if (!editing?.dirty || await ask('Leave without sending? What you typed is lost.', 'Leave it', { bad: true, no: 'Keep writing' })) then(); }

  const hero = (x, cover, ...more) => el('section', { className: 'hero-card' }, ...(cover ? [el('img', { src: cover, alt: '' })] : []),
    el('div', {}, tag(x), text('h2', name(x.data)), text('p', [when(x.data), [x.data.venue, x.data.locality, nation(x.data.country)].filter(Boolean).join(', ')].join(' · ')), ...more));

  function sentParts(s) {
    const note = s.status === 'new' ? 'We look at every new event before skiers see it. It turns up here as Live once it’s out. You can still change it.' : 'We didn’t list this one. If you think that’s wrong, write to support@pistioapp.com.';
    return [hero(s, s.photo && `/api/partners/events/photo/${s.id}?${s.at}`, text('p', note)), ...(s.status === 'new' ? [el('section', { className: 'panel', id: 'manage' }, el('div', { className: 'bar' }, button('Change it', () => edit({ id: s.id, data: s.data, notes: s.notes, cover: s.photo && `/api/partners/events/photo/${s.id}?${s.at}`, photoSent: s.photo }), 'go'),
      button('Take it back', () => act('Take it back? We won’t look at it any more.', 'Take it back', 'withdraw', { id: s.id }, 'Taken back.', null), 'bad')))] : [])];
  }

  function eventParts(e) {
    const out = [hero(e, e.cover, ...(e.status === 'draft' ? [text('p', 'We’re getting it ready. Skiers see it as soon as it’s live.')]
      : [el('div', { className: 'going' }, text('b', String(e.going)), text('span', e.over || e.status === 'cancelled' ? (e.going === 1 ? 'person was going' : 'people were going') : e.going === 1 ? 'person is going' : 'people are going')), el('a', { href: `/events/${e.slug}`, target: '_blank', rel: 'noopener', textContent: 'See its page' })]))];
    const cover = e.change?.photo ? `/api/partners/events/photo/${e.change.id}?${e.change.at}` : e.cover;
    const change = () => edit({ event: e.id, data: e.change?.data ?? e.data, notes: e.change?.notes, cover, photoSent: !!e.change?.photo });
    if (e.change) out.push(el('section', { className: 'note' }, text('p', 'We’re checking the change you sent. Until then skiers see the event as it was.'), el('div', { className: 'bar' }, button('Look at it again', change), button('Take the change back', () => act('Take the change back? The event stays as it is.', 'Take it back', 'withdraw', { id: e.change.id }, 'Taken back.'), 'bad'))));
    else if (e.refused) out.push(el('section', { className: 'note' }, text('p', 'We didn’t make your last change. If you think that’s wrong, write to support@pistioapp.com.')));
    if (e.status !== 'draft') out.push(messages(e));
    const live = e.status === 'published' && !e.over;
    if (!e.over && e.status !== 'cancelled') out.push(el('section', { className: 'panel', id: 'manage' }, text('h2', 'Manage it'), el('div', { className: 'bar' }, ...(e.change ? [] : [button('Change the details', change)]),
      ...(live ? [button(e.soldOut ? 'Not sold out' : 'Sold out', () => act(e.soldOut ? 'Show that there are places again?' : 'Show it as sold out? It stays in the app.', e.soldOut ? 'Not sold out' : 'Sold out', 'soldout', { event: e.id, soldOut: !e.soldOut }, 'Done. Skiers see it now.'))] : []),
      ...(e.status !== 'draft' ? [button('Cancel the event', () => act(`Cancel the event? ${e.going ? `${people(e.going)} going will be told. ` : ''}Only we can bring it back.`, 'Cancel the event', 'cancel', { event: e.id }, 'Cancelled.', e.id, 'Keep the event'), 'bad')] : []))));
    return out;
  }

  function messages(e) {
    const box = el('section', { className: 'panel' }, text('h2', 'Write to everyone going'));
    if (e.canMessage) {
      const area = el('textarea', { maxLength: MAX, value: drafts.get(e.id) || '', placeholder: 'Meet at the gondola at 18:30. Bring a headlamp.' }), left = text('small', ''), send = button('Send', go, 'go'), wait = text('p', '', 'hint'), wrong = text('p', '', 'err');
      wrong.setAttribute('role', 'alert');
      const draw = () => {
        left.textContent = `${area.value.length} of ${MAX} characters`; const later = e.nextMessageAt && e.nextMessageAt * 1000 > Date.now();
        send.disabled = !!later || !e.going; send.textContent = e.going ? `Send to ${people(e.going)}` : 'Send';
        wait.textContent = !e.going ? 'Nobody is going yet. You can write as soon as someone is.' : later ? `One message an hour. You can send the next one at ${clock(e.nextMessageAt)}.` : 'They get it as a notification, and find it on the event’s page. One message an hour.';
        if (later) timer = setTimeout(draw, Math.min(e.nextMessageAt * 1000 - Date.now() + 500, 60000));
      };
      async function go() {
        const said = area.value.trim(); wrong.textContent = said ? '' : WORDS.empty; if (!said) return area.focus();
        if (!await ask(`Send this to ${people(e.going)}?\n\n“${said}”`, 'Send it')) return;
        send.disabled = true;
        try { await call('message', { event: e.id, text: said }); drafts.delete(e.id); await load(); show(e.id); say('Sent. It reaches phones within a few minutes.'); }
        catch (x) { if (x.message !== 'sign_in') wrong.textContent = WORDS[x.message] || 'It didn’t go through. What you typed is still here. Try again.'; send.disabled = false; }
      }
      area.addEventListener('input', () => { drafts.set(e.id, area.value); wrong.textContent = ''; clearTimeout(timer); draw(); }); draw();
      box.append(el('div', { className: 'write' }, el('label', { className: 'field' }, el('span', { className: 'name' }, 'Your message ', left), area, wrong), el('div', { className: 'after' }, send, wait)));
    } else box.append(text('p', 'The event is over, so messages are closed.', 'empty'));
    if (e.messages.length) box.append(el('div', { className: 'said-list' }, ...e.messages.map((m) => el('div', { className: 'push' }, text('p', m.text), text('small', `${day(m.at)} · ${m.notified ? `${people(m.notified)} notified` : 'on the event’s page'}`),
      el('div', { className: 'bar' }, button('Take it down', () => act('Take it down? It leaves the event’s page. Notifications that went out stay on phones.', 'Take it down', 'unmessage', { event: e.id, message: m.id }, 'Taken down.', e.id), 'bad'))))));
    return box;
  }

  /** Asks, does it, draws the page again and says [done]. */
  async function act(question, yes, path, body, done, then = open, no = 'Not now') {
    if (!await ask(question, yes, { bad: path !== 'soldout', no })) return;
    try { await call(path, body); await load(); show(then); say(done); } catch (e) { tell('said')(e); }
  }

  // --- The form: a new event, or a change ---
  function edit({ id = null, event = null, data = {}, notes = '', cover = null, photoSent = false }) {
    editing = { id, event, dirty: false, listed: photoSent ? null : cover }; photo = undefined; f.reset(); problems({}); say('', 'message'); say(''); clearTimeout(timer); if (!event && !id) open = null; mark();
    const set = (n, v) => { const i = f.elements[n]; if (i.type === 'checkbox') i.checked = !!v; else i.value = v ?? ''; };
    for (const k of ['title', 'description']) for (const l of ['en', 'ro']) set(`${k}.${l}`, data[k]?.[l]);
    for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'venue', 'locality', 'country', 'url', 'price', 'free']) set(k, data[k]);
    set('category', data.category || 'other'); set('notes', notes); free(); pic.show(cover, photoSent); $('rightsLine').hidden = true;
    $('heading').textContent = event ? 'Change the details' : id ? 'Change your event' : 'New event';
    $('how').textContent = !state.approval ? 'Skiers see it as soon as you send it.' : event ? 'We check a change before skiers see it. New dates or a new place are then sent to everyone going.' : 'We look at every new event before skiers see it.';
    $('actions').replaceChildren(button(event ? 'Send the change' : 'Send it', send, 'go'), button('Never mind', () => leave(() => show(open))));
    only('editor'); toTop(); $('heading').focus({ preventScroll: true });
  }
  const free = () => { f.elements.price.disabled = f.elements.free.checked; f.elements.price.placeholder = f.elements.free.checked ? '' : '50 lei'; };
  function read() {
    const v = (n) => f.elements[n].value.trim(), d = {};
    for (const k of ['title', 'description']) d[k] = { en: v(`${k}.en`), ro: v(`${k}.ro`) };
    for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'venue', 'locality', 'country', 'price', 'category']) d[k] = v(k);
    d.url = F.webAddress(v('url')); d.free = f.elements.free.checked; return d;
  }
  function problems(p) {
    f.querySelectorAll('.err').forEach((x) => x.remove()); f.querySelectorAll('[aria-invalid]').forEach((x) => { x.removeAttribute('aria-invalid'); x.removeAttribute('aria-describedby'); });
    for (const [k, textContent] of Object.entries(p)) {
      const i = f.elements[k] || f.elements[`${k}.en`]; if (!i) continue;
      const line = el('span', { className: 'err', id: `err-${k}`, textContent }); i.setAttribute('aria-invalid', 'true'); i.setAttribute('aria-describedby', line.id); i.closest('.field, .tick, .snap').append(line);
    }
  }
  async function send() {
    const { id, event } = editing, buttons = [...$('actions').children]; buttons.forEach((b) => { b.disabled = true; }); say('', 'message');
    try {
      const r = await call('send', { id, event, data: read(), notes: f.elements.notes.value, rights: f.elements.rights.checked, ...(photo === undefined ? {} : { photo: photo && photo.base64 }) });
      if (r.ok) {
        const before = new Set(all().map((x) => x.id)); await load(); show(event || id || all().find((x) => !before.has(x.id))?.id);
        say(r.live ? 'It’s live.' : event ? 'Sent. We check it, then skiers see the change.' : 'Got it! We’ll check it, then skiers see it.'); toTop();
      } else {
        problems(r.problems); say(r.problems.nothing ? 'Nothing is different yet. Change something first.' : 'Have a look at the fields in red.', 'message');
        (f.querySelector('[aria-invalid=true]') || $('message')).scrollIntoView({ block: 'center', behavior: 'smooth' }); f.querySelector('[aria-invalid=true]')?.focus({ preventScroll: true });
      }
    } catch (e) { tell('message')(e); if (!$('message').hidden) $('message').scrollIntoView({ block: 'center', behavior: 'smooth' }); }
    buttons.forEach((b) => { b.disabled = false; });
  }

  const pic = F.photoField(f.querySelector('.snap'), (p) => {
    photo = p === undefined ? null : p; if (!p && editing?.listed) pic.show(editing.listed, false); $('rightsLine').hidden = !p; f.elements.rights.checked = false; if (editing) editing.dirty = true;
    problems(p === undefined ? { photo: 'We can’t read this photo. Try another one' } : {});
  });
  F.suggestResorts(f.elements.locality, f.elements.country); F.finishAddress(f.elements.url);
  f.elements.free.addEventListener('change', free); f.addEventListener('submit', (e) => e.preventDefault());
  f.addEventListener('input', (e) => { if (editing) editing.dirty = true; const at = e.target.closest('.field, .tick'); at?.querySelector('.err')?.remove(); e.target.removeAttribute('aria-invalid'); if (!f.querySelector('.err')) say('', 'message'); });
  addEventListener('beforeunload', (e) => { if (editing?.dirty && !$('editor').hidden) e.preventDefault(); });
  // The next one by the same people: who organizes it is filled in.
  const fresh = () => leave(() => edit({ data: { organizer: state.events[0]?.data.organizer ?? state.sent[0]?.data.organizer } }));
  $('new').onclick = fresh; $('first').onclick = fresh;

  start(null, async () => {
    try {
      await load(); const option = ([value, textContent]) => el('option', { value, textContent });
      f.elements.category.replaceChildren(...state.choices.categories.map((c) => option([c, KIND[c] || c]))); f.elements.country.replaceChildren(option(['', 'Choose…']), ...state.choices.countries.map(option));
      // Straight to the one event there is, or the next one.
      const next = state.events.filter((e) => !e.over && e.status !== 'cancelled').at(-1) ?? all()[0]; show(next?.id);
    } catch (e) { tell('said')(e); }
  });
})();
