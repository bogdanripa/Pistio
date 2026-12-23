// "Add a new community event": the public form at /add-event (outside /events/, which phones open in the app). Anyone can send
// one, with no account; Cloudflare Turnstile keeps robots out (TURNSTILE_SITE_KEY and TURNSTILE_SECRET; without both the
// form says it's closed). What comes in is a suggestion: staff read it on the staff page and make a draft of it, or not.

import crypto from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { VERSION, html, esc, page } from './eventpages.js';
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
-- From an organizer who signed in at /partners: who, and for a change to a listing, which one. Then data is { event, fields, notes }.
ALTER TABLE event_submissions ADD COLUMN IF NOT EXISTS owner text;
ALTER TABLE event_submissions ADD COLUMN IF NOT EXISTS event_id uuid REFERENCES events(id) ON DELETE CASCADE;
`;
/** Submissions, with the sender's contact, go after this long (site/privacy.html says so). */
export const SUBMISSION_KEPT_S = 180 * 86400;
/** The form makes every photo smaller itself, which also leaves out where it was taken. */
const MAX_PHOTO = 1024 * 1024;
const ACTION = 'add-event';
const VERIFY = 'https://challenges.cloudflare.com/turnstile/v0/siteverify';
const CATEGORY_NAMES = { festival: 'Festival', trip: 'Trip', concert: 'Concert', party: 'Party', race: 'Race', workshop: 'Course or camp', other: 'Something else' };

/** Towns people type that the list of ski areas has under another name (Campiglio Dolomiti di Brenta), or on the wrong side of a border. */
const TOWNS = [
  ['Madonna di Campiglio', 'IT', 46.2297, 10.8267], ['Cervinia', 'IT', 45.9336, 7.6292], ['Canazei', 'IT', 46.4768, 11.7705],
  ['Corvara', 'IT', 46.5504, 11.8737], ['Selva di Val Gardena', 'IT', 46.5550, 11.7570], ['Ortisei', 'IT', 46.5744, 11.6722],
  ['Chamonix', 'FR', 45.9237, 6.8694], ['Val d’Isère', 'FR', 45.4480, 6.9802], ['Tignes', 'FR', 45.4683, 6.9056],
  ['Méribel', 'FR', 45.3967, 6.5656], ['Avoriaz', 'FR', 46.1917, 6.7744], ['Kitzbühel', 'AT', 47.4464, 12.3919],
  ['St. Anton am Arlberg', 'AT', 47.1297, 10.2683], ['Lech', 'AT', 47.2085, 10.1418], ['Ischgl', 'AT', 47.0126, 10.2917],
  ['Saalbach', 'AT', 47.3914, 12.6364], ['Zell am See', 'AT', 47.3235, 12.7969], ['Mayrhofen', 'AT', 47.1667, 11.8667],
  ['Bad Gastein', 'AT', 47.1153, 13.1347], ['Nassfeld', 'AT', 46.5611, 13.2767], ['St. Moritz', 'CH', 46.4908, 9.8355],
  ['Zermatt', 'CH', 46.0207, 7.7491], ['Verbier', 'CH', 46.0964, 7.2286], ['Davos', 'CH', 46.8027, 9.8360],
  ['Grindelwald', 'CH', 46.6242, 8.0414], ['Laax', 'CH', 46.8067, 9.2579], ['Predeal', 'RO', 45.5028, 25.5756],
  ['Bușteni', 'RO', 45.4153, 25.5375], ['Brașov', 'RO', 45.6427, 25.5887], ['Zakopane', 'PL', 49.2992, 19.9496],
  ['Kranjska Gora', 'SI', 46.4845, 13.7857], ['Bukovel', 'UA', 48.3625, 24.4009],
];

let areas = null;
const plain = (s) => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
const placeKey = (name, country) => `${plain(name)} ${country}`;
/** The catalog's ski areas and those towns: find, a place's name and middle by what's typed; json, { resorts: [[name, country, lat, lon]] }, each name once per country. */
function catalog() {
  if (areas) return areas;
  const file = [new URL('./skiareas.tsv', import.meta.url), new URL('../shared/catalog/skiareas.tsv', import.meta.url)].find((f) => existsSync(f));
  const rows = file ? readFileSync(file, 'utf8').trim().split('\n').slice(1).map((l) => l.split('\t')).filter((r) => r[1] && COUNTRIES.includes(r[2])) : [];
  const middle = (a, b) => Number(((Number(a) + Number(b)) / 2).toFixed(4));
  const towns = new Set(TOWNS.map(([name]) => plain(name))); const all = new Map();
  for (const [, name, country, s, w, n, e] of rows) if (!towns.has(plain(name)) && !all.has(placeKey(name, country))) all.set(placeKey(name, country), [name, country, middle(s, n), middle(w, e)]);
  for (const t of TOWNS) all.set(placeKey(t[0], t[1]), t);
  return (areas = { find: (name, country) => all.get(placeKey(name, country)), json: JSON.stringify({ resorts: [...all.values()] }) });
}

/** Where a listing without a pin is, going by its resort or town; null when that isn't a place we know. */
export function placeOf(d) { const p = d.locality && catalog().find(d.locality, d.country); return p ? { lat: p[2], lon: p[3] } : null; }

/** [name, longest]: the texts of the form. */
const TEXTS = [['title', 120], ['description', 1500], ['venue', 120], ['locality', 120], ['organizer', 120], ['price', 60], ['notes', 1000]];

/** Who should see it, as the sender would like it; staff have the last word. "In" the resort is this close to it. */
const SHOW = ['everyone', 'either', 'both', 'near']; const FROM = ['either', 'both']; const RADII = [25, 50, 100, 200];
export const IN_KM = 25;
const wish = (d) => ({ everyone: { everyone: true }, either: { any: [{ home: [d.showFrom] }, { within: IN_KM }] }, both: { all: [{ home: [d.showFrom] }, { within: IN_KM }] }, near: { any: [{ within: d.showKm }] } })[d.show];
/** The same for staff to read; '' when they left it to us. */
export function wishText(d) {
  const from = d.showFrom && `Skiers from ${countryName(d.showFrom)}`;
  return { everyone: 'Everyone', either: `${from}, and everyone in ${d.locality}`, both: `${from} while they’re in ${d.locality}`, near: `Skiers within ${d.showKm} km` }[d.show] || '';
}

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
  if (SHOW.includes(b?.show)) {
    data.show = b.show;
    if (FROM.includes(b.show)) { if (isCountry(b.showFrom)) data.showFrom = b.showFrom; else problems.showFrom = 'Choose a country'; }
    if (b.show === 'near') data.showKm = RADII.includes(Number(b.showKm)) ? Number(b.showKm) : 100;
  }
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

/** What a resort or town says about where an event is: its name as we write it, the time zone when its country has one, and its middle when we know it. */
export function located(d) {
  let zones = []; const place = catalog().find(d.locality, d.country);
  try { const l = new Intl.Locale(`und-${d.country}`); zones = l.getTimeZones?.() ?? l.timeZones ?? []; } catch { /* left empty */ }
  return { locality: place?.[0] ?? d.locality, tz: zones.length === 1 ? zones[0] : undefined, pin: place && { lat: place[2], lon: place[3] } };
}

/** A draft from a submission. The Romanian text, and the time zone where a country has several, are for staff to add. */
export const draftOf = (d) => cleanEvent({ ...d, ...located(d), title: { en: d.title }, description: d.description ? { en: d.description } : undefined, audience: wish(d) }).data;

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
    'GET /add-event': async (req, _me, _p, res) => {
      const from = req.headers['cf-ipcountry']; // a first answer to "skiers from"; not kept
      html(res, 200, formPage(siteKey(), isCountry(from) ? from : ''), {
        script: "'self' 'sha256-" + SCRIPT_HASH + "' https://challenges.cloudflare.com", connect: "'self'", cache: 'no-cache', more: '; frame-src https://challenges.cloudflare.com',
      });
      return RAW;
    },
    // For the suggestions under "Resort or town"; changes with a new list of ski areas, so with a deploy.
    'GET /api/resort-names': async (_req, _me, _p, res) => {
      res.writeHead(200, { 'content-type': 'application/json', 'cache-control': 'public, max-age=86400' }); res.end(catalog().json);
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
      notifyAdmin(`New community event to look at: ${data.title}\n${data.startDate} · ${data.locality}, ${countryName(data.country)}\nhttps://pistioapp.com/admin/events/`).catch(() => {});
      return { ok: true };
    },
  };
  return { routes, open: new Set(Object.keys(routes)), purge: (t = now()) => q('DELETE FROM event_submissions WHERE at < $1', [t - SUBMISSION_KEPT_S]) };
}

