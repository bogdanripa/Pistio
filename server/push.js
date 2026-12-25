// Push notifications to phones: APNs (iPhone) and Firebase Cloud Messaging (Android).
//
// Each side is off until its credentials are set in the server's environment (never in the repo):
//   APNS_KEY_ID, APNS_PRIVATE_KEY (or APNS_KEY_P8_B64: base64 of the .p8)   an APNs auth key (.p8, "Apple Push Notifications service" enabled in
//                                   the Apple Developer portal); the .p8 contents, newlines may be \n
//   FCM_SERVICE_ACCOUNT or FCM_SERVICE_ACCOUNT_B64   the Firebase service account (JSON or base64 JSON)
//   APNS_TEAM_ID                    defaults to Y6SUP9Q5H2
//   APNS_TOPIC                      defaults to app.pistio.ios
//   FCM_SERVICE_ACCOUNT             a Firebase service account JSON (the whole file as one string, or base64)
// Without them send() does nothing and says so once; the apps still see every request in-app.
//
// Phones register their token with PUT /api/push-token. Tokens a service reports as gone are deleted.
// Store-review accounts (review:…) never get a real push.

import http2 from 'node:http2';
import { SignJWT, importPKCS8 } from 'jose';

export const PUSH_SCHEMA = `
CREATE TABLE IF NOT EXISTS push_tokens (
  token text PRIMARY KEY,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  platform text NOT NULL,
  env text,
  lang text,
  updated_at double precision NOT NULL
);
CREATE INDEX IF NOT EXISTS push_tokens_user ON push_tokens(user_id);
`;

const pem = (s) => String(s || '').replace(/\\n/g, '\n');

/** The service account from FCM_SERVICE_ACCOUNT (JSON or base64 JSON), or null. */
export function fcmAccount(raw) {
  if (!raw) return null;
  for (const text of [raw, () => Buffer.from(raw, 'base64').toString('utf8')]) {
    try {
      const j = JSON.parse(typeof text === 'function' ? text() : text);
      if (j.client_email && j.private_key && j.project_id) return j;
    } catch { /* next */ }
  }
  return null;
}

export function pushConfig(env = process.env) {
  // The .p8 either as PEM text (APNS_PRIVATE_KEY, "\n" escapes allowed) or base64 of the whole file (APNS_KEY_P8_B64).
  const apnsKey = env.APNS_PRIVATE_KEY || (env.APNS_KEY_P8_B64 ? Buffer.from(env.APNS_KEY_P8_B64, 'base64').toString('utf8') : '');
  const apns = env.APNS_KEY_ID && apnsKey
    ? { keyId: env.APNS_KEY_ID, key: pem(apnsKey), teamId: env.APNS_TEAM_ID || 'Y6SUP9Q5H2', topic: env.APNS_TOPIC || 'app.pistio.ios' }
    : null;
  const fcm = fcmAccount(env.FCM_SERVICE_ACCOUNT || env.FCM_SERVICE_ACCOUNT_B64);
  return { apns, fcm };
}

/** One APNs request over HTTP/2: resolves { status, body }. */
function apnsHttp2(host, path, headers, body) {
  return new Promise((resolve, reject) => {
    const session = http2.connect(`https://${host}`);
    session.on('error', reject);
    const req = session.request({ ':method': 'POST', ':path': path, ...headers });
    req.setTimeout(10000, () => { req.close(); session.close(); reject(new Error('apns timeout')); });
    let status = 0; let data = '';
    req.on('response', (h) => { status = h[':status']; });
    req.on('data', (c) => { data += c; });
    req.on('end', () => { session.close(); resolve({ status, body: data }); });
    req.on('error', (e) => { session.close(); reject(e); });
    req.end(body);
  });
}

/**
 * send(tokens, { title, body, data, quiet?, silent?, wake?, ttlS?, badge? }) where tokens are rows { token, platform, env }.
 * [wake]: the app runs for a moment when it arrives (only on phones whose app has something to do then: `receipts`). Resolves
 * { sent, gone: [token…], skipped, failed } and never throws. [apnsRequest] and [fetchImpl] are for tests.
 */
