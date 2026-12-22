// Beta requests from the website: someone leaves the email of their Apple account (iPhone, TestFlight)
// or Google account (Android, Google Play testing track), we keep it and tell Bogdan so he can add them.
//
// Where the notice goes is server-side configuration only (never in the site):
//   TESTFLIGHT_NOTIFY_TO   address that receives the requests
//   SMTP_URL               e.g. smtps://user:app-password@smtp.gmail.com:465
//   SMTP_FROM              optional From header (defaults to the SMTP user)
// Telegram (TELEGRAM_BOT_TOKEN + TELEGRAM_CHAT_ID, shared on the Pi) gets a copy when set.
// Every request is stored first, so a mail outage loses nothing: notified_at stays null.

import nodemailer from 'nodemailer';

export const TESTFLIGHT_SCHEMA = `
CREATE TABLE IF NOT EXISTS testflight_requests (
  id bigserial PRIMARY KEY,
  email text NOT NULL,
  name text,
  ip_hash text,
  user_agent text,
  created_at timestamptz NOT NULL DEFAULT now(),
  notified_at timestamptz,
  notify_error text
);
CREATE INDEX IF NOT EXISTS testflight_requests_email ON testflight_requests (lower(email));
ALTER TABLE testflight_requests ADD COLUMN IF NOT EXISTS platform text NOT NULL DEFAULT 'ios';
`;

const EMAIL_RE = /^[^\s@<>()",;:]+@[^\s@<>()",;:]+\.[a-z]{2,}$/i;
export const validEmail = (e) => typeof e === 'string' && e.length <= 254 && EMAIL_RE.test(e);

/** Sliding-window limiter, in memory (one container). */
export function createRateLimiter({ max = 5, windowMs = 60 * 60 * 1000, now = Date.now } = {}) {
  const hits = new Map();
  let swept = now();
  return function allow(key) {
    const t = now();
    // Forget keys that went quiet, now and then: going through all of them on every call gets slow.
    if (t - swept > windowMs / 20) {
      swept = t;
      for (const [k, v] of hits) if (!v.some((x) => t - x < windowMs)) hits.delete(k);
    }
    const list = (hits.get(key) || []).filter((x) => t - x < windowMs);
    if (list.length >= max) { hits.set(key, list); return false; }
    list.push(t);
    hits.set(key, list);
    return true;
  };
}

/** At most [max] of something (bytes, say) per key and window: spend(key, amount) is false once it's used up. */
export function createBudget({ max, windowMs = 24 * 3600 * 1000, now = Date.now }) {
  let used = new Map();
  let start = now();
  return function spend(key, amount) {
    const t = now();
    if (t - start >= windowMs) { used = new Map(); start = t; }
    const total = (used.get(key) || 0) + amount;
    if (total > max) return false;
    used.set(key, total);
    return true;
  };
}

/** Sends the notice by email and/or Telegram, whichever is configured. Throws if all configured channels fail. */
export function createNotifier(env = process.env, fetchImpl = fetch) {
  const to = env.TESTFLIGHT_NOTIFY_TO;
  const mailer = env.SMTP_URL ? nodemailer.createTransport(env.SMTP_URL) : null;
  const from = env.SMTP_FROM || (mailer ? `Pistio <${decodeURIComponent(new URL(env.SMTP_URL).username)}>` : null);
  const tg = env.TELEGRAM_BOT_TOKEN && env.TELEGRAM_CHAT_ID;
  const channels = [];
  if (mailer && to) channels.push('email');
  if (tg) channels.push('telegram');

  async function notify(r) {
    const android = r.platform === 'android';
    const lines = [
      `New Pistio ${android ? 'Android (Google Play test)' : 'iOS (TestFlight)'} beta request`,
      '',
      `${android ? 'Google account' : 'Apple ID'} email: ${r.email}`,
      ...(r.name ? [`Name: ${r.name}`] : []),
      `When: ${new Date(r.createdAt).toISOString()}`,
      '',
      android
        ? 'Add them in Play Console > Pistio > Test and release > Testing > the testers list. They get the opt-in link on the website.'
        : 'Add them in App Store Connect > Pistio > TestFlight > the external testers group.',
    ];
    const errors = [];
    let sent = 0;
    if (mailer && to) {
      try {
        await mailer.sendMail({ from, to, replyTo: r.email, subject: `Pistio ${android ? 'Google Play test' : 'TestFlight'} request: ${r.email}`, text: lines.join('\n') });
        sent++;
      } catch (e) { errors.push(`email: ${e.message}`); }
    }
    if (tg) {
      try {
        const res = await fetchImpl(`https://api.telegram.org/bot${env.TELEGRAM_BOT_TOKEN}/sendMessage`, {
          method: 'POST', headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ chat_id: env.TELEGRAM_CHAT_ID, text: lines.join('\n') }),
        });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        sent++;
      } catch (e) { errors.push(`telegram: ${e.message}`); }
    }
    if (!sent) throw new Error(errors.join('; ') || 'no notification channel configured');
    return errors.length ? errors.join('; ') : null;
  }
  notify.channels = channels;
  return notify;
}