// --- The page --------------------------------------------------------------------------------------------------------

const STYLE = `html{background:var(--night)}#add>p:last-child{line-height:1.5}#done{scroll-margin-top:120px}.add h1{font-size:clamp(40px,8vw,80px)}#add{display:grid;gap:18px;margin:0}#add h2{margin:18px 0 0}#add>p{margin:0}
#said{font-weight:800;color:#a32108}#said:empty{display:none}#add>button{justify-self:start;border:0;cursor:pointer;font-family:inherit;min-height:52px}#add>button[disabled]{opacity:.6}@media(max-width:560px){#add>button{justify-self:stretch;justify-content:center}}`;

const SCRIPT = `
const f = document.getElementById('add'), said = document.getElementById('said'), button = f.querySelector('button');
const WORDS = { too_many_requests: 'That’s a lot of events in one hour. Try again later.', not_human: 'The check that you’re a person didn’t go through. Try it again.', check_unavailable: 'We couldn’t check that you’re a person. Try again in a minute.', closed: 'We can’t take events right now. Try again later.' };
function wrong(name, text) {
  const i = f.elements[name]; if (!i || !i.closest) return;
  const id = 'err-' + name; document.getElementById(id)?.remove();
  if (!text) { i.removeAttribute('aria-invalid'); i.removeAttribute('aria-describedby'); return; }
  const e = Object.assign(document.createElement('span'), { className: 'err', id, textContent: text });
  i.setAttribute('aria-invalid', 'true'); i.setAttribute('aria-describedby', id); i.closest('.field, .tick, .snap').insertAdjacentElement('beforeend', e);
}
const F = window.PistioForms, unreadable = () => wrong('photo', 'We can’t read this photo. Try another one');
F.suggestResorts(f.elements.locality, f.elements.country); F.finishAddress(f.elements.url);
const pic = F.photoField(f.querySelector('.snap'), (p) => p === undefined ? unreadable() : wrong('photo', ''));
// "Who should see it?" in the words of what's typed above.
const from = f.elements.showFrom; let own = false;
function who() {
  const v = f.elements.show.value, name = (s) => s.value && s.selectedOptions[0].textContent;
  if (!own) from.value = from.dataset.guess || f.elements.country.value;
  document.querySelectorAll('[data-from]').forEach((x) => { x.textContent = name(from) || 'one country'; });
  document.querySelectorAll('[data-place]').forEach((x) => { x.textContent = f.elements.locality.value.trim() || 'the resort'; });
  for (const [id, on] of [['showFromPart', v === 'either' || v === 'both'], ['showKmPart', v === 'near']]) {
    const part = document.getElementById(id), chosen = f.querySelector('[name=show]:checked').closest('.tick');
    part.hidden = !on; if (on && chosen.nextElementSibling !== part) chosen.after(part);
  }
}
from.addEventListener('change', () => { own = true; }); f.addEventListener('input', who); f.addEventListener('change', who); who();
f.elements.free.addEventListener('change', (e) => { f.elements.price.disabled = e.target.checked; f.elements.price.placeholder = e.target.checked ? '' : '50 lei'; });
f.addEventListener('input', (e) => { wrong(e.target.name, ''); if (!f.querySelector('.err')) said.textContent = ''; });
f.addEventListener('submit', async (ev) => {
  ev.preventDefault(); said.textContent = ''; button.disabled = true;
  const b = { token: new FormData(f).get('cf-turnstile-response') };
  for (const i of f.elements) if (i.name && i.type !== 'file' && i.name !== 'cf-turnstile-response') {
    if (i.type === 'radio' && !i.checked) continue;
    b[i.name] = i.type === 'checkbox' ? i.checked : i.value; wrong(i.name, '');
  }
  try { b.photo = (await pic.photo())?.base64; } catch {
    unreadable(); said.textContent = 'Have a look at the fields in red.'; f.elements.photo.focus(); button.disabled = false; return;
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

/** One field: its name, a hint beside it, and the control. */
const field = (name, control, hint = '') => `<label class="field"><span class="name">${name}${hint && ` <small>${hint}</small>`}</span>${control}</label>`;
const tick = (name, text, more = '') => `<label class="tick"><input type="checkbox" name="${name}"${more}><span>${text}</span></label>`;

function formPage(key, from) {
  const options = (list) => list.map(([v, n]) => `<option value="${esc(v)}">${esc(n)}</option>`).join('');
  const countries = COUNTRIES.map((c) => [c, countryName(c)]).sort((a, b) => a[1].localeCompare(b[1], 'en'));
  const form = `<form id="add" novalidate>
