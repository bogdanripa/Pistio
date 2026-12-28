// A WhatsApp message to Bogdan for each new account (he asked on 2026-12-25), by whatsapp.js.
//
// Signing up never waits for it or fails because of it. The message says who it is (Bogdan asked, 2026-12-25; privacy.html
// says so) and how many skiers there are. In the app people pick their name on the first screen after signing in, seconds
// after the account is made, and Apple often gives none: so it waits a little for that name.
//
// The store reviewers' login and our test accounts don't count. Store robots do: on their first day they look like anyone
// else (account_kinds, overview.js).

import { NO_NAME } from './accounts.js';
import { isSandbox } from './testaccounts.js';
import { wait, whatsappToBogdan } from './whatsapp.js';

/** How often to look for the name they pick, how long when we have one from Google already, and how long when we have none. */
const NAME_WAIT = { every: 5_000, named: 60_000, unnamed: 180_000 };

export function signupNotice({ q, env, nameWait = NAME_WAIT, log = console, ...options }) {
  const send = whatsappToBogdan({ env, ...options });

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
    await send(`🎿 New Pistio account${name ? `: ${name}` : ', no name yet'} (${how}).\n${n === 1 ? '1 skier' : `${n} skiers`} so far.`);
  }

  /** Call it once per account, when it is made. Returns at once. */
  return (id, { web = false } = {}) => {
    if (!send || isSandbox(id)) return;
    setImmediate(() => tell(id, web).catch((e) => log.error('sign-up notice:', e.message)));
  };
}
