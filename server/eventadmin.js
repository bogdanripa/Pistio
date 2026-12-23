// The staff page of Events, /api/admin/events: write, check, publish, change and cancel listings. Sign-in is the one the analytics page has (reactivation.js): a Google account whose verified address is in
// EVENTS_STAFF (comma-separated; ANALYTICS_EMAIL when unset), checked again on every request. No Pistio account is made.
//
// Every change is kept in event_history with who made it. Changing the dates or the place of a published event, postponing
// it or cancelling it tells the people who saved it (events.js); anything else changes quietly.

import crypto from 'node:crypto';
import { html, esc } from './eventpages.js';
import { noticeText } from './events.js';
import { draftOf } from './eventsubmit.js';
import { SNOW_FEST } from './events-seed.js';
import { AVAILABILITY, CATEGORIES, COUNTRIES, audienceSummary, changedFields, cleanEvent, countryName, dateRange, discoverableUntil, interval, isMaterial, isReschedule,
  localParts, matches, reminder, slugOf } from './eventrules.js';

export const ADMIN_PATH = '/api/admin/events';
const COOKIE = '__Secure-pistioEvents';
const MAX_COVER = 1024 * 1024;
const ORIGIN = 'https://pistioapp.com';

const imageType = (b) => (b[0] === 0xff && b[1] === 0xd8 ? 'image/jpeg' : b[0] === 0x89 && b[1] === 0x50 ? 'image/png'
  : b.subarray(0, 4).toString('latin1') === 'RIFF' && b.subarray(8, 12).toString('latin1') === 'WEBP' ? 'image/webp' : null);

/** What the page shows before publishing: what's missing, who sees it, every time worked out, and the notices as they'd be sent. */
export function preview(input, t) {
  const { data: d, problems } = cleanEvent(input);
  const out = { problems, audience: audienceSummary(d.audience, d.pin) };
  if (!d.startDate || !d.tz || problems.endDate || problems.endTime || problems.startTime) return out;
  const { startsAt, endsAt } = interval(d);
  const at = (s, tz) => { const p = localParts(s, tz); return `${p.date} ${p.time}`; };
  const e = { data: d, status: 'published', starts_at: startsAt, ends_at: endsAt };
  const r = reminder(d, 'Europe/Bucharest');
  out.times = [
    ['Dates', `${dateRange(d, 'en')} / ${dateRange(d, 'ro')}`], ['Starts', `${at(startsAt, d.tz)} at the venue, ${at(startsAt, 'UTC')} UTC`], ['Ends', `${at(endsAt, d.tz)} at the venue, ${at(endsAt, 'UTC')} UTC`],
    ['Leaves the feed', `${at(discoverableUntil(d), d.tz)} at the venue`], ['Reminder', `${at(r.at, 'Europe/Bucharest')} for someone in Bucharest`],
  ];
  if (d.title?.en && d.title.ro) {
    out.notices = ['en', 'ro'].flatMap((l) => [['new', t], ['remind', r.at]].map(([k, when]) => ({ lang: l, ...noticeText(k, [e], l, when, 'Europe/Bucharest') })));
  }
  const near = d.pin && { ...d.pin, accuracyM: 20 };
  const abroad = d.country === 'AT' ? 'CH' : 'AT';
  out.examples = [
    ['Lives in Romania, skiing in ' + countryName(abroad), { home: 'RO', current: [abroad], at: null }], ['Lives in Germany, in Romania now', { home: 'DE', current: ['RO'], at: null }],
    [`Lives in ${countryName(d.country || 'FR')}, there now${near ? ', next to the venue' : ''}`, { home: d.country || 'FR', current: [d.country || 'FR'], at: near || null }],
    ['Home not set, no location', { home: null, current: [], at: null }],
  ].map(([who, ctx]) => [who, matches(d.audience, ctx, d.pin) === 'yes']);
  return out;
}

