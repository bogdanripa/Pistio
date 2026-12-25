// A WhatsApp message to Bogdan for each new account (he asked on 2026-12-25), from Gepetel's number through his WhatsApp
// gateway, which speaks Meta's Cloud API. Off unless WA_GATEWAY_TOKEN (Gepetel's key; Bogdan's choice) and
// SIGNUP_WHATSAPP_TO (his number, digits only) are set. That key can write to anyone as Gepetel: use it for nothing else.
//
// Signing up never waits for it or fails because of it. The message says how many skiers there are, never who signed up:
// it leaves our servers. The store reviewers' login and our test accounts don't count. Store robots do: on their first
// day they look like anyone else (account_kinds, overview.js).

import { isSandbox } from './testaccounts.js';

const GATEWAY = 'https://wa-gateway-coolify.bogdanripa.com/api';

/** Waits before each new try, when the gateway is restarting or can't be reached. */
const RETRY_MS = [30_000, 5 * 60_000];

export function signupNotice({ q, env, fetchImpl = fetch, retryMs = RETRY_MS, log = console }) {
  const to = env.SIGNUP_WHATSAPP_TO, token = env.WA_GATEWAY_TOKEN;

  async function post(text) {
    const r = await fetchImpl(`${env.WA_GATEWAY_URL || GATEWAY}/gepetel/messages`, {
      method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${token}` },
      body: JSON.stringify({ messaging_product: 'whatsapp', recipient_type: 'individual', to, type: 'text', text: { body: text } }),
      signal: AbortSignal.timeout(30_000),
    });
    if (!r.ok) throw new Error(`status ${r.status}`);
  }

  async function tell(id, web) {
    const n = (await q(`SELECT count(*)::int AS n FROM account_kinds WHERE kind = 'skier'`)).rows[0].n;
    const how = `${id.startsWith('apple:') ? 'Apple' : 'Google'}, ${web ? 'on an invite page' : 'in the app'}`;
    const text = `🎿 New Pistio account (${how}).\n${n === 1 ? '1 skier' : `${n} skiers`} so far.`;
    for (let i = 0; ; i++) {
      try { return await post(text); } catch (e) {
        if (i >= retryMs.length) throw e;
        await new Promise((done) => setTimeout(done, retryMs[i]).unref());
      }
    }
  }

  /** Call it once per account, when it is made. Returns at once. */
  return (id, { web = false } = {}) => {
    if (!to || !token || isSandbox(id)) return;
    setImmediate(() => tell(id, web).catch((e) => log.error('sign-up notice:', e.message)));
  };
}
