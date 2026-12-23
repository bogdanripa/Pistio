// "Add a new community event": the public form at /add-event (outside /events/, which phones open in the app). Anyone can send
// one, with no account; Cloudflare Turnstile keeps robots out (TURNSTILE_SITE_KEY and TURNSTILE_SECRET; without both the
// form says it's closed). What comes in is a suggestion: staff read it on the staff page and make a draft of it, or not.

import crypto from 'node:crypto';
import { html, esc, page } from './eventpages.js';
import { CATEGORIES, COUNTRIES, cleanEvent, countryName, externalUrl, isCountry, isDate, isTime } from './eventrules.js';
import { validEmail } from './testflight.js';

export const SUBMISSIONS_SCHEMA = `
CREATE TABLE IF NOT EXISTS event_submissions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  at double precision NOT NULL,
  data jsonb NOT NULL,
  photo bytea,
  status text NOT NULL DEFAULT 'new' CHECK (status IN ('new', 'drafted', 'dismissed'))
);
`;
/** Submissions, with the sender's contact, go after this long (site/privacy.html says so). */
export const SUBMISSION_KEPT_S = 180 * 86400;
/** The form makes every photo smaller itself, which also leaves out where it was taken. */
const MAX_PHOTO = 1024 * 1024;
const ACTION = 'add-event';
const VERIFY = 'https://challenges.cloudflare.com/turnstile/v0/siteverify';
const CATEGORY_NAMES = { festival: 'Festival', trip: 'Trip', concert: 'Concert', party: 'Party', race: 'Race', workshop: 'Course or camp', other: 'Something else' };

/** [name, longest]: the texts of the form. */
const TEXTS = [['title', 120], ['description', 1500], ['venue', 120], ['locality', 120], ['organizer', 120], ['price', 60], ['notes', 1000]];

/** What someone typed, cleaned: { data, problems: { field: what's wrong }, photo: a JPEG or null }. */
export function cleanSubmission(b, today) {
  const data = {}; const problems = {};
  for (const [k, max] of TEXTS) { const v = typeof b?.[k] === 'string' ? b[k].trim().slice(0, max) : ''; if (v) data[k] = v; }
  const typed = (k) => (typeof b?.[k] === 'string' ? b[k].trim() : '');
  const check = (k, ok, wrong) => { const v = typed(k); if (!v) return; if (ok(v)) data[k] = v; else problems[k] = wrong; };
  check('startDate', isDate, 'That isn’t a date'); check('endDate', isDate, 'That isn’t a date');
  check('startTime', isTime, 'That isn’t a time'); check('endTime', isTime, 'That isn’t a time');
  check('country', isCountry, 'Choose a country');
  check('email', (v) => validEmail(v), 'Check the email address');
  const site = typed('url');
  if (site) { const u = externalUrl(/^[a-z]+:/i.test(site) ? site.replace(/^http:/i, 'https:') : `https://${site}`); if (u) data.url = u; else problems.url = 'That isn’t a web address'; }
  if (CATEGORIES.includes(b?.category)) data.category = b.category;
  if (b?.free === true) data.free = true;
  if (b?.mine === true) data.mine = true;
  if (!data.title) problems.title = 'What is it called?';
  if (!data.startDate && !problems.startDate) problems.startDate = 'When does it start?';
  if (!data.locality) problems.locality = 'Which resort or town?';
  if (!data.country && !problems.country) problems.country = 'Which country?';
  if (data.startDate && (data.endDate || data.startDate) < today) problems[data.endDate ? 'endDate' : 'startDate'] = 'That’s in the past';
  if (data.startDate && data.endDate && data.endDate < data.startDate) problems.endDate = 'It ends before it starts';
  const photo = typeof b?.photo === 'string' && b.photo ? Buffer.from(b.photo, 'base64') : null;
  if (photo && (photo.length > MAX_PHOTO || photo[0] !== 0xff || photo[1] !== 0xd8)) problems.photo = 'We can’t read this photo. Try another one';
  if (b?.allowed !== true) problems.allowed = 'We need your OK to list it';
  return { data, problems, photo };
}