export function createPush({ env = process.env, fetchImpl = fetch, apnsRequest = apnsHttp2, log = console } = {}) {
  const cfg = pushConfig(env);
  let apnsJwt = null; let apnsJwtAt = 0;
  let fcmToken = null; let fcmTokenUntil = 0;
  const warned = new Set();
  const warnOnce = (k, msg) => { if (!warned.has(k)) { warned.add(k); log.log(msg); } };

  async function apnsAuth() {
    const t = Date.now();
    if (apnsJwt && t - apnsJwtAt < 40 * 60 * 1000) return apnsJwt;
    const key = await importPKCS8(cfg.apns.key, 'ES256');
    apnsJwt = await new SignJWT({}).setProtectedHeader({ alg: 'ES256', kid: cfg.apns.keyId })
      .setIssuer(cfg.apns.teamId).setIssuedAt().sign(key);
    apnsJwtAt = t;
    return apnsJwt;
  }

  async function fcmAuth() {
    if (fcmToken && Date.now() < fcmTokenUntil) return fcmToken;
    const key = await importPKCS8(pem(cfg.fcm.private_key), 'RS256');
    const assertion = await new SignJWT({ scope: 'https://www.googleapis.com/auth/firebase.messaging' })
      .setProtectedHeader({ alg: 'RS256', typ: 'JWT' })
      .setIssuer(cfg.fcm.client_email).setAudience('https://oauth2.googleapis.com/token')
      .setIssuedAt().setExpirationTime('1h').sign(key);
    const r = await fetchImpl('https://oauth2.googleapis.com/token', {
      method: 'POST',
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion }),
    });
    if (!r.ok) throw new Error(`fcm auth ${r.status}`);
    const j = await r.json();
    fcmToken = j.access_token;
    fcmTokenUntil = Date.now() + Math.max(60, (j.expires_in || 3600) - 300) * 1000;
    return fcmToken;
  }

  async function toApple(t, msg) {
    const host = t.env === 'sandbox' ? 'api.sandbox.push.apple.com' : 'api.push.apple.com';
    // Silent: no alert, the app wakes in the background and decides itself whether to show title/body
    // (fresh snow: only when the phone is near enough). Otherwise a normal alert.
    const payload = JSON.stringify(msg.silent
      ? { aps: { 'content-available': 1 }, ...(msg.data || {}), title: msg.title, body: msg.body, silent: '1' }
      : {
        // Quiet (no sound, straight to the list) while they're on a run or a lift: not chatty while skiing.
        aps: { alert: { title: msg.title, body: msg.body }, 'thread-id': msg.data?.kind || 'pistio',
          // A message: the app says it's here (receipts.js). Android's always runs.
          ...(t.receipts && msg.wake ? { 'content-available': 1 } : {}),
          // The icon's number, only where the app can clear it (groupchat.js).
          ...(t.chat && Number.isInteger(msg.badge) ? { badge: msg.badge } : {}),
          ...(msg.quiet ? { 'interruption-level': 'passive' } : { sound: 'default' }) },
        ...(msg.data || {}),
      });
    const r = await apnsRequest(host, `/3/device/${t.token}`, {
      authorization: `bearer ${await apnsAuth()}`, 'apns-topic': cfg.apns.topic,
      'apns-push-type': msg.silent ? 'background' : 'alert', 'apns-priority': msg.silent ? '5' : '10',
      'content-type': 'application/json',
      // Not delivered by then (phone off, no signal): dropped, instead of arriving stale.
      ...(msg.ttlS ? { 'apns-expiration': String(Math.floor(Date.now() / 1000) + msg.ttlS) } : {}),
    }, payload);
    if (r.status === 200) return 'sent';
    let reason = ''; try { reason = JSON.parse(r.body).reason || ''; } catch { /* none */ }
    if (r.status === 410 || reason === 'BadDeviceToken' || reason === 'Unregistered') return 'gone';
    log.log('push: apns', r.status, reason);
    return 'failed';
  }

  async function toAndroid(t, msg) {
    // Data only: the app builds the notification itself, in its own words, and keeps it quiet while recording.
    const data = Object.fromEntries(Object.entries({ ...(msg.data || {}), title: msg.title, body: msg.body, quiet: msg.quiet ? '1' : '0',
      ...(msg.silent ? { silent: '1' } : {}) })
      .map(([k, v]) => [k, String(v)]));
    const r = await fetchImpl(`https://fcm.googleapis.com/v1/projects/${cfg.fcm.project_id}/messages:send`, {
      method: 'POST',
      headers: { authorization: `Bearer ${await fcmAuth()}`, 'content-type': 'application/json' },
      body: JSON.stringify({ message: {
        token: t.token,
        data,
        // A silent check (fresh snow) needn't wake the phone right away.
        android: { priority: msg.silent ? 'normal' : 'high', ...(msg.ttlS ? { ttl: `${msg.ttlS}s` } : {}) },
      } }),
    });
    if (r.ok) return 'sent';
    const text = await r.text().catch(() => '');
    if (r.status === 404 || /UNREGISTERED|registration-token-not-registered/.test(text)) return 'gone';
    log.log('push: fcm', r.status, text.slice(0, 200));
    return 'failed';
  }

  async function send(tokens, msg) {
    const out = { sent: 0, gone: [], skipped: 0, failed: 0 };
    for (const t of tokens || []) {
      const apple = t.platform === 'ios';
      if (apple && !cfg.apns) { out.skipped++; warnOnce('apns', 'push: APNs not configured (APNS_KEY_ID / APNS_PRIVATE_KEY or APNS_KEY_P8_B64); skipping'); continue; }
      if (!apple && !cfg.fcm) { out.skipped++; warnOnce('fcm', 'push: FCM not configured (FCM_SERVICE_ACCOUNT); skipping'); continue; }
      try {
        const r = apple ? await toApple(t, msg) : await toAndroid(t, msg);
        if (r === 'sent') out.sent++;
        else if (r === 'gone') out.gone.push(t.token);
        else out.failed++;
      } catch (e) {
        out.failed++;
        log.log('push: failed', apple ? 'apns' : 'fcm', e.message);
      }
    }
    return out;
  }

  return { send, enabled: { apns: !!cfg.apns, fcm: !!cfg.fcm } };
}

