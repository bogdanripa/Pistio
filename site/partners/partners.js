// /partners/: a partner's own events: add one, change it, and notify everyone going. Data and rules: server/partners.js.
'use strict';
(() => {
  const { $, el, start, ask, day } = window.Staff, F = window.PistioForms, f = $('f');
  const call = (path, body) => window.Staff.call('events/' + path, body);
  const MAX = 300;
  let state = { events: [], sent: [], choices: { categories: [], countries: [] } }, open = null, editing = null, photo, timer;
  const drafts = new Map(); // a message being written, by event: drawing the page again must not lose it
  const KIND = { festival: 'Festival', trip: 'Trip', concert: 'Concert', party: 'Party', race: 'Race', workshop: 'Course or camp', other: 'Something else' };
  const WORDS = { one_an_hour: 'One message an hour. Try again a little later.', over: 'This event is over.', empty: 'Write something first.', too_long: `At most ${MAX} characters.`, already_taken: 'We’re already working on this one. Reload the page to see how it stands.',
    too_many_requests: 'That’s a lot in one hour. Try again later.', too_many_waiting: 'Sixty events are waiting for us already. Give us a moment to look at them.', unknown_event: 'This event isn’t yours any more. Reload the page.', changed_meanwhile: 'It was changed a moment ago. Reload the page and try again.' };
  const button = (textContent, onclick, className = '') => el('button', { type: 'button', textContent, onclick, className });
  const text = (tag, textContent, className = '') => el(tag, { textContent, className });
  let quiet;
  const say = (t, where = 'said') => { $(where).textContent = t; $(where).hidden = !t; if (where === 'said' && t) { clearTimeout(quiet); quiet = setTimeout(() => { $('said').hidden = true; }, 10000); } };
  const tell = (where) => (e) => { if (e.message !== 'sign_in') say(WORDS[e.message] || (e instanceof TypeError ? 'You seem to be offline. What you typed is still here.' : 'It didn’t work. Nothing was changed. Try again.'), where); };
  const name = (d) => d.title?.en || d.title?.ro || 'No name yet';
  const date = (s) => new Date(`${s}T12:00Z`).toLocaleDateString('en-GB', { dateStyle: 'medium', timeZone: 'UTC' });
  const when = (d) => (d.startDate ? date(d.startDate) + (d.endDate ? ` to ${date(d.endDate)}` : '') + (d.startTime ? `, ${d.startTime}` : '') : 'No date yet');
  const nation = (code) => state.choices.countries.find((c) => c[0] === code)?.[1] || '';
  // How many skiers tapped "I'm going" in Pistio. Never shown as how many come to the event, and never as a zero.
  const people = (n) => (n === 1 ? '1 skier' : `${n} skiers`);
  const clock = (t) => new Date(t * 1000).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' });

  /** What an event is right now: [label, class]. */
  const status = (x) => (x.status === 'new' || x.status === 'draft' ? ['Being checked', 'wait'] : x.status === 'dismissed' ? ['Sent back', 'cancelled'] : x.status === 'cancelled' ? ['Cancelled', 'cancelled']
    : x.over && x.status !== 'postponed' ? ['Over', ''] : x.status === 'postponed' ? ['Postponed', 'postponed'] : x.soldOut ? ['Sold out', 'published'] : ['Live', 'published']);
  const tag = (x) => { const [t, c] = status(x); return text('span', t, `tag ${c}`); };
  // One list, the next event to happen first; what's over or cancelled comes last, latest first.
  const past = (x) => x.over || x.status === 'cancelled' || (x.data.endDate || x.data.startDate || '9999') < new Date().toISOString().slice(0, 10), at = (x) => `${x.data.startDate || '9999'} ${x.data.startTime || ''}`;
  const all = () => [...state.sent, ...state.events].sort((a, b) => past(a) - past(b) || (at(a) < at(b) ? -1 : 1) * (past(a) ? -1 : 1));

  async function load() {
    state = await call('list');
    $('list').replaceChildren(...all().map((x) => {
      const b = button('', () => leave(() => show(x.id, true)), 'item'); b.dataset.id = x.id;
      b.append(text('b', name(x.data)), el('span', {}, tag(x), text('small', [when(x.data), x.data.locality].filter(Boolean).join(' · ')), ...(x.going ? [text('small', `${people(x.going)} get${x.going === 1 ? 's' : ''} your updates`)] : [])));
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

  /** The same event again as a new one: for the next concert of a festival. */
  const again = (x, cover) => button('Copy this event', () => leave(() => edit({ data: x.data, who: x.who, cover, copy: true })));
  const hero = (x, cover, ...more) => el('section', { className: 'hero-card' }, ...(cover ? [el('img', { src: cover, alt: '' })] : []),
    el('div', {}, tag(x), text('h2', name(x.data)), text('p', [when(x.data), [x.data.venue, x.data.locality, nation(x.data.country)].filter(Boolean).join(', ')].join(' · ')), ...more));

  function sentParts(s) {
    const back = s.status === 'dismissed', note = back ? 'Skiers don’t see it yet. Fix it and send it again.' : 'We look at every new event before skiers see it. It turns up here as Live once it’s out. You can still change it.';
    const cover = s.photo && `/api/partners/events/photo/${s.id}?${s.at}`;
    return [hero(s, cover, text('p', note)), ...(back ? [el('section', { className: 'note' }, text('b', 'Why we sent it back'), text('p', s.reason || 'Write to support@pistioapp.com and we’ll tell you.'))] : []), el('section', { className: 'panel', id: 'manage' }, el('div', { className: 'bar' }, button(back ? 'Fix it' : 'Change it', () => edit({ id: s.id, data: s.data, who: s.who, notes: s.notes, cover, photoSent: s.photo }), 'go'), again(s, cover),
      button(back ? 'Delete it' : 'Take it back', () => act(back ? 'Delete it? What you typed is lost.' : 'Take it back? We won’t look at it any more.', back ? 'Delete it' : 'Take it back', 'withdraw', { id: s.id }, back ? 'Deleted.' : 'Taken back.', null), 'bad')))];
  }

  function eventParts(e) {
    const out = [hero(e, e.cover, ...(e.status === 'draft' ? [text('p', 'We’re getting it ready. Skiers see it as soon as it’s live.')]
      : [...(e.going ? [el('div', { className: 'going' }, text('b', String(e.going)), text('span', `${e.going === 1 ? 'skier gets' : 'skiers get'} your updates in Pistio`))] : []), el('a', { href: `/events/${e.slug}`, target: '_blank', rel: 'noopener', textContent: 'See event page' })]))];
    const cover = e.change?.photo ? `/api/partners/events/photo/${e.change.id}?${e.change.at}` : e.cover;
    const change = () => edit({ event: e.id, data: e.change?.data ?? e.data, who: (e.change ?? e).who, notes: e.change?.notes, cover, photoSent: !!e.change?.photo });
    if (e.change?.status === 'dismissed') out.push(el('section', { className: 'note' }, text('b', 'We sent your change back'), text('p', e.change.reason || 'Write to support@pistioapp.com and we’ll tell you why.'), text('p', 'Skiers still see the event as it was.'), el('div', { className: 'bar' }, button('Fix it', change, 'go'), button('Drop the change', () => act('Drop the change? The event stays as it is.', 'Drop it', 'withdraw', { id: e.change.id }, 'Dropped.'), 'bad'))));
    else if (e.change) out.push(el('section', { className: 'note' }, text('p', 'We’re checking the change you sent. Until then skiers see the event as it was.'), el('div', { className: 'bar' }, button('Look at it again', change), button('Take the change back', () => act('Take the change back? The event stays as it is.', 'Take it back', 'withdraw', { id: e.change.id }, 'Taken back.'), 'bad'))));
    if (e.status !== 'draft') out.push(messages(e));
    const live = e.status === 'published' && !e.over;
    if (e.over || e.status === 'cancelled') out.push(el('section', { className: 'panel', id: 'manage' }, el('div', { className: 'bar' }, again(e, e.cover))));
    else out.push(el('section', { className: 'panel', id: 'manage' }, text('h2', 'Manage it'), el('div', { className: 'bar' }, ...(e.change ? [] : [button('Change the details', change)]), again(e, e.cover),
      ...(live ? [button(e.soldOut ? 'Not sold out' : 'Sold out', () => act(e.soldOut ? 'Show that there are places again?' : 'Show it as sold out? It stays in the app.', e.soldOut ? 'Not sold out' : 'Sold out', 'soldout', { event: e.id, soldOut: !e.soldOut }, 'Done. Skiers see it now.'))] : []),
      ...(e.status !== 'draft' ? [button('Cancel the event', () => act(`Cancel the event? ${e.going ? `We tell the ${people(e.going)} who get${e.going === 1 ? 's' : ''} your updates. ` : ''}Only we can bring it back.`, 'Cancel the event', 'cancel', { event: e.id }, 'Cancelled.', e.id, 'Keep the event'), 'bad')] : []))));
    return out;
  }

  function messages(e) {
    const box = el('section', { className: 'panel' }, text('h2', 'Notify everyone going'));
    if (e.canMessage) {
      const area = el('textarea', { maxLength: MAX, value: drafts.get(e.id) || '', placeholder: 'Meet at the gondola at 18:30. Bring a headlamp.' }), left = text('small', ''), send = button('Send', go, 'go'), wait = text('p', '', 'hint'), wrong = text('p', '', 'err');
      wrong.setAttribute('role', 'alert');
      const draw = () => {
        left.textContent = `${area.value.length} of ${MAX} characters`; const later = e.nextMessageAt && e.nextMessageAt * 1000 > Date.now();
        send.disabled = !!later || !e.going; send.textContent = e.going ? `Send to ${people(e.going)}` : 'Send';
        wait.textContent = !e.going ? 'It goes to skiers who tap “I’m going” in Pistio. You can write as soon as someone has.' : later ? `One message an hour. You can send the next one at ${clock(e.nextMessageAt)}.` : 'It goes to skiers who tapped “I’m going” in Pistio, as a notification, and stays on the event’s page. One message an hour.';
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
  function edit({ id = null, event = null, data = {}, who = {}, notes = '', cover = null, photoSent = false, copy = false }) {
    editing = { id, event, dirty: false, listed: photoSent || copy ? null : cover }; photo = undefined; f.reset(); problems({}); say('', 'message'); say(''); clearTimeout(timer); if (!event && !id) open = null; mark();
    const set = (n, v) => { const i = f.elements[n]; if (i.type === 'checkbox') i.checked = !!v; else i.value = v ?? ''; };
    for (const k of ['title', 'description']) for (const l of ['en', 'ro']) set(`${k}.${l}`, data[k]?.[l]);
    for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'venue', 'locality', 'country', 'url', 'price', 'free']) set(k, data[k]);
    // A country unless they say otherwise; the country follows the event's until they pick one. A copy can't keep a rule that staff made.
    const seen = who.show && !(copy && who.show === 'same') ? who.show : 'country'; editing.from = !!who.showFrom; set('showFrom', who.showFrom || data.country);
    $('samePart').hidden = seen !== 'same'; $('samePart').querySelector('span').textContent = `As it is now: ${who.showNow || ''}`; f.elements.show.value = seen; audience();
    set('category', data.category || 'other'); set('notes', notes); free(); pic.show(copy ? null : cover, photoSent); $('rightsLine').hidden = true;
    if (copy) { if ((data.endDate || data.startDate || '') < new Date().toISOString().slice(0, 10)) for (const k of ['startDate', 'endDate']) set(k, ''); editing.same = JSON.stringify(read()); if (cover) copyPhoto(cover, editing); }
    $('heading').textContent = copy ? 'Copy of an event' : event ? 'Change the details' : id ? 'Change your event' : 'New event';
    $('how').textContent = (copy ? `Everything from “${name(data)}” is filled in. Change what’s different. ` : '') + (!state.approval ? 'Skiers see it as soon as you send it.' : event ? 'We check a change before skiers see it. New dates or a new place are then sent to everyone going.' : 'We look at every new event before skiers see it.');
    $('actions').replaceChildren(button(event ? 'Send the change' : 'Send it', send, 'go'), button('Never mind', () => leave(() => show(open))));
    only('editor'); toTop(); $('heading').focus({ preventScroll: true });
  }
  /** A copy takes the photo along; whether they may use it, they say again. */
  async function copyPhoto(url, mine) {
    try { const p = await F.shrink(await (await fetch(url)).blob()); if (editing !== mine || photo !== undefined) return; photo = p; pic.show(p.url); $('rightsLine').hidden = false; } catch { /* without a photo then */ }
  }
  /** "Who sees it" in the words of what's typed above. */
  function audience() {
    const i = f.elements; if (!editing?.from) i.showFrom.value = i.country.value;
    f.querySelector('[data-from]').textContent = nation(i.showFrom.value) || 'one country'; f.querySelector('[data-place]').textContent = i.locality.value.trim() || 'the resort'; $('fromPart').hidden = i.show.value !== 'country';
  }
  const free = () => { f.elements.price.disabled = f.elements.free.checked; f.elements.price.placeholder = f.elements.free.checked ? '' : '50 lei'; };
  function read() {
    const v = (n) => f.elements[n].value.trim(), d = {};
    for (const k of ['title', 'description']) d[k] = { en: v(`${k}.en`), ro: v(`${k}.ro`) };
    for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'venue', 'locality', 'country', 'price', 'category']) d[k] = v(k);
    d.show = v('show'); d.showFrom = v('showFrom'); d.url = F.webAddress(v('url')); d.free = f.elements.free.checked; return d;
  }
  function problems(p) {
    f.querySelectorAll('.err').forEach((x) => x.remove()); f.querySelectorAll('[aria-invalid]').forEach((x) => { x.removeAttribute('aria-invalid'); x.removeAttribute('aria-describedby'); });
    for (const [k, textContent] of Object.entries(p)) {
      const i = k === 'show' ? f.querySelector('[name=show]:checked') : f.elements[k] || f.elements[`${k}.en`]; if (!i) continue;
      const line = el('span', { className: 'err', id: `err-${k}`, textContent }); i.setAttribute('aria-invalid', 'true'); i.setAttribute('aria-describedby', line.id); i.closest('.field, .tick, .snap').append(line);
    }
  }
  async function send() {
    const { id, event } = editing, buttons = [...$('actions').children]; buttons.forEach((b) => { b.disabled = true; }); say('', 'message');
    if (editing.same === JSON.stringify(read())) { say('It’s still the same as the first one. Change its name or its time.', 'message'); $('message').scrollIntoView({ block: 'center', behavior: 'smooth' }); buttons.forEach((b) => { b.disabled = false; }); return; }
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
  f.elements.showFrom.addEventListener('input', () => { editing.from = true; }); for (const x of ['input', 'change']) f.addEventListener(x, audience);
  f.elements.free.addEventListener('change', free); f.addEventListener('submit', (e) => e.preventDefault());
  f.addEventListener('input', (e) => { if (editing) editing.dirty = true; const at = e.target.closest('.field, .tick'); at?.querySelector('.err')?.remove(); e.target.removeAttribute('aria-invalid'); if (e.target.name === 'show') f.querySelectorAll('#show .err').forEach((x) => x.remove()); if (!f.querySelector('.err')) say('', 'message'); });
  addEventListener('beforeunload', (e) => { if (editing?.dirty && !$('editor').hidden) e.preventDefault(); });
  // The next one by the same people: who organizes it is filled in.
  const fresh = () => leave(() => edit({ data: { organizer: state.events[0]?.data.organizer ?? state.sent[0]?.data.organizer } }));
  $('new').onclick = fresh; $('first').onclick = fresh;

  start(null, async () => {
    try {
      await load(); const option = ([value, textContent]) => el('option', { value, textContent });
      f.elements.category.replaceChildren(...state.choices.categories.map((c) => option([c, KIND[c] || c]))); for (const k of ['country', 'showFrom']) f.elements[k].replaceChildren(option(['', 'Choose…']), ...state.choices.countries.map(option));
      // Straight to the one event there is, or the next one.
      show(all()[0]?.id);
      // From "Add a new community event" in the app: straight to the form.
      if (new URLSearchParams(location.search).has('new')) { history.replaceState(null, '', location.pathname); $('new').onclick(); }
    } catch (e) { tell('said')(e); }
  });
})();