/** A draft from a submission. The Romanian text, who sees it and, where a country has several, the time zone are for staff to add. */
export function draftOf(d) {
  let zones = [];
  try { const l = new Intl.Locale(`und-${d.country}`); zones = l.getTimeZones?.() ?? l.timeZones ?? []; } catch { /* left empty */ }
  return cleanEvent({ ...d, title: { en: d.title }, description: d.description ? { en: d.description } : undefined, tz: zones.length === 1 ? zones[0] : undefined }).data;
}

export function eventSubmitRoutes({ q, HttpError, readJson, now, RAW, env, clientIp, limit, notifyAdmin = async () => {}, fetcher = fetch, log = console }) {
  const siteKey = () => (env.TURNSTILE_SITE_KEY && env.TURNSTILE_SECRET ? env.TURNSTILE_SITE_KEY : null);

  /** Cloudflare's word that a person sent this. When Cloudflare can't be asked, nobody gets in. */
  async function human(token) {
    if (typeof token !== 'string' || !token || token.length > 2048) return false;
    try {
      const r = await fetcher(VERIFY, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ secret: env.TURNSTILE_SECRET, response: token }), signal: AbortSignal.timeout(8000) });
      const j = await r.json();
      return j.success === true && j.action === ACTION;
    } catch (e) { log.error('events: turnstile', e.name); throw new HttpError(503, 'check_unavailable'); }
  }

  const routes = {
    'GET /add-event': async (_req, _me, _p, res) => {
      html(res, 200, formPage(siteKey()), {
        script: "'self' 'sha256-" + SCRIPT_HASH + "' https://challenges.cloudflare.com", connect: "'self'", cache: 'no-cache', more: '; frame-src https://challenges.cloudflare.com',
      });
      return RAW;
    },
    'POST /api/event-submissions': async (req) => {
      if (!siteKey()) throw new HttpError(503, 'closed');
      const b = await readJson(req, MAX_PHOTO * 1.4 + 32 * 1024);
      const { data, problems, photo } = cleanSubmission(b, new Date(now() * 1000).toISOString().slice(0, 10));
      if (Object.keys(problems).length) return { ok: false, problems };
      if (!limit(clientIp(req))) throw new HttpError(429, 'too_many_requests');
      if (!(await human(b.token))) throw new HttpError(400, 'not_human');
      await q('INSERT INTO event_submissions (at, data, photo) VALUES ($1, $2, $3)', [now(), JSON.stringify(data), photo]);
      log.log(`events: submission fields=${Object.keys(data).length} photo=${!!photo}`);
      notifyAdmin(`New community event to look at: ${data.title}\n${data.startDate} · ${data.locality}, ${countryName(data.country)}\nhttps://pistioapp.com/api/admin/events`).catch(() => {});
      return { ok: true };
    },
  };
  return { routes, open: new Set(Object.keys(routes)), purge: (t = now()) => q('DELETE FROM event_submissions WHERE at < $1', [t - SUBMISSION_KEPT_S]) };
}

// --- The page --------------------------------------------------------------------------------------------------------