${field('Name of the event', '<input name="title" maxlength="120" required placeholder="Night race under the lights">')}
<div class="row">${field('First day', '<input type="date" name="startDate" required>')}${field('Last day', '<input type="date" name="endDate">', 'optional')}</div>
<div class="row pair">${field('Starts at', '<input type="time" name="startTime">', 'optional')}${field('Ends at', '<input type="time" name="endTime">', 'optional')}</div>
<div class="row">${field('Resort or town', '<input name="locality" maxlength="120" required placeholder="Start typing, like Sinaia">')}${field('Country', `<select name="country" required><option value="">Choose…</option>${options(countries)}</select>`)}</div>
<h2>Tell us more</h2><p>All optional, except the permission at the end. The more we know, the sooner it’s up.</p>
${field('What happens', '<textarea name="description" maxlength="1500" placeholder="What people will do, who it’s for, what to bring"></textarea>', 'up to 1,500 characters')}
<div class="row">${field('What kind', `<select name="category"><option value="">Choose…</option>${options(CATEGORIES.map((c) => [c, CATEGORY_NAMES[c]]))}</select>`)}${field('Venue', '<input name="venue" maxlength="120" placeholder="The bar at the gondola">', 'bar, slope, hotel')}</div>
<div class="row">${field('Organizer', '<input name="organizer" maxlength="120" autocomplete="organization" placeholder="Club, bar or person">')}${field('Website or tickets', '<input name="url" maxlength="500" inputmode="url" autocapitalize="none" autocomplete="off" spellcheck="false" placeholder="https://">')}</div>
<div class="row">${field('Price', '<input name="price" maxlength="60" placeholder="50 lei">')}${tick('free', 'It’s free')}</div>
<div class="snap"><span class="name" id="photo-name">Photo</span><p class="hint" id="photo-hint">Wide, 1600 × 900 pixels is best (16:9), with what matters in the middle. JPEG, PNG or WebP, any file size: we make it smaller. Only one you took or may use.</p>
<figure hidden><img alt="Your photo, as the app shows it"><figcaption></figcaption></figure>
<div class="buttons"><label class="choose"><span>Add a photo</span><input type="file" name="photo" accept="image/jpeg,image/png,image/webp" aria-labelledby="photo-name" aria-describedby="photo-hint"></label><button type="button" class="drop" hidden>Remove</button></div></div>
<fieldset id="show"><legend>Who should see it?</legend><p class="hint">Your suggestion. We have the last word.</p>
${[['', 'You choose for me'], ['everyone', 'All skiers in Pistio'], ['either', 'Skiers from <b data-from>one country</b>, and everyone in <b data-place>the resort</b>'], ['both', 'Skiers from <b data-from>one country</b>, but only while they’re in <b data-place>the resort</b>'], ['near', 'Skiers close to the event, wherever they’re from']]
    .map(([v, t]) => `<label class="tick"><input type="radio" name="show" value="${v}"${v ? '' : ' checked'}><span>${t}</span></label>`).join('\n')}