export function eventAdmin({ q, pool, HttpError, readJson, now, verify, client, env, log = console }) {
  const staff = () => new Set(String(env.EVENTS_STAFF || env.ANALYTICS_EMAIL || '').split(',').map((s) => s.trim().toLowerCase()).filter(Boolean));

  /** The signed-in member of staff's address, or throws 401 / 403. */
  async function who(token) {
    const user = typeof token === 'string' && token ? await verify(token, 'google').catch(() => null) : null;
    if (!user) throw new HttpError(401, 'sign_in');
    const email = user.email?.toLowerCase();
    if (!user.emailVerified || user.audience !== client || !staff().has(email)) throw new HttpError(403, 'not_staff');
    return email;
  }

  const row = (e) => ({ id: e.id, slug: e.slug, status: e.status, data: e.data, version: e.version, publishedAt: e.published_at,
    startsAt: e.starts_at, endsAt: e.ends_at, cover: e.cover_version ? `${ADMIN_PATH}/cover/${e.id}?v=${e.cover_version}` : null, seeded: !!e.seed_key, saves: e.saves });

  /** One change to one listing, with its line in the history, or nothing at all. */
  async function change(id, version, email, work) {
    const c = await pool.connect();
    try {
      await c.query('BEGIN');
      const e = (await c.query('SELECT * FROM events WHERE id = $1 FOR UPDATE', [id])).rows[0];
      if (!e) throw new HttpError(404, 'unknown_event');
      if (version !== undefined && e.version !== version) throw new HttpError(409, 'changed_meanwhile');
      const { set, action, changes = {} } = await work(e, c);
      const cols = Object.keys(set);
      const saved = (await c.query(`UPDATE events SET version = version + 1, updated_at = $2${cols.map((k, i) => `, ${k} = $${i + 3}`).join('')} WHERE id = $1 RETURNING *`,
        [id, now(), ...cols.map((k) => (k === 'data' ? JSON.stringify(set[k]) : set[k]))])).rows[0];
      await c.query('INSERT INTO event_history (event_id, at, staff, action, changes) VALUES ($1, $2, $3, $4, $5)', [id, now(), email, action, JSON.stringify(changes)]);
      await c.query('COMMIT');
      log.log(`events: staff ${action} fields=${Object.keys(changes).length} status=${saved.status}`);
      return row(saved);
    } catch (e) { await c.query('ROLLBACK'); throw e; } finally { c.release(); }
  }

  async function create(email, data, { action = 'create', seedKey = null, photo = null } = {}) {
    const t = now(); const base = slugOf(data.title?.en, data.startDate);
    const times = data.startDate && data.tz ? interval(data) : {};
    for (let n = 1; n < 50; n++) {
      const slug = n > 1 ? `${base}-${n}` : base;
      const r = (await q(`INSERT INTO events (slug, seed_key, data, starts_at, ends_at, created_at, updated_at) VALUES ($1, $2, $3, $4, $5, $6, $6) ON CONFLICT DO NOTHING RETURNING *`,
        [slug, seedKey, JSON.stringify(data), times.startsAt ?? null, times.endsAt ?? null, t])).rows[0];
      if (r) {
        await q('INSERT INTO event_history (event_id, at, staff, action) VALUES ($1, $2, $3, $4)', [r.id, t, email, action]);
        if (!photo) return row(r);
        await q('INSERT INTO event_covers (event_id, type, bytes) VALUES ($1, $2, $3)', [r.id, 'image/jpeg', photo]);
        return row((await q('UPDATE events SET cover_version = $2 WHERE id = $1 RETURNING *', [r.id, Date.now()])).rows[0]);
      }
      if (seedKey && (await q('SELECT 1 FROM events WHERE seed_key = $1', [seedKey])).rowCount) return null;
    }
    throw new HttpError(409, 'no_free_address');
  }

  const api = {
    'GET list': async () => {
      const events = (await q(`SELECT e.*, (SELECT count(*)::int FROM event_saves s WHERE s.event_id = e.id) AS saves FROM events e WHERE status <> 'archived' OR updated_at > $1 ORDER BY starts_at DESC NULLS FIRST`,
        [now() - 90 * 86400])).rows.map(row);
      const submissions = (await q("SELECT id, at, data, photo IS NOT NULL AS photo FROM event_submissions WHERE status = 'new' ORDER BY at")).rows;
      return { events, submissions };
    },
    'GET history': async ({ id }) => ({ history: (await q('SELECT at, staff, action, changes FROM event_history WHERE event_id = $1 ORDER BY id DESC LIMIT 200', [id])).rows }),
    'POST preview': async (_p, _email, b) => preview(b.data, now()),

    /**
     * { id?, version, data, action: save | publish | postpone | cancel | archive }. A listing people can
     * already see is only saved when nothing is missing.
     */
    'POST save': async (_p, email, b) => {
      const { data, problems } = cleanEvent(b.data);
      const bad = Object.keys(problems).length > 0;
      const t = now();
      let { id, version } = b;
      if (!id) { const e = await create(email, data); id = e.id; version = e.version; if (b.action === 'save') return { event: e, problems }; }
      const event = await change(id, version, email, (e) => {
        const fields = changedFields(e.data, data);
        const changes = Object.fromEntries(fields.map((f) => [f, [e.data[f] ?? null, data[f] ?? null]]));
        const times = data.startDate && data.tz && !problems.endDate ? interval(data) : { startsAt: null, endsAt: null };
        const set = { data, starts_at: times.startsAt, ends_at: times.endsAt };
                const need = () => { if (bad) throw new HttpError(400, 'incomplete'); };
        const tell = () => { set.change_seq = e.change_seq + 1; set.changed_at = t; };
        const upcoming = () => { if (discoverableUntil(data) <= t) throw new HttpError(400, 'already_started'); };
        switch (b.action) {
          case 'save':
            if (e.status !== 'draft') need();
            if (e.status === 'published') {
              if (isMaterial(fields)) tell();
              if (isReschedule(fields)) set.occurrence = e.occurrence + 1;
            }
            break;
          case 'publish':
            need(); upcoming();
            set.status = 'published'; set.published_at = e.published_at ?? t;
            // Back with a date, or back on: whoever saved it hears, and its reminder counts again.
            if (['postponed', 'cancelled'].includes(e.status)) { tell(); set.occurrence = e.occurrence + 1; }
            else if (e.status === 'published') throw new HttpError(400, 'already_published');
            break;
          case 'postpone': case 'cancel':
            need();
            if (!['published', b.action === 'cancel' ? 'postponed' : ''].includes(e.status)) throw new HttpError(400, 'not_published');
            set.status = b.action === 'cancel' ? 'cancelled' : 'postponed'; tell();
            break;
          case 'archive':
            // Nobody should find a saved event simply gone.
            if (e.status === 'published' && e.ends_at > t || e.status === 'postponed') throw new HttpError(400, 'cancel_first');
            Object.assign(set, { status: 'archived', data: e.data, starts_at: e.starts_at, ends_at: e.ends_at });
            break;
          default: throw new HttpError(400, 'bad_action');
        }
        return { set, action: b.action, changes };
      });
      return { event, problems };
    },

    /** { id, use }: a sent-in event becomes a draft, or is put away. */
    'POST submission': async (_p, email, b) => {
      const s = (await q("UPDATE event_submissions SET status = $2 WHERE id = $1 AND status = 'new' RETURNING data, photo", [b.id, b.use === true ? 'drafted' : 'dismissed'])).rows[0];
      if (!s) throw new HttpError(409, 'changed_meanwhile');
      return { event: b.use === true ? await create(email, draftOf(s.data), { action: 'from the form', photo: s.photo }) : null };
    },

    /** { id, version, image: base64, rights: true } or { id, version, image: null }. */
    'POST cover': async (_p, email, b) => {
      const bytes = typeof b.image === 'string' ? Buffer.from(b.image, 'base64') : null;
      if (bytes && (bytes.length > MAX_COVER || !imageType(bytes))) throw new HttpError(400, 'bad_image');
      if (bytes && b.rights !== true) throw new HttpError(400, 'no_rights');
      return { event: await change(b.id, b.version, email, async (e, c) => {
        if (bytes) await c.query('INSERT INTO event_covers (event_id, type, bytes) VALUES ($1, $2, $3) ON CONFLICT (event_id) DO UPDATE SET type = $2, bytes = $3', [e.id, imageType(bytes), bytes]);
        else await c.query('DELETE FROM event_covers WHERE event_id = $1', [e.id]);
        return { set: { cover_version: bytes ? Date.now() : null }, action: bytes ? 'cover' : 'cover_removed' };
      }) };
    },

    /** The Snow Fest listings as drafts, once each; those that have started are left out. */
    'POST seed': async (_p, email) => {
      let added = 0;
      for (const s of SNOW_FEST) if (discoverableUntil(s.data) > now() && await create(email, cleanEvent(s.data).data, { action: 'import', seedKey: s.key })) added++;
      return { added };
    },
  };

  /** Answers every request under ADMIN_PATH; throws HttpError for server.js to send. */
  return async function handle(req, res, path) {
    res.setHeader('Cache-Control', 'no-store');
    if (!staff().size) throw new HttpError(404, 'not_found');
    const [name = '', id] = path.slice(ADMIN_PATH.length + 1).split('/');
    if (req.method === 'GET' && !name) {
      const nonce = crypto.randomBytes(18).toString('base64');
      res.setHeader('Cross-Origin-Opener-Policy', 'same-origin-allow-popups');
      html(res, 200, adminPage(nonce, client), {
        script: `'nonce-${nonce}' https://accounts.google.com/gsi/client`, connect: "'self' https://accounts.google.com/gsi/",
        more: "; frame-src https://accounts.google.com/gsi/; style-src-elem 'self' 'unsafe-inline' https://accounts.google.com/gsi/style",
      });
      return;
    }
    const json = (body, headers = {}) => { res.writeHead(200, { 'content-type': 'application/json', ...headers }); res.end(JSON.stringify(body)); };
    if (req.method === 'POST' && req.headers.origin !== ORIGIN) throw new HttpError(403, 'bad_origin');
    if (req.method === 'POST' && name === 'session') {
      const { credential } = await readJson(req, 8192);
      const email = await who(credential);
      return json({ email }, { 'set-cookie': `${COOKIE}=${credential}; Path=${ADMIN_PATH}; Max-Age=3600; Secure; HttpOnly; SameSite=Strict` });
    }
    const email = await who(req.headers.cookie?.match(new RegExp(`(?:^|; *)${COOKIE}=([^;]+)`))?.[1]);
    if (id !== undefined && !/^[0-9a-f-]{36}$/i.test(id)) throw new HttpError(404, 'not_found');
    if (req.method === 'GET' && name === 'cover' && id) {
      const c = (await q('SELECT type, bytes FROM event_covers WHERE event_id = $1', [id])).rows[0];
      if (!c) throw new HttpError(404, 'no_cover');
      res.writeHead(200, { 'content-type': c.type, 'x-content-type-options': 'nosniff' }); res.end(c.bytes);
      return;
    }
    const act = Object.hasOwn(api, `${req.method} ${name}`) && api[`${req.method} ${name}`];
    if (!act) throw new HttpError(404, 'not_found');
    const body = req.method === 'POST' ? await readJson(req, name === 'cover' ? MAX_COVER * 1.4 + 1024 : 64 * 1024) : null;
    if (body?.id !== undefined && body.id !== null && !/^[0-9a-f-]{36}$/i.test(body.id)) throw new HttpError(400, 'bad_id');
    json(await act({ id }, email, body));
  };
}

