// /admin/analytics/: can Pistio wake up at the resort, may it notify, and do its notifications bring skiers back
// (the daily reports of server/reactivation.js).
'use strict';
(() => {
  const { $, el, call, start } = window.Staff, { meter, table, panel, percent, date } = window.Charts;
  const PLATFORM = { ios: 'iPhone', android: 'Android' }, KINDS = { welcome: 'Welcome to the resort', start: 'Start your day', friends: 'Friends are here' };
  const share = (n, of) => (of ? `${n} (${percent(n, of)}%)` : null);
  const both = (r, of) => ['ios', 'android'].map((p) => of(r.access_counts.find((a) => a.platform === p)));

  const phone = (a) => panel(PLATFORM[a.platform], `${a.active_users} ${a.active_users === 1 ? 'skier' : 'skiers'} opened the app that week.`, el('div', { className: 'meters' },
    meter('Location allowed in the background', a.granted_users, a.known_users, `Without it Pistio can’t notice the resort by itself.${a.unknown_users ? ` Not known for ${a.unknown_users} more.` : ''}`),
    meter('Watching for a resort', a.monitoring_enabled, a.monitoring_enabled + a.monitoring_disabled),
    ...(a.snapshots ? [meter('Notifications allowed', a.notifications_granted, a.snapshots, a.notifications_provisional ? `${a.notifications_provisional} more get them quietly, without a sound or banner.` : ''),
      meter('Day starts by itself', a.auto_start, a.snapshots), meter('Morning reminder on', a.reminders, a.snapshots), meter('Arrival notice on', a.arrival, a.snapshots)]
      : [el('p', { className: 'empty', textContent: 'Their app versions don’t report their settings yet.' })])));

  function draw(rows) {
    const [last, ...before] = rows;
    if (!last) { $('lead').textContent = 'The first report comes after midnight.'; return; }
    $('lead').textContent = `The week up to ${date(last.day)}. Only skiers count: no test phones, store reviewers or store robots.`;
    const notices = last.notification_counts;
    $('reports').replaceChildren(
      last.access_counts.length ? el('div', { className: 'pair' }, ...[...last.access_counts].sort((a) => (a.platform === 'ios' ? -1 : 1)).map(phone)) : el('div', { className: 'pair' }, panel('Nobody opened the app that week', '')),
      el('div', { className: 'pair' }, ...[
        panel('Do notifications bring skiers back?', 'What happened within a day of each notification a phone was asked to show. We can’t see if it was read, and a day can also start by itself.',
          notices.length ? table(['Notification', 'Phone', 'Shown to', 'Sent', 'Opened', 'Turned down', 'Day started'], notices.map((n) => [KINDS[n.kind] || n.kind, PLATFORM[n.platform], n.accounts, n.scheduled, share(n.opened, n.scheduled), share(n.declined, n.scheduled), share(n.started, n.scheduled)]))
            : el('p', { className: 'empty', textContent: 'No notification reached this report yet. Phones need the newest app version, and each notification gets a full day before it counts.' })),
        panel('Earlier weeks', 'Each row is the seven days up to that date.',
          before.length ? table(['Up to', 'iPhone skiers', 'Android skiers', 'iPhone, background location', 'Android, background location'], before.map((r) => [date(r.day), ...both(r, (a) => a?.active_users ?? 0), ...both(r, (a) => (a ? share(a.granted_users, a.known_users) : null))])) : el('p', { className: 'empty', textContent: 'This is the first one.' })),
      ].map((x) => { x.classList.add('wide'); return x; })));
  }

  start('analytics', async () => {
    try { draw((await call('analytics')).rows); }
    catch (e) { if (e.message !== 'sign_in') $('lead').textContent = 'The reports didn’t load. Reload the page in a moment.'; }
  });
})();