<div class="more" id="showFromPart" hidden>${field('Skiers from', `<select name="showFrom" data-guess="${esc(from)}"><option value="">Choose…</option>${options(countries)}</select>`)}</div>
<div class="more" id="showKmPart" hidden>${field('How close', `<select name="showKm">${options(RADII.map((k) => [k, `Up to ${k} km away`])).replace('value="100"', 'value="100" selected')}</select>`)}</div></fieldset>
${field('Your email', '<input type="email" name="email" maxlength="200" autocomplete="email" placeholder="you@example.com">', 'only about this event. Organizers: a Google address lets you manage it at pistioapp.com/partners')}
${field('Anything else we should know', '<textarea name="notes" maxlength="1000"></textarea>')}
<div>${tick('mine', 'I’m one of the organizers')}
${tick('allowed', 'Pistio may use this, and the photo, to list the event', ' required')}</div>
<div class="cf-turnstile" data-sitekey="${esc(key)}" data-action="${ACTION}" data-theme="light" data-size="flexible"></div>
<p id="said" role="alert"></p>
<button class="btn btn-glow">Send it</button>
<p><small>We read every event before it’s listed. What you send is deleted after 180 days. <a href="/privacy.html">Privacy</a></small></p>
</form><div id="done" tabindex="-1" hidden><h2>Got it!</h2><p>We’ll check it and, if it fits, skiers will see it in Pistio.</p><p>Is it your event? Once it’s listed, <a href="/partners/">manage it and write to everyone going</a>.</p><p><a class="btn btn-glow" href="/add-event">Add another one</a></p></div>
<script src="/forms.js?v=${VERSION}"></script><script>${SCRIPT}</script><script src="https://challenges.cloudflare.com/turnstile/v0/api.js" async defer></script>`;
  return page({
    title: 'Add a new community event · Pistio', description: 'Tell skiers about a community event: a race, a party, a camp or a festival.', style: STYLE, late: `<link rel="stylesheet" href="/forms.css?v=${VERSION}">\n`,
    body: `<section class="page-hero add"><div class="stars"></div><div class="wrap"><div class="kicker">Events</div><h1 class="display">Add a new community event.</h1><p>A race, a party, a camp, a festival, open to everyone: tell us and we’ll show it to skiers it fits. Organize events yourself? <a href="/partners/">Use the organizer pages</a>.</p></div></section>
<article class="wrap doc">${key ? form : '<h2>Not open right now</h2><p>We can’t take events at the moment. Please try again later.</p>'}</article>`,
  });
}