// --- The page --------------------------------------------------------------------------------------------------------

function adminPage(nonce, client) {
  const options = (list) => list.map(([v, n]) => `<option value="${esc(v)}">${esc(n)}</option>`).join('');
  const countries = COUNTRIES.map((c) => [c, countryName(c)]).sort((a, b) => a[1].localeCompare(b[1], 'en'));
  return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Events · Pistio staff</title>
<link rel="icon" href="/assets/favicon.png">
<style>
*{box-sizing:border-box}[hidden]{display:none!important}body{margin:0;background:#F3F6FB;color:#0B1633;font:500 16px/1.5 Manrope,system-ui,sans-serif}
header{background:#020B22;color:#fff;padding:14px 20px;display:flex;gap:16px;align-items:center;justify-content:space-between}header b{letter-spacing:.04em}
main{max-width:1240px;margin:auto;padding:20px;display:grid;gap:20px;grid-template-columns:minmax(280px,360px) 1fr;align-items:start}@media(max-width:860px){main{grid-template-columns:1fr}}
section,form{background:#fff;border-radius:18px;padding:18px}h2{font-size:20px;margin:0 0 12px}h3{font-size:16px;margin:22px 0 8px}
button{font:700 15px Manrope,system-ui,sans-serif;border:0;border-radius:999px;padding:11px 18px;min-height:44px;background:#e3e9f6;color:#051840;cursor:pointer}button.go{background:#0045FB;color:#fff}button.bad{background:#ffe3dd;color:#a32108}button[disabled]{opacity:.5}
.item{display:block;width:100%;text-align:left;border-radius:14px;margin:0 0 8px;background:#F3F6FB;border:2px solid transparent;font-weight:500}.item.on{border-color:#0045FB}.item b{display:block}small.x,.item small{color:#5A6788}
.tag{display:inline-block;border-radius:99px;padding:1px 10px;font-size:13px;font-weight:800;background:#d8e0f0}.tag.published{background:#c8f3ef}.tag.cancelled,.tag.postponed{background:#ffd9d1}
label{display:block;font-weight:700;margin:0 0 14px}label small{font-weight:500;color:#5A6788}input,select,textarea{width:100%;font:500 16px Manrope,system-ui,sans-serif;padding:10px;border:2px solid #cfd8ea;border-radius:10px;margin-top:4px;background:#fff;color:inherit}textarea{min-height:90px}input[type=checkbox]{width:22px;height:22px;margin:0 8px 0 0;vertical-align:middle}
.two{display:grid;grid-template-columns:1fr 1fr;gap:0 14px}.four{display:grid;grid-template-columns:repeat(4,1fr);gap:0 14px}@media(max-width:560px){.two,.four{grid-template-columns:1fr}}
.err{color:#a32108;font-weight:700;font-size:14px;display:block}.group{border-left:4px solid #00D8CC;padding:8px 0 4px 12px;margin:0 0 10px}.cond{display:flex;gap:8px;align-items:center;margin:0 0 8px;flex-wrap:wrap}.cond select,.cond input{width:auto;flex:1;min-width:120px;margin:0}
.bar{display:flex;flex-wrap:wrap;gap:10px;margin:18px 0 0}table{border-collapse:collapse;width:100%}td{padding:6px 10px 6px 0;vertical-align:top;border-top:1px solid #e3e9f6}td:first-child{font-weight:700;white-space:nowrap}
.cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(250px,1fr));gap:14px}.phone{border-radius:18px;overflow:hidden;background:#051840;color:#fff}.phone img{width:100%;height:130px;object-fit:cover;display:block}.phone div{padding:14px}.phone b{display:block;font:400 24px/1.1 Anton,Impact,sans-serif;text-transform:uppercase}
.push{background:#F3F6FB;border-radius:14px;padding:12px;margin:0 0 8px}.push b{display:block}.sent{border-top:2px solid #e3e9f6;padding:0 0 16px}#message{position:sticky;top:0;z-index:2;background:#051840;color:#fff;border-radius:12px;padding:12px 16px;margin:0 0 14px}
#signin{position:fixed;inset:0;background:rgba(2,11,34,.94);color:#fff;display:grid;place-items:center;z-index:9;text-align:center}
</style></head><body>
<header><b>PISTIO · EVENTS</b><span id="me"></span></header>
<main><div><section><h2>Listings</h2><div class="bar" style="margin:0 0 14px"><button class="go" id="new">New event</button><button id="seed">Import Snow Fest</button></div><div id="list"></div></section>
<section id="sentIn" style="margin-top:20px" hidden><h2>Sent in</h2><div id="submissions"></div></section>
</div>
<form id="f" hidden novalidate><div id="message" role="status" hidden></div><h2 id="heading"></h2>
<div class="two"><label>Title (English)<input name="title.en" maxlength="120"></label><label>Title (Romanian)<input name="title.ro" maxlength="120"></label></div>
<div class="two"><label>Description (English)<textarea name="description.en" maxlength="1500"></textarea></label><label>Description (Romanian)<textarea name="description.ro" maxlength="1500"></textarea></label></div>
<div class="two"><label>Organizer<input name="organizer" maxlength="120"></label><label>Category<select name="category">${options(CATEGORIES.map((c) => [c, c]))}</select></label></div>
<h3>When, in the venue’s time</h3><div class="four"><label>First day<input type="date" name="startDate"></label><label>Start <small>optional</small><input type="time" name="startTime"></label><label>Last day <small>optional</small><input type="date" name="endDate"></label><label>End <small>optional</small><input type="time" name="endTime"></label></div>
<label>Time zone<input name="tz" list="zones"></label><datalist id="zones"></datalist>
<h3>Where</h3><div class="two"><label>Venue <small>optional with a resort</small><input name="venue" maxlength="120"></label><label>Resort or town<input name="locality" maxlength="120"></label></div>
<div class="four"><label>Country<select name="country"><option value=""></option>${options(countries)}</select></label><label>Pin: latitude <small>optional</small><input name="lat" inputmode="decimal"></label><label>Pin: longitude<input name="lon" inputmode="decimal"></label><label>&nbsp;<a id="map" target="_blank" rel="noopener" style="display:block;padding:12px 0">Check the pin</a></label></div>
<h3>Details</h3><label>Event website <small>optional, https</small><input name="url" maxlength="500"></label>
<div class="four"><label>Availability<select name="availability">${options(AVAILABILITY.map((a) => [a, { unknown: 'Not known', available: 'Available', soldOut: 'Sold out' }[a]]))}</select></label><label>Price <small>optional</small><input name="price" maxlength="60"></label><label><br><input type="checkbox" name="free">Free</label></div>
<h3>Picture <small>(optional; save the event first)</small></h3><div class="two"><label>File, up to 1 MB<input type="file" id="file" accept="image/jpeg,image/png,image/webp"></label><label><br><input type="checkbox" id="rights">We have the right to use it</label></div>
<div class="two"><label>What it shows (English)<input name="coverAlt.en" maxlength="200"></label><label>What it shows (Romanian)<input name="coverAlt.ro" maxlength="200"></label></div><button type="button" id="nocover">Remove the picture</button>
<h3>Who sees it</h3><div id="audience"></div><p id="summary"></p>
<h3>How it will look</h3><div class="cards" id="cards"></div><table id="times"></table><h3>Who would see it now</h3><table id="examples"></table><h3>Notifications</h3><div id="notices"></div>
<div class="bar" id="actions"></div><h3>History</h3><table id="history"></table></form></main>
<div id="signin" hidden><div><h2>Staff sign-in</h2><div id="google"></div><p id="signinError" role="status"></p></div></div>
<script nonce="${nonce}">
// In a function of its own: as globals, open() and history() here replaced the browser's, and Google's sign-in couldn't open its window.
(() => {
const COUNTRIES = ${JSON.stringify(countries)};
const $ = (id) => document.getElementById(id), f = $('f');
const el = (tag, props = {}, ...kids) => { const x = Object.assign(document.createElement(tag), props); x.append(...kids); return x; };
const base = '${ADMIN_PATH}';
let state = { events: [] }, current = null, audience = null, timer;
const WORDS = { incomplete: 'Something is missing: see the fields in red.', already_started: 'It has already started. Change the dates first.', cancel_first: 'People can still see it: cancel it first.', changed_meanwhile: 'Someone else changed it. Reload the page to see their version.',
  bad_image: 'It must be a JPEG, PNG or WebP of up to 1 MB.', no_rights: 'Confirm that we have the right to use the picture.' };

async function call(path, body) {
  const r = await fetch(base + '/' + path, body === undefined ? {} : { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
  const j = await r.json().catch(() => ({}));
  if (r.status === 401) { askSignIn(); throw new Error('sign_in'); }
  if (!r.ok) throw new Error(j.error || r.status);
  return j;
}
// What's typed stays while signing in again: Google's sign-in lasts an hour.
function askSignIn() {
  $('signin').hidden = false;
  const go = () => { if (!window.google?.accounts) return setTimeout(go, 200);
    google.accounts.id.initialize({ client_id: '${client}', callback: async ({ credential }) => {
      try { await call('session', { credential }); $('signin').hidden = true; if (!state.loaded) load(); } catch (e) { $('signinError').textContent = e.message === 'not_staff' ? 'This account isn’t on the staff list.' : 'Sign-in failed. Try again.'; } } });
    google.accounts.id.renderButton($('google'), { shape: 'pill', size: 'large' }); };
  go();
}
const say = (t) => { $('message').textContent = t; $('message').hidden = !t; };
const day = (t) => new Date(t * 1000).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' });

async function load(id) {
  state = { ...(await call('list')), loaded: true };
  $('list').replaceChildren(...state.events.map((e) => { const b = el('button', { type: 'button', className: 'item' + (e.id === (id || current?.id) ? ' on' : ''), onclick: () => open(e) }, el('b', { textContent: e.data.title?.en || 'No title yet' }),
    el('span', { className: 'tag ' + e.status, textContent: e.status }), el('small', { textContent: ' ' + [e.data.startDate, e.data.locality, e.saves ? e.saves + ' saved' : ''].filter(Boolean).join(' · ') })); return b; }));
  if (!state.events.length) $('list').textContent = 'Nothing yet.';
  $('sentIn').hidden = !state.submissions.length;
  $('submissions').replaceChildren(...state.submissions.map((s) => {
    const decide = async (use) => { const { event } = await call('submission', { id: s.id, use }); await load(event?.id); if (event) open(state.events.find((e) => e.id === event.id)); };
    const t = el('table'); rows(t, [['sent', day(s.at)], ...Object.entries(s.data).map(([k, v]) => [k, String(v)]), ...(s.photo ? [['photo', 'yes, it comes with the draft']] : [])]);
    return el('div', { className: 'sent' }, t, el('div', { className: 'bar' }, el('button', { type: 'button', className: 'go', textContent: 'Make a draft', onclick: () => decide(true) }),
      el('button', { type: 'button', className: 'bad', textContent: 'Put away', onclick: () => confirm('Put it away?') && decide(false) })));
  }));
}

function open(e) {
  current = e; audience = e.data.audience ? structuredClone(e.data.audience) : null; f.hidden = false; f.reset(); say('');
  const d = e.data, set = (n, v) => { const i = f.elements[n]; if (i.type === 'checkbox') i.checked = !!v; else i.value = v ?? ''; };
  for (const k of ['title', 'description', 'coverAlt']) for (const l of ['en', 'ro']) set(k + '.' + l, d[k]?.[l]);
  for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'tz', 'venue', 'locality', 'country', 'url', 'price', 'free']) set(k, d[k]);
  set('category', d.category || 'other'); set('availability', d.availability || 'unknown'); set('lat', d.pin?.lat); set('lon', d.pin?.lon);
  $('heading').textContent = e.id ? (d.title?.en || 'No title yet') + ' · ' + e.status : 'New event'; $('nocover').hidden = !e.cover;
  drawAudience(); actions(); check(); history(); [...$('list').children].forEach((b, i) => b.classList.toggle('on', state.events[i]?.id === e.id));
}
function read() {
  const v = (n) => f.elements[n].value.trim(), d = {};
  for (const k of ['title', 'description', 'coverAlt']) d[k] = { en: v(k + '.en'), ro: v(k + '.ro') };
  for (const k of ['organizer', 'startDate', 'startTime', 'endDate', 'endTime', 'tz', 'venue', 'locality', 'country', 'url', 'price', 'category', 'availability']) d[k] = v(k);
  d.free = f.elements.free.checked; d.audience = audience;
  if (v('lat') || v('lon')) d.pin = { lat: v('lat') ? Number(v('lat').replace(',', '.')) : null, lon: v('lon') ? Number(v('lon').replace(',', '.')) : null };
  return d;
}

// Everyone, or a list of conditions: any of them, or all.
function drawAudience() {
  const kind = !audience ? '' : audience.everyone ? 'everyone' : audience.any ? 'any' : 'all';
  const pick = el('select', { onchange: () => { const kids = audience?.any || audience?.all || [{ home: ['RO'] }]; audience = pick.value === 'everyone' ? { everyone: true } : pick.value ? { [pick.value]: kids } : null; drawAudience(); later(); } },
    ...[['', 'Choose…'], ['everyone', 'Everyone'], ['any', 'Any of these (OR)'], ['all', 'All of these (AND)']].map(([v, t]) => el('option', { value: v, textContent: t }))); pick.value = kind;
  $('audience').replaceChildren(pick, ...(kind === 'any' || kind === 'all' ? [group(audience[kind])] : []));
}
function group(list) {
  const box = el('div', { className: 'group' });
  list.forEach((c, i) => {
    const redraw = (n) => { list[i] = n; drawAudience(); later(); };
    const k = Object.keys(c)[0];
    const kind = el('select', { onchange: () => redraw({ home: { home: ['RO'] }, current: { current: ['RO'] }, within: { within: 100 } }[kind.value]) },
      ...[['home', 'Home country is'], ['current', 'In, when opening Pistio'], ['within', 'Closer to the pin than (km)']].map(([v, t]) => el('option', { value: v, textContent: t }))); kind.value = k;
    const line = el('div', { className: 'cond' }, kind);
    if (k === 'within') line.append(el('input', { type: 'number', min: 1, value: c.within, oninput: (ev) => { c.within = Number(ev.target.value); later(); } }));
    if (k === 'home' || k === 'current') {
      c[k].forEach((code, n) => { const s = el('select', { onchange: () => { if (s.value) c[k][n] = s.value; else c[k].splice(n, 1); if (!c[k].length) list.splice(i, 1); drawAudience(); later(); } }, el('option', { value: '', textContent: 'Remove' }), ...COUNTRIES.map(([v, t]) => el('option', { value: v, textContent: t }))); s.value = code; line.append(s); });
      line.append(el('button', { type: 'button', textContent: 'or another country', onclick: () => { c[k].push(c[k].includes('MD') ? 'AT' : 'MD'); drawAudience(); later(); } }));
    }
    line.append(el('button', { type: 'button', className: 'bad', textContent: 'Remove', onclick: () => { list.splice(i, 1); drawAudience(); later(); } }));
    box.append(line);
  });
  box.append(el('button', { type: 'button', textContent: 'Add a condition', onclick: () => { list.push({ current: ['RO'] }); drawAudience(); later(); } }));
  return box;
}

const rows = (t, list) => t.replaceChildren(...list.map((r) => el('tr', {}, ...r.map((c) => el('td', { textContent: c })))));
function problems(p) {
  f.querySelectorAll('.err').forEach((x) => x.remove());
  for (const [k, v] of Object.entries(p || {})) { if (k === 'audience') { $('audience').append(el('span', { className: 'err', textContent: v })); continue; }
    const i = f.elements[{ title: 'title.en', description: 'description.en', pin: 'lat' }[k] || k]; i?.closest('label').append(el('span', { className: 'err', textContent: v })); }
}
const later = () => { clearTimeout(timer); timer = setTimeout(check, 400); };
async function check() {
  const data = read(), p = await call('preview', { data }).catch(() => null); if (!p) return;
  problems(p.problems); $('summary').textContent = p.audience; rows($('times'), p.times || []); rows($('examples'), (p.examples || []).map(([w, y]) => [w, y ? 'Sees it' : 'Doesn’t see it']));
  $('notices').replaceChildren(...(p.notices || []).map((n) => el('div', { className: 'push' }, el('b', { textContent: n.title }), n.body)));
  const dates = (p.times?.[0]?.[1] || ' / ').split(' / ');
  $('cards').replaceChildren(...['en', 'ro'].map((l, i) => el('div', { className: 'phone' }, ...(current.cover ? [el('img', { src: current.cover, alt: data.coverAlt[l] })] : []), el('div', {}, el('small', { textContent: [dates[i], data.startTime].filter(Boolean).join(', ') }), el('b', { textContent: data.title[l] }),
    el('span', { textContent: [data.venue, data.locality, COUNTRIES.find((c) => c[0] === data.country)?.[1]].filter(Boolean).join(', ') }), ...(data.availability === 'soldOut' ? [el('p', { textContent: 'Sold out' })] : []), el('p', { textContent: data.description[l] })))));
  if (data.pin) $('map').href = 'https://www.openstreetmap.org/?mlat=' + data.pin.lat + '&mlon=' + data.pin.lon + '#map=16/' + data.pin.lat + '/' + data.pin.lon;
  $('map').hidden = !data.pin;
}
async function history() {
  rows($('history'), []); if (!current.id) return;
  const { history } = await call('history/' + current.id), short = (v) => v === null ? 'nothing' : typeof v === 'string' ? v : JSON.stringify(v);
  rows($('history'), history.map((h) => [day(h.at), h.action + ' · ' + h.staff, Object.entries(h.changes).map(([k, [a, b]]) => k + ': ' + short(a) + ' → ' + short(b)).join('\\n')]));
}
function actions() {
  const s = current.status, b = (t, action, cls = '', ask) => el('button', { type: 'button', textContent: t, className: cls, onclick: () => (!ask || confirm(ask)) && save(action) });
  const list = [b(s === 'published' ? 'Save the changes' : 'Save', 'save', s === 'published' ? 'go' : '', s === 'published' && 'Save? New dates or a new place are sent to everyone who saved it.')];
  if (!s || s === 'draft') list.push(b('Publish now', 'publish', 'go', 'Publish now? The people it matches get one notification about it.'));
  if (s === 'postponed' || s === 'cancelled') list.push(b('Publish again', 'publish', 'go', 'Publish it again? Everyone who saved it is told.'));
  if (s === 'published') list.push(b('Postpone', 'postpone', 'bad', 'Postpone it? Everyone who saved it is told, and it leaves the feed.'));
  if (s === 'published' || s === 'postponed') list.push(b('Cancel the event', 'cancel', 'bad', 'Cancel it? Everyone who saved it is told.'));
  if (s && s !== 'archived') list.push(b('Archive', 'archive', 'bad', 'Archive it? Its page disappears.'));
  if (current.id) list.push(el('button', { type: 'button', textContent: 'Copy to a new event', onclick: () => { const d = structuredClone(current.data); for (const k of ['startDate', 'startTime', 'endDate', 'endTime']) delete d[k]; open({ data: d }); } }));
  $('actions').replaceChildren(...list);
}
async function save(action) {
  try {
    const r = await call('save', { id: current.id, version: current.version, data: read(), action });
    let e = r.event; const file = $('file').files[0];
    if (file) { const image = await new Promise((ok) => { const x = new FileReader(); x.onload = () => ok(x.result.split(',')[1]); x.readAsDataURL(file); });
      try { e = (await call('cover', { id: e.id, version: e.version, image, rights: $('rights').checked })).event; } catch (x) { await load(e.id); open(e); return say('Saved, but not the picture. ' + (WORDS[x.message] || x.message)); } }
    await load(e.id); open(state.events.find((x) => x.id === e.id) || e); say({ save: 'Saved.', publish: 'Published.', postpone: 'Postponed.', cancel: 'Cancelled.', archive: 'Archived.' }[action]);
  } catch (e) { if (e.message !== 'sign_in') say(WORDS[e.message] || 'It didn’t work (' + e.message + '). Nothing was changed.'); }
  scrollTo({ top: f.offsetTop - 10, behavior: 'smooth' });
}
$('new').onclick = () => open({ data: { tz: 'Europe/Bucharest' } });
$('seed').onclick = async () => { const { added } = await call('seed', {}); await load(); alert(added ? added + ' drafts added. Check the dates, availability and links on snow-fest.ro before publishing.' : 'They are all here already.'); };
$('nocover').onclick = async () => { const { event } = await call('cover', { id: current.id, version: current.version, image: null }); await load(event.id); open(state.events.find((e) => e.id === event.id)); };
f.addEventListener('input', later); f.addEventListener('submit', (e) => e.preventDefault());
try { for (const z of Intl.supportedValuesOf('timeZone')) $('zones').append(el('option', { value: z })); } catch {}
load().catch(() => {});
})();
</script><script src="https://accounts.google.com/gsi/client" async nonce="${nonce}"></script></body></html>`;
}
