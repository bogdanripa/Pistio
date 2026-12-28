// A WhatsApp message to Bogdan, from Gepetel's number through his WhatsApp gateway, which speaks Meta's Cloud API. Off unless
// WA_GATEWAY_TOKEN (Gepetel's key; Bogdan's choice) and SIGNUP_WHATSAPP_TO (his number, digits only) are set. That key can
// write to anyone as Gepetel: use it only for the notices he asked for (signups.js, skidays.js), and only to him.

import { NO_NAME } from './accounts.js';

const GATEWAY = 'https://wa-gateway-coolify.bogdanripa.com/api';

/** Waits before each new try, when the gateway is restarting or can't be reached. */
const RETRY_MS = [30_000, 5 * 60_000];

export const wait = (ms) => new Promise((done) => setTimeout(done, ms).unref());

/** A name as it goes into a message, on one line. Null when they haven't picked one. */
export const nameInText = (name) => (name && name !== NO_NAME ? name.replace(/\s+/g, ' ').trim() || null : null);

/** Sends a text to Bogdan, trying again when it fails; throws once it gives up. Null when it's off. */
export function whatsappToBogdan({ env, fetchImpl = fetch, retryMs = RETRY_MS }) {
  const to = env.SIGNUP_WHATSAPP_TO, token = env.WA_GATEWAY_TOKEN;
  if (!to || !token) return null;

  async function post(text) {
    const r = await fetchImpl(`${env.WA_GATEWAY_URL || GATEWAY}/gepetel/messages`, {
      method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${token}` },
      body: JSON.stringify({ messaging_product: 'whatsapp', recipient_type: 'individual', to, type: 'text', text: { body: text } }),
      signal: AbortSignal.timeout(30_000),
    });
    if (!r.ok) throw new Error(`status ${r.status}`);
  }

  return async (text) => {
    for (let i = 0; ; i++) {
      try { return await post(text); } catch (e) {
        if (i >= retryMs.length) throw e;
        await wait(retryMs[i]);
      }
    }
  };
}