/**
 * One notice to someone's phones, each in its own language: [message] gives it for a language. A phone Apple or Google
 * says is gone is forgotten. Returns [send]'s counts for all of them together.
 */
export async function sendEach(q, push, phones, message) {
  const all = { sent: 0, gone: [], skipped: 0, failed: 0 };
  for (const lang of new Set(phones.map((x) => x.lang || 'en'))) {
    const out = await push.send(phones.filter((x) => (x.lang || 'en') === lang), message(lang));
    all.sent += out.sent || 0; all.skipped += out.skipped || 0; all.failed += out.failed || 0;
    all.gone.push(...(out.gone || []));
  }
  if (all.gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [all.gone]);
  return all;
}

/**
 * One log line for a message's pushes: how many phones it was for, and how many Apple and Google took ("sent" is what
 * they accepted, not what a phone showed); [quiet] is whether, or on how many, it was silent because they ski. No people, no words. 0 phones: nobody to reach, or they turned messages off.
 */
export function logPushes(log, what, phones, outs, quiet) {
  const sum = (f) => outs.reduce((n, o) => n + (f(o) || 0), 0);
  log.log(`push: ${what}`, JSON.stringify({ phones, sent: sum((o) => o.sent), gone: sum((o) => o.gone?.length), failed: sum((o) => o.failed), skipped: sum((o) => o.skipped), quiet }));
}
