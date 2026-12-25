// Signing in: the ID tokens Google and Apple hand a phone, checked, and Apple's own tokens.

import { SignJWT, createRemoteJWKSet, importPKCS8, jwtVerify } from 'jose';
import { NO_NAME } from './accounts.js';
import { HttpError, str } from './http.js';

export const GOOGLE_WEB_CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
const GOOGLE_CLIENT_IDS = (process.env.GOOGLE_CLIENT_IDS ||
  GOOGLE_WEB_CLIENT + ',' +
  '1034522380993-16ri25kqc8h1uvttphcaq70afpavssfu.apps.googleusercontent.com')
  .split(',').map((s) => s.trim()).filter(Boolean);

// --- Google sign-in -------------------------------------------------------------------------------

const googleKeys = createRemoteJWKSet(new URL('https://www.googleapis.com/oauth2/v3/certs'));

/** Checks a Google ID token and returns who it is. Same id scheme as the apps: "google:<sub>". */
export async function verifyGoogle(idToken) {
  try {
    const { payload } = await jwtVerify(idToken, googleKeys, {
      issuer: ['https://accounts.google.com', 'accounts.google.com'],
      audience: GOOGLE_CLIENT_IDS,
    });
    if (!payload.sub) throw new Error('no sub');
    return {
      id: `google:${payload.sub}`,
      emailVerified: payload.email_verified === true,
      audience: payload.aud,
      name: str(payload.given_name, 80) || str(payload.name, 80) || NO_NAME,
      picture: str(payload.picture, 500),
      // Only to find people by exact email (hashed before it's stored); never kept as text.
      email: payload.email_verified === false ? null : str(payload.email, 254),
    };
  } catch {
    throw new HttpError(401, 'bad_id_token');
  }
}

// --- Sign in with Apple (iOS) -----------------------------------------------------------------------

const APPLE_AUDIENCES = (process.env.APPLE_AUDIENCES || 'app.pistio.ios').split(',').map((x) => x.trim()).filter(Boolean);
const appleKeys = createRemoteJWKSet(new URL('https://appleid.apple.com/auth/keys'));

/** Checks an Apple identity token. Apple sends no name in it (the app passes the one it got once). */
export async function verifyApple(idToken) {
  try {
    const { payload } = await jwtVerify(idToken, appleKeys, { issuer: 'https://appleid.apple.com', audience: APPLE_AUDIENCES });
    if (!payload.sub) throw new Error('no sub');
    // Apple's email may be a private relay address; it's only hashed, for finding friends by exact email.
    return { id: `apple:${payload.sub}`, name: NO_NAME, picture: null, email: str(payload.email, 254) };
  } catch {
    throw new HttpError(401, 'bad_id_token');
  }
}

// Revoking Apple access on account deletion (App Store 5.1.1(v)) needs a Sign in with Apple key:
// APPLE_TEAM_ID, APPLE_KEY_ID and APPLE_PRIVATE_KEY (the .p8 contents). Without them sign-in still
// works; only the revoke step is skipped.
const APPLE_CLIENT_ID = APPLE_AUDIENCES[0];

async function appleClientSecret() {
  const { APPLE_TEAM_ID, APPLE_KEY_ID, APPLE_PRIVATE_KEY } = process.env;
  if (!APPLE_TEAM_ID || !APPLE_KEY_ID || !APPLE_PRIVATE_KEY) return null;
  const key = await importPKCS8(APPLE_PRIVATE_KEY.replace(/\\n/g, '\n'), 'ES256');
  return new SignJWT({})
    .setProtectedHeader({ alg: 'ES256', kid: APPLE_KEY_ID })
    .setIssuer(APPLE_TEAM_ID).setIssuedAt().setExpirationTime('5m')
    .setAudience('https://appleid.apple.com').setSubject(APPLE_CLIENT_ID)
    .sign(key);
}

async function appleForm(path, fields) {
  const secret = await appleClientSecret();
  if (!secret) return null;
  const r = await fetch(`https://appleid.apple.com${path}`, {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ client_id: APPLE_CLIENT_ID, client_secret: secret, ...fields }),
  });
  return r.ok ? r.json().catch(() => ({})) : null;
}

/** The one-time authorization code from the app, traded for a refresh token we can revoke later. */
export async function appleRefreshToken(code) {
  try { return (await appleForm('/auth/token', { code, grant_type: 'authorization_code' }))?.refresh_token || null; } catch { return null; }
}

export async function appleRevoke(refreshToken) {
  try { await appleForm('/auth/revoke', { token: refreshToken, token_type_hint: 'refresh_token' }); } catch { /* best effort */ }
}

/** { provider: 'google' | 'apple', idToken } */
export const verifyAny = (idToken, provider) => (provider === 'apple' ? verifyApple(idToken) : verifyGoogle(idToken));
