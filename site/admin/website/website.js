// /admin/website/: who is on pistioapp.com now, what each does, and the totals of the last days (server/visits.js).
'use strict';
(() => {
  const { $, el, call, start } = window.Staff, { meter, panel } = window.Charts;
  const EVERY = 5000, FEW = 5, ROWS = 8;
  const DEVICE = { iphone: 'iPhone', ipad: 'iPad', android: 'Android', computer: 'Computer' };
  const DID = { get_app: 'Tapped Get the app', store_ios: 'Went to the App Store', store_android: 'Went to Google Play', apk: 'Downloaded the Android app', open_app: 'Tapped Open in Pistio', screens: 'Looked at the app’s screens',
    map: 'Used a map', map_full: 'Opened the full map', search: 'Searched for a resort', share: 'Tapped Share', partners: 'Went to the partners’ page', link: 'Followed a link to another site', mail: 'Tapped an email address',
    ads_yes: 'Allowed ad cookies', ads_no: 'Refused ad cookies', end: 'Reached the end of the page' };
  const STORE = new Set(['store_ios', 'store_android', 'apk']);
  const PAGES = { '/': 'Homepage', '/index.html': 'Homepage', '/resorts/': 'All resorts', '/articles/': 'All articles', '/privacy.html': 'Privacy', '/terms.html': 'Terms', '/support.html': 'Support', '/invite.html': 'A friend’s invite', '/changelog.html': 'What’s new' };
  const lands = new Intl.DisplayNames(['en'], { type: 'region' });
  const land = (c) => { try { return c ? lands.of(c) : 'Unknown country'; } catch { return c; } };
  const words = (s) => { const w = s.replace(/-/g, ' '); return w.charAt(0).toUpperCase() + w.slice(1); };
  const n = (x, one, many = `${one}s`) => `${x.toLocaleString('en')} ${x === 1 ? one : many}`;
  const clock = (t) => new Date(t * 1000).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' });
  const all = new Set(); // whose whole list is open
  let days = 1, data = null, asked = 0;

  /** An address the way we'd say it. */
  function page(at) {
    if (PAGES[at]) return PAGES[at];
    const [, kind, one, two] = at.split('/');
    if (kind === 'resorts' && one) return two ? `${words(two)}, ${words(one)}` : `Resort: ${words(one)}`;
    if (kind === 'articles' && one) return `Article: ${words(one)}`;
    if (kind === 'events' && one) return `Event: ${words(one)}`;
    return at;
  }
  const NAMES = { 'com.google.android.gm': 'Gmail', 'com.google.android.googlequicksearchbox': 'Google', 'mail.google.com': 'Gmail', 't.co': 'X', 'chatgpt.com': 'ChatGPT', 'claude.ai': 'Claude' };
  function source(s) {
    if (!s) return 'Straight here';
    if (s.startsWith('c-') && !s.includes('.')) return `Campaign: ${data.campaigns[s] || s}`;
    return NAMES[s] || (/^google\.[a-z.]+$/.test(s) ? 'Google' : s);
  }

  function visitor(p) {
    const open = all.has(p.id), steps = open ? p.steps : p.steps.slice(-FEW), more = p.steps.length - FEW;
    const list = el('ol', { className: 'steps' }, ...steps.map((s) => el('li', {}, el('time', { textContent: clock(s.at) }), s.did === 'open' ? el('span', { className: 'page', textContent: page(s.page) }) : el('span', { className: STORE.has(s.did) ? 'store' : '', textContent: DID[s.did] || s.did }))));
    const stayed = Math.round((p.last - p.first) / 60);
    const box = el('article', { className: `panel visitor${p.here ? ' on' : ''}` }, el('h3', { textContent: p.here ? page(p.page) : `Left at ${clock(p.last)}` }),
      el('p', { className: 'meta', textContent: [land(p.country), DEVICE[p.device], source(p.source)].filter(Boolean).join(' · ') }),
      el('p', { className: 'meta', textContent: p.here ? `Here since ${clock(p.first)}` : stayed ? `First seen ${n(stayed, 'minute')} before that` : 'Here for less than a minute' }), list);
    if (more > 0) {
      const b = el('button', { type: 'button', textContent: open ? 'Show less' : `Show all ${p.steps.length} steps`, onclick: () => { if (open) all.delete(p.id); else all.add(p.id); people(); document.querySelector(`[data-who="${p.id}"]`)?.focus(); } });
      b.dataset.who = p.id; b.setAttribute('aria-expanded', String(open)); box.append(b);
    }
    return box;
  }

  let drawn = '';
  function people() {
    // Every five seconds, but only when something changed: what's being read, or has the keyboard, stays put.
    const now = JSON.stringify([data.people.map((p) => (p.here ? { ...p, last: 0 } : p)), data.campaigns, data.now, [...all]]); if (now === drawn) return; drawn = now;
    const had = document.activeElement?.dataset?.who;
    const here = data.people.filter((p) => p.here), gone = data.people.filter((p) => !p.here);
    $('people').replaceChildren(el('h2', { textContent: data.now > here.length ? `Here now: the last ${here.length} to come, of ${data.now.toLocaleString('en')}` : 'Here now' }), here.length ? el('div', { className: 'visitors' }, ...here.map(visitor)) : el('div', { className: 'visitors' }, el('p', { className: 'empty', textContent: 'Nobody at the moment. Whoever comes shows up here within seconds.' })),
      ...(gone.length ? [el('h2', { textContent: 'Earlier today' }), el('div', { className: 'visitors' }, ...gone.map(visitor))] : []));
    if (had) document.querySelector(`[data-who="${had}"]`)?.focus();
  }

  const tile = (name, value, text, main) => el('div', { className: `panel tile${main ? ' main' : ''}` }, el('b', {}, ...(main && value ? [el('i', { className: 'live' })] : []), name), el('strong', { textContent: value.toLocaleString('en') }), el('span', { textContent: text }));
  const WHEN = { 1: 'today', 7: 'in the last 7 days', 30: 'in the last 30 days' };

  let summed = '';
  function totals() {
    const { totals: t, visitors, now } = data, when = WHEN[days], as = JSON.stringify([t, visitors, now, days, data.campaigns]); if (as === summed) return; summed = as;
    const store = t.store[0]?.[1] || 0, asked = t.did.find(([d]) => d === 'get_app')?.[1] || 0, counted = t.device.reduce((a, [, x]) => a + x, 0);
    $('tiles').replaceChildren(tile('Here now', now, now === 1 ? 'person on pistioapp.com' : 'people on pistioapp.com', true), tile('Visitors', visitors, when),
      tile('Tapped Get the app', asked, when), tile('Went on to a store', store, `${when}, ${counted ? Math.round((100 * store) / counted) : 0}% of visitors`));
    const list = (title, sub, rows, name) => {
      const lines = rows.map(([k, x]) => meter(name(k), Math.min(x, counted), counted)), rest = lines.splice(ROWS);
      return panel(title, sub, lines.length ? el('div', { className: 'meters' }, ...lines) : el('p', { className: 'empty', textContent: 'Nothing yet.' }), ...(rest.length ? [el('details', {}, el('summary', { textContent: `${rest.length} more` }), el('div', { className: 'meters' }, ...rest))] : []));
    };
    $('totals').replaceChildren(list('Where they came from', 'The last site or link of ours that brought them.', t.source, source), list('What they did', 'How many visitors did it at least once.', t.did, (d) => DID[d] || d),
      list('Pages', 'How many visitors opened each.', t.page, page), list('Countries', 'By their internet connection.', t.country, land), list('Phones and computers', '', t.device, (d) => DEVICE[d]));
  }

  function range() {
    $('range').replaceChildren(...[[1, 'Today'], [7, '7 days'], [30, '30 days']].map(([k, name]) => {
      const b = el('button', { type: 'button', textContent: name, onclick: () => { days = k; range(); $('range').querySelector('[aria-pressed=true]').focus(); load(); } }); b.setAttribute('aria-pressed', String(days === k)); return b;
    }));
  }

  async function load() {
    const mine = ++asked;
    try {
      const got = await call(`website?days=${days}`); if (mine !== asked) return;
      data = got; $('site').hidden = false; $('lead').removeAttribute('aria-busy');
      $('lead').textContent = 'Live: what people do on pistioapp.com, a few seconds after they do it.';
      totals(); people();
    } catch (e) {
      if (e.message === 'sign_in' || mine !== asked) return;
      $('lead').removeAttribute('aria-busy');
      $('lead').textContent = `The numbers didn’t load. ${data ? 'What’s below is from a moment ago. ' : ''}We keep trying.`;
    }
  }
  start('analytics', () => {
    range(); load();
    // Not in a hidden tab, nor behind the sign-in, which runs out after an hour.
    setInterval(() => { if (!document.hidden && $('signin').hidden) load(); }, EVERY);
    document.addEventListener('visibilitychange', () => { if (!document.hidden && $('signin').hidden) load(); });
  });
})();
