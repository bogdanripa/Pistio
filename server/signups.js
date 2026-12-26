// A WhatsApp message to Bogdan for each new account (he asked on 2026-12-25), from Gepetel's number through his WhatsApp
// gateway, which speaks Meta's Cloud API. Off unless WA_GATEWAY_TOKEN (Gepetel's key; Bogdan's choice) and
// SIGNUP_WHATSAPP_TO (his number, digits only) are set. That key can write to anyone as Gepetel: use it for nothing else.
//
// Signing up never waits for it or fails because of it. The message says who it is (Bogdan asked, 2026-12-25; privacy.html
// says so) and how many skiers there are. In the app people pick their name on the first screen after signing in, seconds
// after the account is made, and Apple often gives none: so it waits a little for that name.
//
// The store reviewers' login and our test accounts don't count. Store robots do: on their first day they look like anyone
// else (account_kinds, overview.js).

import { NO_NAME } from './accounts.js';
import { isSandbox } from './testaccounts.js';

const GATEWAY = 'https://wa-gateway-coolify.bogdanripa.com/api';

/** Waits before each new try, when the gateway is restarting or can't be reached. */
const RETRY_MS = [30_000, 5 * 60_000];
/** How often to look for the name they pick, how long when we have one from Google already, and how long when we have none. */
const NAME_WAIT = { every: 5_000, named: 60_000, unnamed: 180_000 };

const wait = (ms) => new Promise((done) => setTimeout(done, ms).unref());

export function signupNotice({ q, env, fetchImpl = fetch, retryMs = RETRY_MS, nameWait = NAME_WAIT, log = console }) {
  const to = env.SIGNUP_WHATSAPP_TO, token = env.WA_GATEWAY_TOKEN;

  async function post(text) {
    const r = await fetchImpl(`${env.WA_GATEWAY_URL || GATEWAY}/gepetel/messages`, {
      method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${token}` },
      body: JSON.stringify({ messaging_product: 'whatsapp', recipient_type: 'individual', to, type: 'text', text: { body: text } }),
      signal: AbortSignal.timeout(30_000),
    });
    if (!r.ok) throw new Error(`status ${r.status}`);
  }

  /** The name friends see, once they picked it or the wait is over. Null: none. On an invite page nobody picks one. */
  async function nameOf(id, web) {
    for (let waited = 0; ; waited += nameWait.every) {
      const u = (await q('SELECT name, updated_at > created_at AS picked FROM users WHERE id = $1', [id])).rows[0];
      const name = u && u.name !== NO_NAME ? u.name.replace(/\s+/g, ' ').trim() : null;
      if (!u || web || (name && u.picked) || waited >= (name ? nameWait.named : nameWait.unnamed)) return name || null;
      await wait(nameWait.every);
    }
  }

  async function tell(id, web) {
    const name = await nameOf(id, web);
    const n = (await q(`SELECT count(*)::int AS n FROM account_kinds WHERE kind = 'skier'`)).rows[0].n;
    const how = `${id.startsWith('apple:') ? 'Apple' : 'Google'}, ${web ? 'on an invite page' : 'in the app'}`;
    const text = `🎿 New Pistio account${name ? `: ${name}` : ', no name yet'} (${how}).\n${n === 1 ? '1 skier' : `${n} skiers`} so far.`;
    for (let i = 0; ; i++) {
      try { return await post(text); } catch (e) {
        if (i >= retryMs.length) throw e;
        await wait(retryMs[i]);
      }
    }
  }

  /** Call it once per account, when it is made. Returns at once. */
  return (id, { web = false } = {}) => {
    if (!to || !token || isSandbox(id)) return;
    setImmediate(() => tell(id, web).catch((e) => log.error('sign-up notice:', e.message)));
  };
}
