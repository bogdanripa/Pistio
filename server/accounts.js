// Accounts: signing in (Google, Apple, the store reviewer, test accounts), my name and photo, deleting it all.

import crypto from 'node:crypto';
import { emailHash } from './friendrequests.js';
import { HttpError, RAW, clientIp, now, readJson, sha256, str } from './http.js';
import { REVIEW_USER, reviewConfig, reviewCredentialsMatch, seedReviewFriends } from './review.js';
import { forgetTelemetry } from './telemetry.js';
import { testConfig, testKeyMatches, testUser } from './testaccounts.js';

/** A user's picture: their uploaded photo (served here) wins over the one from Google. */
export const PIC = (u) => `CASE WHEN ${u}.photo_version IS NOT NULL THEN '/api/photos/' || ${u}.id || '?v=' || ${u}.photo_version ELSE ${u}.picture END`;
/** The name of an account that never gave one. */
export const NO_NAME = 'Skier';
const MAX_PHOTO = 400 * 1024;

export function userRoutes({ q, env, verify, apple, reviewLimit, testLimit, backup, groups, foundSlopes, onSignup = () => {} }) {
  /** The account row for whoever signed in (Google or Apple), made on first sign-in: in the app, or on an invite page. */
  async function saveUser(who, sentName, { web = false } = {}) {
    const name = sentName || who.name;
    const saved = await q(
      `INSERT INTO users (id, name, picture, email_hash) VALUES ($1, $2, $3, $4)
       ON CONFLICT (id) DO UPDATE SET name = CASE WHEN users.name = '${NO_NAME}' THEN EXCLUDED.name ELSE users.name END,
                                      picture = COALESCE(EXCLUDED.picture, users.picture),
                                      email_hash = COALESCE(EXCLUDED.email_hash, users.email_hash), updated_at = now()
       RETURNING name, xmax <> 0 AS existed`,
      [who.id, name, who.picture, emailHash(who.email, env.EMAIL_HASH_SALT || '')]);
    if (!saved.rows[0].existed) onSignup(who.id, { web });
    return saved;
  }

  /**
   * Creates or updates the user and opens a session. A new account takes the name the app sent, else the token's.
   * An account that exists keeps the name friends know: only PUT /api/me changes it. `known` tells the app so, and
   * it doesn't ask for the name again.
   */
  async function startSession(who, sentName) {
    const saved = await saveUser(who, sentName);
    const token = crypto.randomBytes(32).toString('base64url');
    await q('INSERT INTO sessions (token_hash, user_id) VALUES ($1, $2)', [sha256(token), who.id]);
    const me = await q(`SELECT ${PIC('users')} AS picture FROM users WHERE id = $1`, [who.id]);
    const u = saved.rows[0];
    return { token, user: { id: who.id, name: u.name, known: (u.existed && u.name !== NO_NAME) || undefined, picture: me.rows[0]?.picture || undefined } };
  }

  const routes = {
    /**
     * Google ID token or Apple identity token in ({ idToken, provider?: 'apple' }), a long-lived
     * Pistio session out (those tokens expire within minutes to an hour).
     */
    'POST /api/session': async (req) => {
      const body = await readJson(req);
      const idToken = str(body.idToken, 4096);
      if (!idToken) throw new HttpError(400, 'no_id_token');
      const provider = body.provider === 'apple' ? 'apple' : 'google';
      return startSession(await verify(idToken, provider), str(body.name, 80));
    },

    /**
     * Sign in with Apple: { identityToken, authorizationCode?, fullName?, email? } -> same answer as
     * /api/session. Apple sends the name only on the very first sign-in, so the app passes it then.
     */
    'POST /api/auth/apple': async (req) => {
      const body = await readJson(req);
      const idToken = str(body.identityToken, 4096);
      if (!idToken) throw new HttpError(400, 'no_id_token');
      const who = await verify(idToken, 'apple');
      const fullName = str(body.fullName, 80);
      const session = await startSession(who, fullName ? fullName.split(/\s+/)[0] : null);
      const code = str(body.authorizationCode, 2048);
      if (code) {
        const refresh = await apple.refreshToken(code);
        if (refresh) await q('UPDATE users SET apple_refresh_token = $2 WHERE id = $1', [who.id, refresh]);
      }
      return session;
    },

    /**
     * Store reviewer sign-in: { email, password } -> same answer as /api/session, for the fixed user
     * review:play. Exactly one account, from PISTIO_REVIEW_EMAIL / PISTIO_REVIEW_PASSWORD; 404 when
     * either is unset. Each sign-in also refreshes two demo friends at Madonna di Campiglio.
     */
    'POST /api/auth/review': async (req) => {
      const cfg = reviewConfig(env);
      if (!cfg) throw new HttpError(404, 'not_found');
      const ip = clientIp(req);
      if (!reviewLimit(ip)) {
        console.log('review sign-in: rate limited', JSON.stringify({ ip }));
        throw new HttpError(429, 'too_many_requests');
      }
      const body = await readJson(req, 4096);
      const email = typeof body.email === 'string' ? body.email.slice(0, 254) : '';
      const ok = reviewCredentialsMatch(cfg, email, typeof body.password === 'string' ? body.password.slice(0, 256) : '');
      console.log('review sign-in:', ok ? 'ok' : 'failed', JSON.stringify({ ip, email: email.trim().toLowerCase() }));
      if (!ok) throw new HttpError(401, 'bad_credentials');
      const session = await startSession(REVIEW_USER, REVIEW_USER.name);
      await seedReviewFriends(q, now());
      return session;
    },

    /**
     * Test accounts for the build Mac (testaccounts.js): { key, slot } -> same answer as /api/session, for
     * `google:pistio-test-<slot>`. 404 unless PISTIO_TEST_KEY is set; only debug app builds call it.
     */
    'POST /api/auth/test': async (req) => {
      const cfg = testConfig(env);
      if (!cfg) throw new HttpError(404, 'not_found');
      const ip = clientIp(req);
      if (!testLimit(ip)) {
        console.log('test sign-in: rate limited', JSON.stringify({ ip }));
        throw new HttpError(429, 'too_many_requests');
      }
      const body = await readJson(req, 4096);
      const ok = testKeyMatches(cfg, typeof body.key === 'string' ? body.key : '');
      const who = testUser(body.slot);
      console.log('test sign-in:', ok && who ? 'ok' : 'failed', JSON.stringify({ ip, slot: who ? body.slot : null }));
      if (!ok) throw new HttpError(401, 'bad_key');
      if (!who) throw new HttpError(400, 'bad_slot');
      return startSession(who, who.name);
    },

    /** The name friends see (the app lets people pick their own). */
    'PUT /api/me': async (req, me) => {
      const body = await readJson(req);
      const name = str(body.name, 80);
      if (!name) throw new HttpError(400, 'no_name');
      await q('UPDATE users SET name = $2, updated_at = now() WHERE id = $1', [me, name]);
      return { ok: true };
    },

    /** Me as friends see me: { id, name, picture? } (picture: an https URL or a /api/photos path). */
    'GET /api/me': async (_req, me) => {
      const r = await q(`SELECT id, name, ${PIC('users')} AS picture, photo_version FROM users WHERE id = $1`, [me]);
      const u = r.rows[0];
      return { id: u.id, name: u.name, picture: u.picture || undefined, customPhoto: u.photo_version !== null };
    },

    /** My own photo instead of Google's: { image: base64 JPEG/PNG, ≤400 KB }. -> { picture } */
    'PUT /api/me/photo': async (req, me) => {
      const b = await readJson(req, MAX_PHOTO * 1.4 + 1024);
      const bytes = typeof b.image === 'string' ? Buffer.from(b.image, 'base64') : null;
      if (!bytes || bytes.length < 100 || bytes.length > MAX_PHOTO) throw new HttpError(400, 'bad_image');
      const type = bytes[0] === 0xff && bytes[1] === 0xd8 ? 'image/jpeg'
        : bytes[0] === 0x89 && bytes[1] === 0x50 ? 'image/png' : null;
      if (!type) throw new HttpError(400, 'bad_image');
      const r = await q(
        `UPDATE users SET photo = $2, photo_type = $3, photo_version = $4, updated_at = now() WHERE id = $1
         RETURNING ${PIC('users')} AS picture`, [me, bytes, type, Date.now()]);
      return { picture: r.rows[0].picture };
    },

    /** Back to the Google photo (or none). */
    'DELETE /api/me/photo': async (_req, me) => {
      const r = await q(
        `UPDATE users SET photo = NULL, photo_type = NULL, photo_version = NULL, updated_at = now() WHERE id = $1
         RETURNING picture`, [me]);
      return { picture: r.rows[0]?.picture || undefined };
    },

    /** An uploaded photo (open: friends' apps load it as an image; the URL changes with each upload). */
    'GET /api/photos/:id': async (_req, _me, params, res) => {
      const r = await q('SELECT photo, photo_type FROM users WHERE id = $1 AND photo IS NOT NULL', [params.id]);
      if (!r.rowCount) throw new HttpError(404, 'no_photo');
      res.writeHead(200, { 'content-type': r.rows[0].photo_type, 'cache-control': 'public, max-age=31536000, immutable',
        'content-length': r.rows[0].photo.length });
      res.end(r.rows[0].photo);
      return RAW;
    },

    /** Removes the account and everything tied to it (friendships, groups, location, invites, logs, lift waits, backed-up ski days). */
    'DELETE /api/me': async (_req, me) => {
      await backup.forget(me);
      await groups.forget(me);
      await forgetTelemetry(q, me);
      await foundSlopes.forget(me);
      await q('UPDATE webcams SET added_by = NULL WHERE added_by = $1', [me]);
      const u = await q('DELETE FROM users WHERE id = $1 RETURNING apple_refresh_token', [me]);
      const refresh = u.rows[0]?.apple_refresh_token;
      if (refresh) await apple.revoke(refresh);
      await q('DELETE FROM ski_groups g WHERE NOT EXISTS (SELECT 1 FROM group_members m WHERE m.group_id = g.id)');
      // After answering: hundreds of days take a while. What fails is tried again daily.
      setImmediate(() => backup.purge().catch((e) => console.error('backup purge', e.message)));
      return { ok: true };
    },
  };

  return { routes, saveUser };
}
