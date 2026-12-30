// What the website asks for: visits counted, the Android download, beta requests.

import { HttpError, RAW, clientIp, readJson, sha256, str } from './http.js';
import { validEmail } from './testflight.js';

export function siteRoutes({ q, latestApk, notifyTestflight, visits, visitLimit, testflightLimit }) {
  const routes = {
    /** Someone is on a page of the website: { did, page, from }, see site/visit.js. Never an error: nobody waits for it. Answers when to say "here" again. */
    'POST /api/visit': async (req) => {
      if (!visits.room()) return { every: 300 };
      const ip = clientIp(req), told = await readJson(req, 1024).catch(() => null);
      if (told && typeof told === 'object' && visitLimit(ip, 1)) visits.count(ip, str(req.headers['user-agent'], 300), told, str(req.headers['cf-ipcountry'], 2)?.toUpperCase());
      return { every: visits.every };
    },

    /** Always the newest Android build: a redirect to the APK on the newest published GitHub release. */
    'GET /download/pistio.apk': async (_req, _me, _p, res) => {
      const apk = await latestApk().catch(() => null);
      if (!apk) throw new HttpError(503, 'no_apk');
      res.writeHead(302, { location: apk.url, 'cache-control': 'no-store' });
      res.end();
      return RAW;
    },

    /** What the download button offers: { available, version?, size?, playTest }. */
    'GET /api/android/latest': async () => {
      const apk = await latestApk().catch(() => null);
      // PLAY_TEST_OPEN=1 (Pironman env) shows the Google Play test sign-up on the site. Off until testers
      // can actually install from the closed track; until then Android visitors get the APK only.
      const playTest = process.env.PLAY_TEST_OPEN === '1';
      return apk
        ? { available: true, version: apk.version, size: apk.size, url: '/download/pistio.apk', playTest }
        : { available: false, playTest };
    },

    /**
     * Beta request from the website: { email, name?, platform: 'ios' | 'android' (default ios), website (honeypot, must stay empty), t (ms the
     * form was open) }. Stored, then Bogdan is told so he can add them to TestFlight. Bots get a quiet
     * "ok" so they learn nothing.
     */
    'POST /api/testflight': async (req) => {
      const body = await readJson(req, 4096);
      const ip = clientIp(req);
      if (!testflightLimit(ip)) throw new HttpError(429, 'too_many_requests');
      if (str(body.website) || (typeof body.t === 'number' && body.t < 1500)) return { ok: true };
      const email = str(body.email, 254)?.toLowerCase();
      if (!validEmail(email)) throw new HttpError(400, 'bad_email');
      const name = str(body.name, 80);
      const platform = body.platform === 'android' ? 'android' : 'ios';
      const dup = await q(
        `SELECT 1 FROM testflight_requests
          WHERE lower(email) = $1 AND platform = $2 AND created_at > now() - interval '1 day' LIMIT 1`, [email, platform]);
      const r = await q(
        `INSERT INTO testflight_requests (email, name, ip_hash, user_agent, platform) VALUES ($1, $2, $3, $4, $5)
         RETURNING id, created_at`,
        [email, name, sha256(`testflight:${ip}`), str(req.headers['user-agent'], 300), platform]);
      if (!dup.rowCount) {
        const { id, created_at: createdAt } = r.rows[0];
        // After answering: the visitor shouldn't wait on SMTP.
        setImmediate(() => notifyTestflight({ email, name, platform, createdAt })
          .then((warn) => q('UPDATE testflight_requests SET notified_at = now(), notify_error = $2 WHERE id = $1', [id, warn]))
          .catch((e) => {
            console.error('testflight notify failed:', e.message);
            return q('UPDATE testflight_requests SET notify_error = $2 WHERE id = $1', [id, String(e.message).slice(0, 500)]);
          })
          .catch(() => {}));
      }
      return { ok: true };
    },
  };

  return { routes };
}
