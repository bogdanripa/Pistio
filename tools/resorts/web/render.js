// The parts of a resort's page that change: made at Cloudflare when the page is asked for (cloudflare/resorts.mjs), so they read
// without JavaScript, and again in the browser every minute. No imports besides the board: build.mjs puts these files together.

import { GOOD_FOR, ago, boardAt, dayName, localAt, stamp, wasWords, weekday, words } from '../../../server/liveboard.js';

export const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
export const TONES = { green: '#14A04B', blue: '#1462D6', red: '#E11B22', black: '#111111', unrated: '#7B8794' };
const cap = (s) => s[0].toUpperCase() + s.slice(1);
export const length = (m) => (m >= 1000 ? `${(m / 1000).toFixed(1)} km` : `${Math.round(m / 10) * 10} m`);
/** "Red slope", "Chairlift". */
export const kindOf = (f) => (f.k === 'lift' ? f.t : f.c === 'unrated' ? 'Slope' : `${cap(f.c)} slope`);
/** "Chairlift · 1.2 km · 340 m up". */
export const facts = (f) => [kindOf(f), f.m >= 50 && length(f.m), f.d >= 20 && `${f.d} m ${f.k === 'lift' ? 'up' : 'down'}`].filter(Boolean).join(' · ');
/** Only what's really a web page gets a link. */
export const web = (u) => (/^https:\/\/[^\s"'<>]+$/.test(u || '') ? u : null);
const hostOf = (u) => u.replace(/^https:\/\/(www\.)?/, '').split(/[/?#]/)[0];

// ---------- the status ----------
/** Whose word it is, and how old. */
export function source(live, now) {
  const s = live.status, who = s.thirdParty || 'the resort';
  if (s.listDay) return `${cap(who)}’s latest list is from ${dayName(s.listDay)}`;
  return s.updatedAt ? `${cap(who)} updated this ${ago(s.updatedAt, now, s.tz)}` : `Read from ${who} ${ago(s.checkedAt, now, s.tz)}`;
}
const tile = (n, what) => `<div class="rz-count${n ? '' : ' none'}"><b>${n ? `${n.open}<i>/${n.total}</i>` : '–'}</b><span>${what}</span></div>`;
/** The big numbers under the name. */
export function headHtml(live, now) {
  const b = boardAt(live, now), s = live?.status, last = b.mode === 'last';
  if (b.mode === 'none') return `<p class="rz-chip off">No live status right now</p><p class="rz-source">The map and the lists below are still good.</p>`;
  const chip = b.mode === 'now' && s.listDay ? `<p class="rz-chip off">List of ${esc(dayName(s.listDay))}</p>` : b.mode === 'now' ? '<p class="rz-chip"><i></i>Live</p>' : b.mode === 'night' ? `<p class="rz-chip night">Lifts open at ${esc(b.opens)}</p>` : `<p class="rz-chip off">Last known: ${esc(stamp(s.checkedAt, s.tz))}</p>`;
  const link = web(s.source), old = live.copy && now - live.now > 600;
  // At night "0 of 8" would only look like bad news.
  const tiles = b.mode === 'night' ? '' : ['lift', 'slope'].filter((k) => s.items.some((i) => i.kind === k)).map((k) => tile(b[`${k}s`], `${k}s ${last ? 'were ' : ''}open`)).join('');
  return `${chip}${tiles && `<div class="rz-counts${last ? ' old' : ''}">${tiles}</div>`}
<p class="rz-source">${last ? 'We don’t know what’s open right now.' : `${esc(source(live, now))}.`}${old ? ' Our live updates are paused right now.' : ''}${link ? ` <a href="${esc(link)}" rel="noopener">${esc(hostOf(link))}</a>` : ''}</p>`;
}
/** The top of a resort whose board we don't read (meta.quiet): what's on its map, and where its own status is. */
export function quietHead(meta) {
  const site = web(meta.site), tile = (n, what) => (n ? `<div class="rz-count"><b>${n}</b><span>${what}</span></div>` : '');
  return `<p class="rz-chip off">No live status here yet</p><div class="rz-counts">${tile(meta.lifts, 'lifts on the map')}${tile(meta.slopes, 'slopes on the map')}</div>
${site ? `<p class="rz-source">What’s open today is on the resort’s own site.</p><a class="btn btn-glow rz-site" href="${esc(site)}" rel="noopener">${esc(hostOf(site))}</a>` : '<p class="rz-source">We don’t know what’s open today.</p>'}`;
}
/** One sentence for people and robots who read only the top: "5 of 11 lifts and 5 of 8 slopes are open (Read from the resort 4 min ago)." */
export function sentence(live, now, name) {
  const b = boardAt(live, now);
  if (b.mode === 'none') return null;
  const n = [b.lifts && `${b.lifts.open} of ${b.lifts.total} lifts`, b.slopes && `${b.slopes.open} of ${b.slopes.total} slopes`].filter(Boolean).join(' and ');
  if (b.mode === 'night') return `The lifts of ${name} are closed now and open at ${b.opens}.`;
  if (b.mode === 'last') return n ? `Last known status of ${name}: ${n} open on ${stamp(live.status.checkedAt, live.status.tz)}.` : null;
  return n ? `${n} are open in ${name}. ${source(live, now)}.` : null;
}

const LIFT_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 6.5 21 3M12 5v5M6.5 10h11a1.5 1.5 0 0 1 1.5 1.5V17a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3v-5.5A1.5 1.5 0 0 1 6.5 10ZM5 15h14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>';
/** A slope's number on its colour, or a lift's sign. */
export function badge(f, name = f?.n || '') {
  if (!f || f.k === 'lift') return `<span class="rz-badge lift">${LIFT_ICON}</span>`;
  const no = name.match(/^(\d{1,3}[a-z]?)\b/i)?.[1] || '';
  return `<span class="rz-badge" style="background:${TONES[f.c]}">${esc(no)}</span>`;
}
const SHOWN = 8;
function rows(list, what, open) {
  const all = list.join('');
  if (list.length <= SHOWN + 2) return `<ul class="rz-rows">${all}</ul>`;
  return `<ul class="rz-rows">${list.slice(0, SHOWN).join('')}</ul><details class="rz-more" data-more="${what}"${open ? ' open' : ''}><summary><span class="more">Show all ${list.length} ${what}</span><span class="less">Show fewer</span></summary><ul class="rz-rows">${list.slice(SHOWN).join('')}</ul></details>`;
}
const row = (at, icon, name, small, state) => {
  const inside = `${icon}<span class="rz-name"><b>${esc(name)}</b>${small ? `<small>${esc(small)}</small>` : ''}</span>${state || ''}`;
  return `<li>${at ? `<a href="${esc(at)}">${inside}</a>` : `<div>${inside}</div>`}</li>`;
};
/** The lists of lifts and slopes: the resort's own lines when there are any, else what our map has. [opened]: the lists shown in full. */
export function listsHtml(meta, live, now, opened = []) {
  const b = boardAt(live, now), by = new Map();
  for (const f of meta.features) for (const id of f.ids) by.set(id, f);
  const at = (f) => (f ? `/resorts/${meta.slug}/${f.s}/` : null);
  const part = (kind) => {
    const what = kind === 'lift' ? 'lifts' : 'slopes', board = b.items.filter((i) => i.kind === kind), own = meta.features.filter((f) => f.k === kind && f.n);
    const lines = board.length ? board.map((i) => {
      const f = i.ways.map((w) => by.get(w)).find(Boolean), last = b.mode === 'last';
      return row(at(f), badge(f || { k: kind, c: 'unrated' }, i.name), i.name, f ? facts(f) : null, `<span class="rz-state ${last ? 'old' : i.now || 'unknown'}">${esc(last ? wasWords(i) : words(i, now))}</span>`);
    }) : own.toSorted((x, y) => y.m - x.m).map((f) => row(at(f), badge(f), f.n, facts(f)));
    return lines.length ? `<section class="rz-part" id="${what}"><h2>${cap(what)}</h2>${rows(lines, what, opened.includes(what))}</section>` : '';
  };
  return part('lift') + part('slope');
}

// ---------- weather ----------
const SKY = {
  sun: '<circle cx="12" cy="12" r="5" fill="#FFB300"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2" stroke="#FFB300" stroke-width="2.2" stroke-linecap="round"/>',
  partly: '<circle cx="9" cy="9" r="4.5" fill="#FFB300"/><path d="M8 20h9a4 4 0 0 0 .5-7.97A5.5 5.5 0 0 0 7 12.5 3.8 3.8 0 0 0 8 20Z" fill="#8FA3C8"/>',
  cloud: '<path d="M7 19h10a4.5 4.5 0 0 0 .6-8.96A6 6 0 0 0 6 11 4 4 0 0 0 7 19Z" fill="#8FA3C8"/>',
  fog: '<path d="M4 8h16M6 12h14M3 16h15" stroke="#8FA3C8" stroke-width="2.4" stroke-linecap="round"/>',
  rain: '<path d="M7 14h10a4 4 0 0 0 .5-7.97A5.5 5.5 0 0 0 7 6.5 3.8 3.8 0 0 0 7 14Z" fill="#8FA3C8"/><path d="M8 17l-1 4M13 17l-1 4M18 17l-1 4" stroke="#1450E0" stroke-width="2" stroke-linecap="round"/>',
  snow: '<path d="M7 13h10a4 4 0 0 0 .5-7.97A5.5 5.5 0 0 0 7 5.5 3.8 3.8 0 0 0 7 13Z" fill="#8FA3C8"/><g fill="#00AFA6"><circle cx="8" cy="17" r="1.5"/><circle cx="13" cy="19.5" r="1.5"/><circle cx="17" cy="16.5" r="1.5"/></g>',
  storm: '<path d="M7 13h10a4 4 0 0 0 .5-7.97A5.5 5.5 0 0 0 7 5.5 3.8 3.8 0 0 0 7 13Z" fill="#6B7DA6"/><path d="M13 13l-3 5h4l-2 4" stroke="#FFB300" stroke-width="2" fill="none" stroke-linejoin="round"/>',
};
const skyOf = (c) => (c === null || c === undefined ? null : c <= 1 ? ['sun', c ? 'Mostly sunny' : 'Sunny'] : c === 2 ? ['partly', 'Partly cloudy'] : c === 3 ? ['cloud', 'Cloudy'] : c <= 48 ? ['fog', 'Fog'] : (c >= 71 && c <= 77) || c === 85 || c === 86 ? ['snow', 'Snow'] : c >= 95 ? ['storm', 'Thunderstorm'] : ['rain', 'Rain']);
export const sky = (c) => { const s = skyOf(c); return s ? `<svg viewBox="0 0 24 24" role="img" aria-label="${s[1]}">${SKY[s[0]]}</svg>` : ''; };
/** A small sun and the day's hours of it, as in the apps. */
const sunHours = (h) => small('sun', SKY.sun, `${h} h of sun`, `${h} h`);
const FLAKE = '<path d="M12 2v20M3.3 7l17.4 10M3.3 17L20.7 7M9 3.5l3 3 3-3M9 20.5l3-3 3 3M3 11l4.1-1.1L6 5.8M21 13l-4.1 1.1 1.1 4.1M3 13l4.1 1.1L6 18.2M21 11l-4.1-1.1L18 5.8" fill="none" stroke="#0045FB" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/>';
/** ... or a snowflake and the new snow: "7 cm". */
const newSnow = (cm) => small('snow', FLAKE, `${cm} cm of snow`, `${cm} cm`);
const small = (kind, icon, spoken, text) => `<span class="rz-mini rz-${kind}" role="img" aria-label="${spoken}"><svg viewBox="0 0 24 24" aria-hidden="true">${icon}</svg>${text}</span>`;
const deg = (v) => `${Math.round(v) || 0}°`;
export function weatherHtml(live, now, tz) {
  const w = live?.weather;
  if (!w) return '';
  const today = localAt(now, tz).day, days = (w.days || []).filter((d) => d.day >= today && d.hiC !== null && d.loC !== null), fresh = now - w.at < GOOD_FOR;
  if (!days.length) return '';
  const spots = fresh ? [['Top', w.top], ['Middle', w.mid], ['Bottom', w.base]].filter(([, p]) => p && p.tempC !== null) : [];
  return `<section class="rz-part" id="weather"><h2>Weather</h2>
${spots.length ? `<div class="rz-spots">${spots.map(([n, p]) => `<div>${sky(p.code)}<b>${deg(p.tempC)}</b><span>${n}${p.alt === null ? '' : ` · ${p.alt} m`}</span>${p.windKmh >= 25 ? `<span>Wind ${Math.round(p.windKmh)} km/h</span>` : ''}</div>`).join('')}</div>` : ''}
<ol class="rz-days">${days.map((d) => `<li><b>${d.day === today ? 'Today' : weekday(d.day)}</b>${sky(d.code)}<span>${deg(d.hiC)} <i>${deg(d.loC)}</i></span><small>${d.snowCm >= 1 ? newSnow(Math.round(d.snowCm)) : d.sunH >= 1 ? sunHours(Math.round(d.sunH)) : ''}</small></li>`).join('')}</ol>
<p class="rz-fine">${fresh ? '' : `Forecast from ${esc(stamp(w.at, tz))}. `}Weather data by <a href="https://open-meteo.com/" rel="noopener">Open-Meteo.com</a> (CC BY 4).</p></section>`;
}

export function webcamsHtml(live) {
  const cams = (live?.webcams || []).filter((c) => web(c.url)).slice(0, 30);
  if (!cams.length) return '';
  return `<section class="rz-part" id="webcams"><h2>Webcams</h2><ul class="rz-cams">${cams.map((c) => `<li><a href="${esc(c.url)}" target="_blank" rel="noopener"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h10a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2Zm18 1.5v7L17.5 13v-2Z" fill="currentColor"/></svg><span><b>${esc(c.name)}</b><small>${esc([c.alt && `${Math.round(c.alt)} m`, c.source].filter(Boolean).join(' · '))}</small></span></a></li>`).join('')}</ul></section>`;
}

// ---------- all the resorts ----------
/** [all]: GET /api/resorts. What stands beside each name on /resorts/. A copy from long ago says when. */
export function resortLine(r, now, askedAt) {
  if (!r) return { state: 'unknown', text: 'No live status right now' };
  const count = (n, what) => n && `${n.open}/${n.total} ${what}`, both = [count(r.lifts, 'lifts'), count(r.slopes, 'slopes')].filter(Boolean).join(' · ');
  const old = r.mode === 'last' || (r.mode !== 'none' && now - askedAt > GOOD_FOR);
  if (old && both && r.checkedAt) return { state: 'old', text: `${both} open on ${stamp(r.checkedAt, r.tz)}` };
  if (r.mode === 'night') return { state: 'night', text: `Lifts open at ${r.opens}` };
  if (r.mode === 'now' && both) return { state: r.lifts?.open || r.slopes?.open ? 'open' : 'closed', text: `${both} open` };
  return { state: 'unknown', text: 'No live status right now' };
}
export function resortsHtml(meta, all, now) {
  const countries = [...new Set(meta.resorts.map((r) => r.countryName))].sort((a, b) => a.localeCompare(b));
  return countries.map((c) => `<section class="rz-part"><h2>${esc(c)}</h2><ul class="rz-rows rz-resorts">${meta.resorts.filter((r) => r.countryName === c).map((r) => {
    const live = all?.resorts?.[r.id], line = resortLine(live, now, all?.now ?? 0), warm = live && live.tempC !== null && now - all.now < GOOD_FOR;
    return `<li><a href="/resorts/${r.slug}/" data-id="${r.id}"><i class="rz-dot ${line.state}"></i><span class="rz-name"><b>${esc(r.name)}</b><small>${esc(line.text)}</small></span>${warm ? `<span class="rz-temp">${sky(live.code)}${deg(live.tempC)}</span>` : ''}</a></li>`;
  }).join('')}</ul></section>`).join('');
}

/** The resorts with a page but no live status, by country: links for people and robots who don't use the map. */
export function quietHtml(meta) {
  const list = meta.quiet || [], countries = [...new Set(list.map((r) => r.countryName))].sort((a, b) => a.localeCompare(b));
  if (!list.length) return '';
  return `<section class="rz-part" id="more"><h2>Piste maps</h2><p>Map, lifts, slopes and weather, without live status yet.</p>${countries.map((c) => { const own = list.filter((r) => r.countryName === c); return `<details class="rz-land"><summary><b>${esc(c)}</b><span>${own.length}</span></summary><ul class="rz-rows">${own.map((r) => `<li><a href="/resorts/${r.slug}/"><span class="rz-name"><b>${esc(r.name)}</b></span></a></li>`).join('')}</ul></details>`; }).join('')}</section>`;
}

/** What a tap on the map, or the address of one slope or lift, opens. */
export function cardHtml(meta, f, live, now) {
  const b = boardAt(live, now), i = b.items.find((x) => x.ways.some((w) => f.ids.includes(w))), last = b.mode === 'last';
  const state = i ? `<span class="rz-state ${last ? 'old' : i.now || 'unknown'}">${esc(last ? `${wasWords(i)}${i.was && i.was !== 'unknown' ? `, ${stamp(live.status.checkedAt, live.status.tz)}` : ''}` : words(i, now))}</span>` : '';
  return `<div class="rz-card" style="--tone:${f.k === 'lift' ? '#1C2F63' : TONES[f.c]}">${badge(f)}<div><small>${esc(f.n || i ? facts(f) : facts(f).split(' · ').slice(1).join(' · '))}</small><b>${esc(f.n || i?.name || kindOf(f))}</b>${state}</div><button type="button" data-share aria-label="Share"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 15V3.5M7.5 7.5 12 3l4.5 4.5M6 11H5v9.5h14V11h-1" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg><span>Share</span></button><button type="button" class="x" data-close aria-label="Close">×</button></div>`;
}
const PLACES = { food: ['Mountain restaurant', '#8A4B16'], bar: ['Bar or café', '#7A3E9D'], rent: ['Ski rental', '#006B7D'], wc: ['Toilets', '#4A5560'] };
const TOILETS = { flat: 'Toilets at slope level, no stairs', stairs: 'Toilets up or down stairs', yes: 'Has toilets', no: 'No toilets' };
/** A restaurant, bar, ski rental or toilets, after a tap on its badge. */
export function placeHtml(p) {
  const [kind, tone] = PLACES[p.k], more = p.w && !(p.k === 'wc' && p.w === 'yes') ? TOILETS[p.w] : '';
  return `<div class="rz-card" style="--tone:${tone}"><div>${p.n ? `<small>${kind}</small>` : ''}<b>${esc(p.n || kind)}</b>${more ? `<small>${more}</small>` : ''}</div><button type="button" class="x" data-close aria-label="Close">×</button></div>`;
}
/** A ski area without live status, on the map of all of them. [slug]: when it has a page all the same. */
export const otherHtml = (name, where, slug) => `<div class="rz-card" style="--tone:#5B6C99"><div><small>${esc(where)}</small><b>${esc(name)}</b><small>${slug ? 'Piste map, lifts, slopes and weather. No live status yet.' : 'No page yet. Piste map and directions are in the Pistio app.'}</small></div><a class="btn btn-glow" href="${slug ? `/resorts/${slug}/` : '/#download'}">${slug ? 'Open' : 'Get the app'}</a><button type="button" class="x" data-close aria-label="Close">×</button></div>`;
/** The places in a page that are filled in anew: here, and at Cloudflare. */
export const PARTS = ['head', 'weather', 'lists', 'webcams', 'say', 'card'];
export function partsOf(meta, live, now, { way = null, opened = [] } = {}) {
  const said = sentence(live, now, meta.name);
  return { head: meta.quiet ? quietHead(meta) : headHtml(live, now), weather: weatherHtml(live, now, meta.tz), lists: listsHtml(meta, live, now, opened), webcams: webcamsHtml(live), say: said ? `<p>${esc(said)}</p>` : '', card: way ? cardHtml(meta, way, live, now) : '' };
}