const STYLE = `[hidden]{display:none!important}#done{scroll-margin-top:120px}form :is(input,select,textarea){scroll-margin-top:130px}form label.tick{flex-wrap:wrap}form .tick span{flex:1}form .tick .err{flex:0 0 100%;margin:0}.add h1{font-size:clamp(40px,8vw,80px)}form{display:grid;gap:18px;margin:0}form label{display:block;font-weight:800;color:var(--navy)}
form small{font-weight:500;color:#5A6788}form input,form select,form textarea{display:block;width:100%;box-sizing:border-box;margin-top:6px;padding:13px 14px;min-height:50px;font:500 17px Manrope,system-ui,sans-serif;color:var(--navy);background:#fff;border:2px solid #cfd8ea;border-radius:14px}
form textarea{min-height:130px;resize:vertical}form :is(input,select,textarea):focus-visible{outline:3px solid var(--teal);border-color:var(--blue)}form [aria-invalid=true]{border-color:var(--signal)}
.two{display:grid;grid-template-columns:1fr 1fr;gap:18px}@media(max-width:560px){.two{grid-template-columns:1fr}}form label.tick{display:flex;gap:12px;align-items:center;min-height:48px;font-weight:600}form .tick input{width:24px;height:24px;min-height:0;margin:0;flex:none}
form h2{margin:18px 0 0}.err{display:block;color:#a32108;font-weight:700;font-size:15px;margin-top:6px}#said{font-weight:800;color:#a32108;margin:0}#said:empty{display:none}form button{justify-self:start;border:0;cursor:pointer}form button[disabled]{opacity:.6}`;

const SCRIPT = `
const f = document.getElementById('add'), said = document.getElementById('said'), button = f.querySelector('button');
const WORDS = { too_many_requests: 'That’s a lot of events in one hour. Try again later.', not_human: 'The check that you’re a person didn’t go through. Try it again.', check_unavailable: 'We couldn’t check that you’re a person. Try again in a minute.', closed: 'We can’t take events right now. Try again later.' };
function wrong(name, text) {
  const i = f.elements[name]; if (!i) return;
  const id = 'err-' + name; document.getElementById(id)?.remove();
  if (!text) { i.removeAttribute('aria-invalid'); i.removeAttribute('aria-describedby'); return; }
  const e = Object.assign(document.createElement('span'), { className: 'err', id, textContent: text });
  i.setAttribute('aria-invalid', 'true'); i.setAttribute('aria-describedby', id); i.closest('label').insertAdjacentElement('beforeend', e);
}
// A photo leaves the phone smaller, as a plain JPEG: quicker to send, and without the place it was taken.
async function small(file) {
  const p = await createImageBitmap(file, { imageOrientation: 'from-image' });
  const c = document.createElement('canvas'), k = Math.min(1, 1600 / Math.max(p.width, p.height));
  c.width = Math.round(p.width * k); c.height = Math.round(p.height * k);
  const x = c.getContext('2d'); x.fillStyle = '#fff'; x.fillRect(0, 0, c.width, c.height); x.drawImage(p, 0, 0, c.width, c.height);
  for (const q of [0.85, 0.7, 0.5, 0.3]) { const s = c.toDataURL('image/jpeg', q).split(',')[1]; if (s.length < 1300000) return s; }
  throw new Error('too big');
}
f.addEventListener('input', (e) => wrong(e.target.name, ''));
f.addEventListener('submit', async (ev) => {
  ev.preventDefault(); said.textContent = ''; button.disabled = true;
  const b = { token: new FormData(f).get('cf-turnstile-response') };
  for (const i of f.elements) if (i.name && i.type !== 'file' && i.name !== 'cf-turnstile-response') { b[i.name] = i.type === 'checkbox' ? i.checked : i.value; wrong(i.name, ''); }
  const file = f.elements.photo.files[0]; wrong('photo', '');
  if (file) try { b.photo = await small(file); } catch {
    wrong('photo', 'We can’t read this photo. Try another one'); said.textContent = 'Have a look at the fields in red.'; f.elements.photo.focus(); button.disabled = false; return;
  }
  try {
    const r = await fetch('/api/event-submissions', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(b) });
    const j = await r.json().catch(() => ({}));
    if (r.ok && j.ok) { const d = document.getElementById('done'); f.hidden = true; d.hidden = false; d.focus(); scrollTo(0, 0); return; }
    if (j.problems) {
      for (const [k, v] of Object.entries(j.problems)) wrong(k, v);
      said.textContent = 'Have a look at the fields in red.'; f.querySelector('[aria-invalid=true]')?.focus();
    } else { said.textContent = WORDS[j.error] || 'It didn’t go through. Try again.'; window.turnstile?.reset(); }
  } catch { said.textContent = 'You seem to be offline. What you typed is still here.'; }
  button.disabled = false;
});
`;
const SCRIPT_HASH = crypto.createHash('sha256').update(SCRIPT).digest('base64');

