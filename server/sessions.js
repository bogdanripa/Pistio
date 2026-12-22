// Sign-ins: who a phone's token belongs to, when it stops working, and signing out.
//
//   POST /api/session/end { pushToken? }      this phone signs out: its token stops working, and so do its pushes
//   POST /api/session/end { everywhere: true } every phone of mine signs out
//
// A token unused for [IDLE_DAYS] stops working. That is longer than a year on purpose: people ski one week a year, and
// someone who signed in with Apple can't be signed in again quietly.
//
// A phone signed out from another one gets 401 "signed_out" (kept in ended_at), so its app shows the sign-in screen.
// Any other token that doesn't work gets 401 "no_session": the app may then quietly open a new session.
import { TEST_PREFIX, isTestUser } from './testaccounts.js';
export const IDLE_DAYS = 400;
/** The store reviewers' shared account: they sign in with a password each time. */
export const REVIEW_IDLE_DAYS = 30;
/** The build Mac's test accounts (testaccounts.js): they sign in again with the key for each run. */
export const TEST_IDLE_DAYS = 2;

const IDLE = `CASE WHEN user_id LIKE 'review:%' THEN interval '${REVIEW_IDLE_DAYS} days'
  WHEN user_id LIKE '${TEST_PREFIX}%' THEN interval '${TEST_IDLE_DAYS} days' ELSE interval '${IDLE_DAYS} days' END`;

export const SESSIONS_SCHEMA = 'ALTER TABLE sessions ADD COLUMN IF NOT EXISTS ended_at timestamptz;';

/** [testOn]: whether test accounts may sign in now; once the server's key is gone, their sessions stop working too. */
export function createSessions({ q, HttpError, readJson, str, hash, testOn = () => false }) {
  const tokenOf = (req) => {
    const h = req.headers.authorization || '';
    return h.startsWith('Bearer ') ? h.slice(7).trim() : '';
  };

  /** Whose request this is; throws 401 when its token doesn't work (any more). */
  async function auth(req) {
    const token = tokenOf(req);
    if (!token) throw new HttpError(401, 'no_session');
    const r = await q(
      `UPDATE sessions SET last_used = now()
        WHERE token_hash = $1 AND ended_at IS NULL AND last_used > now() - ${IDLE} RETURNING user_id`, [hash(token)]);
    if (r.rowCount && isTestUser(r.rows[0].user_id) && !testOn()) throw new HttpError(401, 'no_session');
    if (r.rowCount) return r.rows[0].user_id;
    const ended = await q('SELECT 1 FROM sessions WHERE token_hash = $1 AND ended_at IS NOT NULL', [hash(token)]);
    throw new HttpError(401, ended.rowCount ? 'signed_out' : 'no_session');
  }

  /** Daily: tokens nobody can use any more, and the push tokens of accounts that aren't signed in anywhere. */
  async function purge() {
    const gone = await q(`DELETE FROM sessions WHERE last_used <= now() - ${IDLE} RETURNING user_id`);
    const users = [...new Set(gone.rows.map((r) => r.user_id))];
    if (users.length) {
      await q(`DELETE FROM push_tokens p WHERE p.user_id = ANY($1)
                 AND NOT EXISTS (SELECT 1 FROM sessions s WHERE s.user_id = p.user_id AND s.ended_at IS NULL)`, [users]);
    }
    return gone.rowCount;
  }

  const routes = {
    'POST /api/session/end': async (req, me) => {
      const b = await readJson(req, 4096);
      const mine = hash(tokenOf(req));
      // Not for the store reviewers: they share one account.
      if (b.everywhere === true && !me.startsWith('review:')) {
        await q('UPDATE sessions SET ended_at = now() WHERE user_id = $1 AND token_hash <> $2 AND ended_at IS NULL', [me, mine]);
        await q('DELETE FROM push_tokens WHERE user_id = $1', [me]);
      } else {
        const push = str(b.pushToken, 4096);
        if (push) await q('DELETE FROM push_tokens WHERE token = $1 AND user_id = $2', [push, me]);
      }
      // Last: when something above failed, the phone still has a working token to ask again with.
      await q('DELETE FROM sessions WHERE token_hash = $1', [mine]);
      return { ok: true };
    },
  };

  return { auth, purge, routes };
}
