import { readFileSync } from 'node:fs';
import { randomBytes } from 'node:crypto';

const report = name => readFileSync(new URL('./reports/' + name + '.sql', import.meta.url), 'utf8').trim().replace(/;$/, '');
const access = report('background-access').replace('now() AS cutoff', '$1::timestamptz AS cutoff');
const notifications = report('notifications');

export const REACTIVATION_SCHEMA = `
CREATE TABLE IF NOT EXISTS reactivation_daily (
  cutoff date PRIMARY KEY,
  access_counts jsonb NOT NULL,
  notification_counts jsonb NOT NULL
)`;

// Recompute recent complete windows for late uploads. Never rewrite a window
// that may already have lost part of its input to the 14-day purge.
export async function rollup(pool, now = new Date()) {
  const midnight = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
  for (let days = 5; days >= 0; days--) {
    const cutoff = new Date(midnight - days * 86400000);
    await pool.query(`
      INSERT INTO reactivation_daily (cutoff, access_counts, notification_counts)
      SELECT ($1::timestamptz AT TIME ZONE 'UTC')::date,
        COALESCE((SELECT jsonb_agg(a) FROM (${access}) a), '[]'),
        COALESCE((SELECT jsonb_agg(n) FROM (${notifications}) n), '[]')
      ON CONFLICT (cutoff) DO UPDATE SET access_counts = excluded.access_counts,
        notification_counts = excluded.notification_counts`, [cutoff]);
  }
}

function signIn(res, client) {
  const nonce = randomBytes(18).toString('base64');
  res.writeHead(200, {
    'Content-Type': 'text/html; charset=utf-8',
    'Cross-Origin-Opener-Policy': 'same-origin-allow-popups',
    'Content-Security-Policy': `default-src 'none'; script-src 'nonce-${nonce}' https://accounts.google.com/gsi/client; frame-src https://accounts.google.com/gsi/; connect-src 'self' https://accounts.google.com/gsi/; style-src 'unsafe-inline' https://accounts.google.com/gsi/style; frame-ancestors 'none'; base-uri 'none'`,
  });
  res.end(`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Sign in · Pistio Analytics</title><style>
  body{margin:0;min-height:100svh;display:grid;place-items:center;background:#091628;color:#f6f9ff;font:16px/1.5 system-ui}
  main{padding:24px}strong{color:#bbfa68;letter-spacing:.15em}h1{letter-spacing:-.04em;margin:8px 0 24px}
  p{color:#b3c5da;max-width:32ch}</style>
  <main><strong>PISTIO / ANALYTICS</strong><h1>Skier reactivation</h1>
  <div id="g_id_onload" data-client_id="${client}" data-callback="signIn" data-auto_prompt="false"></div>
  <div class="g_id_signin" data-shape="pill" data-size="large"></div><p role="status"></p></main>
  <script nonce="${nonce}">
  async function signIn({credential}) {
    const status = document.querySelector('[role=status]');
    status.textContent = 'Signing in…';
    try {
      const result = await fetch(location.pathname, {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({credential})});
      if (result.ok) { location.reload(); return; }
      if (result.status === 403) { status.textContent = 'This account does not have dashboard access.'; return; }
    } catch {}
    status.textContent = 'Sign-in failed. Please try again.';
  }
  </script><script src="https://accounts.google.com/gsi/client" async></script></html>`);
}

export async function dashboard(req, res, q, { email, client, verify, readJson }) {
  res.setHeader('Cache-Control', 'no-store');
  if (!email) { res.writeHead(404); res.end(); return; }
  const login = req.method === 'POST';
  if (login && req.headers.origin !== 'https://pistioapp.com') {
    res.writeHead(403); res.end(); return;
  }
  // Recheck Google's signed ID token on every request. No Pistio account or session is created.
  const token = login ? (await readJson(req, 8192))?.credential
    : req.headers.cookie?.match(/(?:^|; *)__Secure-pistioAnalytics=([^;]+)/)?.[1];
  if (!token && !login) return signIn(res, client);
  const user = typeof token === 'string' && token ? await verify(token, 'google').catch(() => null) : null;
  if (!user || !user.emailVerified || user.audience !== client || user.email?.toLowerCase() !== email.toLowerCase()) {
    if (!login) return signIn(res, client);
    res.writeHead(user ? 403 : 401); res.end(); return;
  }
  if (login) {
    res.writeHead(204, { 'Set-Cookie': `__Secure-pistioAnalytics=${token}; Path=/api/admin/reactivation; Max-Age=3600; Secure; HttpOnly; SameSite=Strict` });
    res.end(); return;
  }
  const { rows } = await q(`SELECT to_char(cutoff, 'YYYY-MM-DD') AS day, access_counts, notification_counts
    FROM reactivation_daily ORDER BY cutoff DESC LIMIT 90`);
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8',
    'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'" });
  res.end(render(rows));
}

