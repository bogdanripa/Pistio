// /admin/analytics/: the daily reports of server/reactivation.js, as tables.
'use strict';
(() => {
  const { $, el, call, start } = window.Staff;
  const platform = (p) => (p === 'ios' ? 'iOS' : 'Android');
  const KINDS = { welcome: 'Welcome', start: 'Start reminder', friends: 'Friends here' };
  const rate = (n, d) => (d ? [String(n), el('small', { textContent: `${((100 * n) / d).toFixed(1)}%` })] : ['—']);
  const cells = (tag, list) => el('tr', {}, ...list.map((c) => el(tag, {}, ...[c].flat().map((x) => (x instanceof Node ? x : String(x))))));
  const table = (labels, rows) => (rows.length ? el('div', { className: 'scroll', tabIndex: 0 }, el('table', {}, el('thead', {}, cells('th', labels)), el('tbody', {}, ...rows.map((r) => cells('td', r))))) : el('p', { className: 'empty', textContent: 'No observations in this window.' }));
  const h = (t) => el('h3', { textContent: t }), p = (t) => el('p', { textContent: t });

  const report = ({ day, access_counts: access, notification_counts: notices }, i) => el('details', { open: !i, className: 'panel' }, el('summary', { textContent: `Week ending before ${day} UTC` }),
    h('Background location'),
    table(['Platform', 'Active', 'Known', 'Granted', 'Not granted', 'Unknown', 'Monitoring on', 'Off', 'Granted but off'],
      access.map((a) => [platform(a.platform), a.active_users, ...[a.known_users, a.granted_users, a.not_granted_users, a.unknown_users, a.monitoring_enabled, a.monitoring_disabled, a.granted_but_disabled].map((n) => rate(n, a.active_users))])),
    h('Preferences and notification access'), p('Coverage uses all active accounts. Other percentages use only accounts with an explicit settings snapshot.'),
    table(['Platform', 'Coverage', 'Auto-start', 'Reminders', 'Arrival', 'Authorized', 'Provisional', 'Off', 'Unknown'],
      access.map((a) => [platform(a.platform), rate(a.snapshots, a.active_users), ...[a.auto_start, a.reminders, a.arrival, a.notifications_granted, a.notifications_provisional, a.notifications_off,
        a.snapshots - a.notifications_granted - a.notifications_provisional - a.notifications_off].map((n) => rate(n, a.snapshots))])),
    h('Notification follow-up'), p('Seven days ending 24 hours earlier. Each scheduled notice gets 24 hours of follow-up on the same account and device. The last column uses opens as its denominator. Other rates use schedules.'),
    table(['Platform', 'Notice', 'Accounts', 'Scheduled', 'Interacted', 'Declined', 'Opened', 'Day started', 'Started after open'],
      notices.map((n) => [platform(n.platform), KINDS[n.kind], n.accounts, n.scheduled, ...[n.interacted, n.declined, n.opened, n.started].map((v) => rate(v, n.scheduled)), rate(n.after_open, n.opened)])));

  start('analytics', async () => {
    try { const { rows } = await call('analytics'); $('days').replaceChildren(...(rows.length ? rows.map(report) : [el('p', { className: 'empty', textContent: 'Waiting for the first daily report.' })])); }
    catch (e) { if (e.message !== 'sign_in') $('days').replaceChildren(el('p', { className: 'empty', textContent: 'The reports didn’t load. Reload the page in a moment.' })); }
  });
})();