function formPage(key) {
  const options = (list) => list.map(([v, n]) => `<option value="${esc(v)}">${esc(n)}</option>`).join('');
  const countries = COUNTRIES.map((c) => [c, countryName(c)]).sort((a, b) => a[1].localeCompare(b[1], 'en'));
  const form = `<form id="add" novalidate>
<label>Name of the event<input name="title" maxlength="120" required></label>
<div class="two"><label>First day<input type="date" name="startDate" required></label><label>Last day <small>optional</small><input type="date" name="endDate"></label></div>
<div class="two"><label>Starts at <small>optional, local time</small><input type="time" name="startTime"></label><label>Ends at <small>optional</small><input type="time" name="endTime"></label></div>
<div class="two"><label>Resort or town<input name="locality" maxlength="120" required></label><label>Country<select name="country" required><option value="">Choose…</option>${options(countries)}</select></label></div>
<h2>Tell us more</h2><p>All optional. The more we know, the sooner it’s up.</p>
<label>What happens<textarea name="description" maxlength="1500"></textarea></label>
<div class="two"><label>What kind<select name="category"><option value="">Choose…</option>${options(CATEGORIES.map((c) => [c, CATEGORY_NAMES[c]]))}</select></label><label>Venue <small>bar, slope, hotel</small><input name="venue" maxlength="120"></label></div>
<div class="two"><label>Organizer<input name="organizer" maxlength="120" autocomplete="organization"></label><label>Website or tickets<input name="url" maxlength="500" inputmode="url" autocapitalize="none"></label></div>
<div class="two"><label>Price<input name="price" maxlength="60"></label><label class="tick"><input type="checkbox" name="free"><span>It’s free</span></label></div>
<label>Photo <small>one you took or may use; it goes on top of the event</small><input type="file" name="photo" accept="image/jpeg,image/png,image/webp"></label>
<label>Your email <small>only to ask you about this event</small><input type="email" name="email" maxlength="200" autocomplete="email"></label>
<label>Anything else we should know<textarea name="notes" maxlength="1000"></textarea></label>
<label class="tick"><input type="checkbox" name="mine"><span>I’m one of the organizers</span></label>
<label class="tick"><input type="checkbox" name="allowed" required><span>Pistio may use this, and the photo, to list the event</span></label>
<div class="cf-turnstile" data-sitekey="${esc(key)}" data-action="${ACTION}" data-theme="light" data-size="flexible"></div>
<p id="said" role="alert"></p>
<button class="btn btn-glow">Send it</button>
<p><small>We read every event before it’s listed. What you send is deleted after 180 days. <a href="/privacy.html">Privacy</a></small></p>
</form><div id="done" tabindex="-1" hidden><h2>Got it!</h2><p>We’ll check it and, if it fits, skiers will see it in Pistio.</p><p><a class="btn btn-glow" href="/add-event">Add another one</a></p></div>
<script>${SCRIPT}</script><script src="https://challenges.cloudflare.com/turnstile/v0/api.js" async defer></script>`;
  return page({
    title: 'Add a new community event · Pistio', description: 'Tell skiers about a community event: a race, a party, a camp or a festival.', style: STYLE,
    body: `<section class="page-hero add"><div class="stars"></div><div class="wrap"><div class="kicker">Events</div><h1 class="display">Add a new community event.</h1><p>A race, a party, a camp, a festival, open to everyone: tell us and we’ll show it to skiers it fits.</p></div></section>
<article class="wrap doc">${key ? form : '<h2>Not open right now</h2><p>We can’t take events at the moment. Please try again later.</p>'}</article>`,
  });
}
