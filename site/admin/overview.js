// /admin/: how many skiers, how that grows, what they do and what waits for us (server/overview.js; totals only).
'use strict';
(() => {
  const { $, el, call, start } = window.Staff, { overDays, keys, meter, table, panel, date } = window.Charts;
  const n = (x, one, many = `${one}s`) => `${x.toLocaleString('en')} ${x === 1 ? one : many}`;
  const APART = 'Opened once';
  let data, range = 30;

  const tile = (name, value, text, main) => el('div', { className: `panel tile${main ? ' main' : ''}` }, el('b', { textContent: name }), el('strong', { textContent: value.toLocaleString('en') }), el('span', { textContent: text }));

  function growth() {
    const { days } = data; let all = 0;
    const whole = days.map((d) => ({ ...d, total: (all += d.skiers) })), shown = range ? whole.slice(-range) : whole, col = (k) => shown.map((d) => d[k]), dates = col('day');
    if (!shown.length) { $('growth').replaceChildren(); return; }
    const last = shown.at(-1), sum = (k) => shown.reduce((a, d) => a + (d[k] || 0), 0);
    const joined = [{ name: 'Skiers', values: col('skiers') }, { name: APART, values: col('once'), apart: true }];
    const buttons = days.length > 30 && el('div', { className: 'range' }, ...[[30, '30 days'], [90, '90 days'], [0, 'Since launch']].map(([k, name]) => {
      const b = el('button', { type: 'button', textContent: name, onclick: () => { range = k; growth(); $('growth').querySelector('[aria-pressed=true]').focus(); } }); b.setAttribute('aria-pressed', String(range === k)); return b;
    }));
    const { apkDownloads } = data;
    const visitors = panel('Website visitors', `People who looked at pistioapp.com that day.${apkDownloads === null ? '' : ` The Android app was downloaded there ${n(apkDownloads, 'time')} so far, updates and our own tries included.`}`,
      overDays({ days: dates, kind: 'columns', series: [{ name: 'Visitors', values: col('visitors') }], label: `Website visitors each day; ${last.visitors ?? 0} today` }));
    const opened = panel('Who opens the app', 'Skiers with the app open at least once that day.', overDays({ days: dates, kind: 'columns', series: [{ name: 'Opened the app', values: col('opened') }], label: `Skiers who opened the app each day; ${last.opened ?? 0} today` }));
    const every = el('section', { className: 'panel wide every' }, el('details', {}, el('summary', { textContent: 'Every day as a table' }), table(['Day', 'Website visitors', 'Skiers in all', 'Joined', APART, 'Opened the app'], [...shown].reverse().map((d) => [date(d.day), d.visitors, d.total, d.skiers, d.once, d.opened]))));
    $('growth').replaceChildren(...(buttons ? [buttons] : []),
      panel('Skiers in all', `Since ${date(days[0].day)}, when the first one joined.`, overDays({ days: dates, kind: 'line', series: [{ name: 'Skiers', values: col('total') }], label: `Skiers in all, from ${shown[0].total} to ${last.total}` })),
      panel('Who joined', `${n(sum('skiers'), 'skier')}, and ${n(sum('once'), 'account')} that only opened the app once.`, overDays({ days: dates, kind: 'columns', series: joined, label: `Accounts made each day: ${sum('skiers')} skiers, ${sum('once')} that opened once` }), keys(joined)),
      visitors, opened, every);
  }

  function more(waiting) {
    const { skiers, doing, opened, phones, snow, crashes } = data;
    const num = (x) => (typeof x === 'number' ? x.toLocaleString('en') : x);
    const row = (name, value, href, wait) => { const kids = [el('span', { textContent: name }), el(wait ? 'span' : 'b', { className: wait ? 'tag wait' : '', textContent: num(value) })]; return el('li', {}, href ? el('a', { href }, ...kids) : el('div', {}, ...kids)); };
    const PLATFORM = { ios: ['iPhone', 'the App Store'], android: ['Android', 'Google Play'] };
    const WAITING = [['messages', 'Reported messages', '/admin/messages/'], ['problems', 'Problem reports', '/admin/problems/'], ['closed', 'Slopes and lifts reported closed for good', '/admin/closed/'], ['found', 'Slopes and places skiers found', '/admin/found/'], ['webcams', 'Webcams to check', '/admin/webcams/'], ['events', 'Events sent in', '/admin/events/']].filter(([k]) => Number.isInteger(waiting?.[k]));
    $('more').replaceChildren(
      panel('What skiers do', `Out of ${n(skiers, 'skier')}.`, el('div', { className: 'meters' }, meter('Opened the app this week', opened.week, skiers), meter('Have a friend on Pistio', doing.friend, skiers), meter('Are in a ski group', doing.group, skiers), meter('Can get notifications', doing.push, skiers), meter('Recorded a ski day', doing.skied, skiers))),
      panel('Waiting for us', '', el('ul', { className: 'rows' }, ...WAITING.map(([k, name, href]) => row(name, waiting[k], href, waiting[k] > 0)), row(`Crashes on skiers’ phones, last 7 days${crashes.build ? `, newest on build ${crashes.build}` : ''}`, crashes.crashes ? `${crashes.crashes} on ${n(crashes.phones, 'phone')}` : 0, null, crashes.crashes > 0))),
      panel('Phones and versions', 'How many run the newest version.', phones.length ? '' : el('p', { className: 'empty', textContent: 'No phones yet.' }), el('div', { className: 'meters' }, ...phones.map((p) => { const [name, store] = PLATFORM[p.platform]; return p.build ? meter(name, p.current, p.skiers, `On ${p.version} (${p.build}), the newest in ${store}, or a test build after it.`) : meter(name, p.skiers, skiers, `Not in ${store} yet`); }))),
      panel('On the snow', 'The last 30 days.', snow.skiers ? el('ul', { className: 'rows' }, row('Skiing today', snow.today), row('Skiers', snow.skiers), row('Ski days', snow.days), ...snow.resorts.map((r) => row(r.name, `${n(r.skiers, 'skier')}, ${n(r.days, 'day')}`))) : el('p', { className: 'empty', textContent: 'No skier has recorded a day at a resort yet.' })));
  }

  async function load() {
    try {
      const [o, waiting] = await Promise.all([call('overview'), call('waiting').catch(() => null)]); data = o;
      const { skiers, once, new7, before7, opened, snow } = data;
      $('lead').removeAttribute('aria-busy');
      $('lead').textContent = skiers ? `${n(skiers, 'person', 'people')} on Pistio, ${new7} of them new this week. Counted at ${new Date(data.at * 1000).toLocaleTimeString('en-GB', { timeStyle: 'short' })}.` : 'Nobody has signed up yet.';
      $('tiles').replaceChildren(tile('Skiers', skiers, `+${new7} this week, ${before7 ? `+${before7}` : 'none'} the week before`, true), tile('Opened the app today', opened.today, `${opened.week.toLocaleString('en')} in the last 7 days`),
        tile('On the snow today', snow.today, `${snow.skiers.toLocaleString('en')} in the last 30 days`), tile(APART, once, 'Signed up, looked and never came back'));
      $('overview').hidden = false; growth(); more(waiting);
      $('notes').textContent = `“${APART}” is mostly the stores’ test robots: gone within an hour of signing up, no friends, never back. A person who only had a look counts there too. Someone new counts as a skier until their first day is over. Our own test phones and the stores’ shared login are left out everywhere. Website visitors are counted without cookies, once a day each, so someone who comes back tomorrow counts again; days before 23 December weren’t counted.`
        + (opened.silent ? ` ${n(opened.silent, 'skier’s phone', 'skiers’ phones')} reached us this week without telling us if the app was open, so “opened the app” may be a little low.` : '');
    } catch (e) {
      if (e.message === 'sign_in') return;
      $('lead').removeAttribute('aria-busy');
      $('lead').textContent = e.message === 'not_staff' ? 'The numbers are for another account. Your pages are in the menu above.' : 'The numbers didn’t load. Reload the page in a moment.';
    }
  }
  start(null, load);
})();
