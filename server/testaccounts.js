// Test accounts for the build Mac's simulators and emulators, so sign-in features (sign-out, account
// deletion, live location, reports) can be tested without a real Google account or the store
// reviewers' login. Bogdan chose this on 2026-12-22.
//
// Off unless PISTIO_TEST_KEY is set (at least 32 characters); then POST /api/auth/test with
// { key, slot } opens a session for the user `google:pistio-test-<slot>`. Real Google ids are
// numbers, so these can never be a real person's. The key lives only in the server's env and on the
// Mac (~/.pistio), never in this public repo, and debug app builds are the only ones that send it.
//
// Test users are a world of their own, like the store reviewers: their reports, counts and ride
// shares never reach real skiers, they never earn founder badges, and they never email Bogdan.

import crypto from 'node:crypto';

export const TEST_PREFIX = 'google:pistio-test-';
export const MIN_KEY_LENGTH = 32;
const SLOT = /^[a-z0-9]{1,16}$/;

export const isTestUser = (id) => typeof id === 'string' && id.startsWith(TEST_PREFIX);

/** The key, or null when unset or too short (the endpoint then answers 404). */
export function testConfig(env = process.env) {
  const key = typeof env.PISTIO_TEST_KEY === 'string' ? env.PISTIO_TEST_KEY.trim() : '';
  return key.length >= MIN_KEY_LENGTH ? { key } : null;
}

const digest = (s) => crypto.createHash('sha256').update(String(s), 'utf8').digest();

/** Constant-time key check. */
export function testKeyMatches(cfg, key) {
  if (!cfg || typeof key !== 'string' || !key) return false;
  return crypto.timingSafeEqual(digest(key.slice(0, 256)), digest(cfg.key));
}

/** "a", "b", "phone2": lowercase letters and digits, up to 16. Null when not valid. */
export function testUser(slot) {
  if (typeof slot !== 'string' || !SLOT.test(slot)) return null;
  return { id: TEST_PREFIX + slot, name: `Test ${slot.toUpperCase()}` };
}

/** Which world an id belongs to: store reviewers, test accounts and real people never mix. */
export const worldOf = (id) => (typeof id !== 'string' ? 'real'
  : id.startsWith('review:') ? 'review' : isTestUser(id) ? 'test' : 'real');

/** The same, in SQL, for a column of user ids. */
export const worldSql = (col) =>
  `(CASE WHEN ${col} LIKE 'review:%' THEN 'review' WHEN ${col} LIKE '${TEST_PREFIX}%' THEN 'test' ELSE 'real' END)`;

/** Review and test accounts: nobody real sees them, and they never notify the admin. */
export const isSandbox = (id) => worldOf(id) !== 'real';
