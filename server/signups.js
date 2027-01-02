// A WhatsApp message to Bogdan for each new account (he asked on 2026-12-25), by whatsapp.js.
//
// Signing up never waits for it or fails because of it. The message says who it is (Bogdan asked, 2026-12-25; privacy.html
// says so) and how many skiers there are. In the app people pick their name on the first screen after signing in, seconds
// after the account is made, and Apple often gives none: so it waits a little for that name.
//
// It also says which country they live in, if they picked one on that screen, and where they are now, if they let Pistio
// use their location (Bogdan, 2027-01-02): the ski area or the town, never the exact spot. Apps from 1.0.22 send that
// once, rounded (`PUT /api/first-place`); of older ones we only know when they arrived at a ski area, from the logs. It
// isn't kept: only that it was said. When location is allowed after the message went, a second, short one says where.
//
// The store reviewers' login and our test accounts don't count. Store robots do: on their first day they look like anyone
// else (account_kinds, overview.js).

import { isSandbox } from './testaccounts.js';
import { countryName, isCountry } from './eventrules.js';
import { HttpError, readJson, str } from './http.js';
import { whereIs } from './towns.js';
import { nameInText, wait, whatsappToBogdan } from './whatsapp.js';

/** How often to look for what they fill in, and how long. On an invite page there is nothing to wait for. */
const WAIT = { every: 5_000, most: 180_000 };
/** Later than this, where somebody is says nothing about a new skier. */
const NEW_DAYS = 30;

export const FIRST_PLACE_SCHEMA = `ALTER TABLE users ADD COLUMN IF NOT EXISTS place_told_at timestamptz;`;

export function signupNotice({ q, env, resorts, nameWait = WAIT, log = console, ...options }) {
  const send = whatsappToBogdan({ env, ...options });
  /** Accounts whose message hasn't gone yet: id -> where they are, once the phone said. */
  const waiting = new Map();

  /** "in Sinaia", "at Val Gardena, near Ortisei, Italy": the country only when it isn't where they live. */
  const placeText = ({ area, town, country, near }, home) => {
    const abroad = country && country !== home ? `, ${countryName(country)}` : '';
    if (!area || area === town) return `${near ? 'near' : 'in'} ${town}${abroad}`;
    return `at ${area}${town ? `, near ${town}` : ''}${abroad}`;
  };

  /** What they filled in so far. */
  async function look(id) {
    const u = (await q('SELECT name, home_country AS home, updated_at > created_at AS picked FROM users WHERE id = $1', [id])).rows[0];
    if (!u) return null;
    const arrived = waiting.get(id) ? [] : (await q(`SELECT data->>'area' AS area FROM logs WHERE user_id = $1 AND category = 'area' AND event = 'arrived' ORDER BY ts DESC LIMIT 1`, [id])).rows;
    const area = resorts.place(arrived[0]?.area)?.name;
    return { name: nameInText(u.name), picked: u.picked, home: isCountry(u.home) ? u.home : null, place: waiting.get(id) || (area ? { area } : null) };
  }

  async function tell(id, web) {
    waiting.set(id, null);
    let who;
    try {
      for (let waited = 0; ; waited += nameWait.every) {
        who = await look(id);
        if (!who || web || (who.name && who.picked && who.home && who.place) || waited >= nameWait.most) break;
        await wait(nameWait.every);
      }
    } finally { waiting.delete(id); } // from here on, a place gets its own message
    if (who?.place) await q('UPDATE users SET place_told_at = now() WHERE id = $1', [id]);
    const n = (await q(`SELECT count(*)::int AS n FROM account_kinds WHERE kind = 'skier'`)).rows[0].n;
    const how = `${id.startsWith('apple:') ? 'Apple' : 'Google'}, ${web ? 'on an invite page' : 'in the app'}`;
    const where = [who?.home && `lives in ${countryName(who.home)}`, who?.place && `now ${placeText(who.place, who.home)}`].filter(Boolean).join(', ');
    await send(`🎿 New Pistio account${who?.name ? `: ${who.name}` : ', no name yet'} (${how}).\n${where ? `${where[0].toUpperCase()}${where.slice(1)}.\n` : ''}${n === 1 ? '1 skier' : `${n} skiers`} so far.`);
  }

  async function tellPlace(id, place) {
    const u = (await q('SELECT name, home_country AS home FROM users WHERE id = $1', [id])).rows[0];
    if (u) await send(`📍 ${nameInText(u.name) || 'The new skier without a name'} is ${placeText(place, u.home)}.`);
  }

  const failed = (e) => log.error('sign-up notice:', e.message);

  return {
    /** Call it once per account, when it is made. Returns at once. */
    onSignup(id, { web = false } = {}) {
      if (!send || isSandbox(id)) return;
      setImmediate(() => tell(id, web).catch(failed));
    },
    routes: {
      /**
       * Where a new skier is, once: { lat, lon, area? }, rounded by the phone to about 5 km, with the ski area's id when
       * it is at one. Only that it was said is kept, never the position. The answer is the same whether it is used or not.
       */
      'PUT /api/first-place': async (req, me) => {
        const b = await readJson(req, 1024);
        const { lat, lon } = b;
        if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) throw new HttpError(400, 'bad_place');
        if (!send || isSandbox(me)) return { ok: true };
        const place = await whereIs(lat, lon, str(b.area, 80), resorts);
        if (!place) return { ok: true };
        const first = await q(`UPDATE users SET place_told_at = now() WHERE id = $1 AND place_told_at IS NULL AND created_at > now() - interval '${NEW_DAYS} days'`, [me]);
        if (!first.rowCount) return { ok: true };
        if (waiting.has(me)) waiting.set(me, place);
        else setImmediate(() => tellPlace(me, place).catch(failed));
        return { ok: true };
      },
    },
  };
}