const platform = p => p === 'ios' ? 'iOS' : 'Android';
const kinds = { welcome: 'Welcome', start: 'Start reminder', friends: 'Friends here' };
const rate = (n, d) => d ? `${n} <small>${(100*n/d).toFixed(1)}%</small>` : '—';
const table = (labels, rows) => rows.length ? `<div><table><thead><tr>
  ${labels.map(l => `<th>${l}</th>`).join('')}</tr></thead><tbody>
  ${rows.map(row => `<tr>${row.map(v => `<td>${v}</td>`).join('')}</tr>`).join('')}
  </tbody></table></div>` : '<p>No observations in this window.</p>';

function dayReport({ day, access_counts: access, notification_counts: notices }, i) {
  return `<details ${i ? '' : 'open'}><summary>Week ending before ${day} UTC</summary>
  <h2>Background location</h2>
  ${table(['Platform','Active','Known','Granted','Not granted','Unknown','Monitoring on','Off','Granted but off'],
    access.map(a => [platform(a.platform), a.active_users, ...[a.known_users, a.granted_users, a.not_granted_users,
      a.unknown_users, a.monitoring_enabled, a.monitoring_disabled, a.granted_but_disabled].map(n => rate(n, a.active_users))]))}
  <h2>Preferences and notification access</h2>
  <p>Coverage uses all active accounts. Other percentages use only accounts with an explicit settings snapshot.</p>
  ${table(['Platform','Coverage','Auto-start','Reminders','Arrival','Authorized','Provisional','Off','Unknown'],
    access.map(a => [platform(a.platform),rate(a.snapshots,a.active_users), ...[a.auto_start,a.reminders,a.arrival,
      a.notifications_granted,a.notifications_provisional,a.notifications_off,
      a.snapshots-a.notifications_granted-a.notifications_provisional-a.notifications_off].map(n => rate(n,a.snapshots))]))}
  <h2>Notification follow-up</h2>
  <p>Seven days ending 24 hours earlier. Each scheduled notice gets 24 hours of follow-up on the same account and device.
  The last column uses opens as its denominator. Other rates use schedules.</p>
  ${table(['Platform','Notice','Accounts','Scheduled','Interacted','Declined','Opened','Day started','Started after open'],
    notices.map(n => [platform(n.platform),kinds[n.kind],n.accounts,n.scheduled,
      ...[n.interacted,n.declined,n.opened,n.started].map(v => rate(v,n.scheduled)),rate(n.after_open,n.opened)]))}
  </details>`;
}

export function render(rows) {
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Reactivation · Pistio</title><style>
  *{box-sizing:border-box}body{margin:auto;max-width:1220px;padding:4vw 3vw;background:#091628;color:#f6f9ff;font:16px/1.5 system-ui}
  header,small{color:#bbfa68}header{font-weight:800;letter-spacing:.15em}h1{font-size:clamp(32px,5vw,56px);letter-spacing:-.04em;margin:.2em 0}
  h2{font-size:19px;margin:26px 0 6px}p{color:#b3c5da;max-width:85ch;margin:6px 0 14px}
  details{border-top:1px solid #334661;padding:16px 0}summary{cursor:pointer;font-weight:bold;color:#87d9ff}
  div{overflow:auto}table{width:100%;border-collapse:collapse;font-variant-numeric:tabular-nums;background:#12243c}
  th,td{padding:12px;text-align:right;white-space:nowrap;border-bottom:1px solid #30445e}th:first-child,td:first-child{text-align:left}
  th{font-size:13px;color:#b3c5da}small{display:block}footer{margin-top:24px}</style>
  <header>PISTIO / ANALYTICS</header><h1>Skier reactivation</h1>
  <p>Active accounts uploaded at least one signed-in screen view in seven days. Each account counts once per platform.
  Older app versions provide partial evidence. Missing observations stay unknown.</p>
  ${rows.length ? rows.map(dayReport).join('') : '<p>Waiting for the first daily report.</p>'}
  <footer><p>Scheduling does not confirm delivery or reading. Opens include the Start action. A new recording can follow multiple notices
  or start automatically. These counts measure sequence, not causation. The latest six windows can change as devices sync.</p></footer></html>`;
}
