// The rules of Events, with no database and no network: what a listing must have, when it starts and ends, who it is
// for, and when its reminder is due. The apps have the same rules in shared/…/events; both are tested on the cases in
// shared/src/jvmTest/resources/event-rules.json.

/** ISO 3166-1 alpha-2, plus XK (Kosovo). */
export const COUNTRIES = ('AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ '
  + 'CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH '
  + 'GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB '
  + 'LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM '
  + 'PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG '
  + 'TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS XK YE YT ZA ZM ZW').split(' ');
const COUNTRY_SET = new Set(COUNTRIES);
export const isCountry = (c) => COUNTRY_SET.has(c);
export const countryName = (code, lang = 'en') => new Intl.DisplayNames([lang], { type: 'region' }).of(code);

export const CATEGORIES = ['festival', 'trip', 'concert', 'party', 'race', 'workshop', 'other'];
export const AVAILABILITY = ['unknown', 'available', 'soldOut'];
export const LANGUAGES = ['en', 'ro'];

const finite = (v) => typeof v === 'number' && Number.isFinite(v);

// --- Time ------------------------------------------------------------------------------------------------------------

const DATE = /^(\d{4})-(\d\d)-(\d\d)$/;
const TIME = /^([01]\d|2[0-3]):([0-5]\d)$/;

export function isDate(s) {
  const m = DATE.exec(s ?? '');
  return !!m && new Date(Date.UTC(+m[1], +m[2] - 1, +m[3])).toISOString().slice(0, 10) === s;
}
export const isTime = (s) => TIME.test(s ?? '');
export const isZone = (tz) => {
  if (typeof tz !== 'string' || !/^[A-Za-z]+\/[A-Za-z0-9_+\-/]+$/.test(tz)) return false;
  try { new Intl.DateTimeFormat('en', { timeZone: tz }); return true; } catch { return false; }
};
export const addDays = (date, n) => new Date(Date.parse(`${date}T00:00:00Z`) + n * 86400e3).toISOString().slice(0, 10);

const formats = new Map();
/** { date: '2027-03-13', time: '19:05' } in [tz] at [t] (epoch s). */
export function localParts(t, tz) {
  if (!formats.has(tz)) {
    formats.set(tz, new Intl.DateTimeFormat('en-CA', { timeZone: tz, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit',
      hour: '2-digit', minute: '2-digit', second: '2-digit' }));
  }
  const p = Object.fromEntries(formats.get(tz).formatToParts(new Date(t * 1000)).map((x) => [x.type, x.value]));
  return { date: `${p.year}-${p.month}-${p.day}`, time: `${p.hour}:${p.minute}`, second: p.second };
}

/** Seconds east of UTC in [tz] at [t]. */
function offset(t, tz) {
  const p = localParts(t, tz);
  return Math.round(Date.parse(`${p.date}T${p.time}:${p.second}Z`) / 1000 - Math.floor(t));
}

/** The instant (epoch s) of a local date and time. A time the clocks skip moves on by the hour skipped; one that comes twice is the first. */
export function instant(date, time, tz) {
  const local = Date.parse(`${date}T${time}:00Z`) / 1000;
  const before = offset(local - 86400, tz); const after = offset(local + 86400, tz);
  if (offset(local - before, tz) === before) return local - before;
  if (offset(local - after, tz) === after) return local - after;
  return local - before;
}

/** Start and end as instants. Without an end time an event includes its whole last day, up to the next local midnight. */
export function interval(d) {
  const endDate = d.endDate || d.startDate;
  return {
    startsAt: instant(d.startDate, d.startTime || '00:00', d.tz),
    endsAt: d.endTime ? instant(endDate, d.endTime, d.tz) : instant(addDays(endDate, 1), '00:00', d.tz),
  };
}

/** Until when a listing is offered to people who haven't saved it: over several days, its end; else its start, or the end of its day when the start hour isn't known. */
export const discoverableUntil = (d) => (isMultiDay(d) ? interval(d).endsAt : d.startTime ? interval(d).startsAt : instant(addDays(d.startDate, 1), '00:00', d.tz));

/** Several days (a festival, a trip), as opposed to one evening that ends after midnight. */
export function isMultiDay(d) {
  if (!d.endDate || d.endDate === d.startDate) return false;
  const { startsAt, endsAt } = interval(d);
  return !(d.startTime && d.endTime && endsAt - startsAt < 86400);
}

/** 21:00 to 8:00 where the recipient is: nothing routine goes out. */
export const QUIET_FROM = 21;
export const QUIET_TO = 8;
export function isQuiet(t, tz) {
  const h = Number(localParts(t, tz).time.slice(0, 2));
  return h >= QUIET_FROM || h < QUIET_TO;
}

/**
 * When someone in [tz] is reminded, { at, until } (epoch s); after `until` it's too late to be useful.
 * Several days: a week before, at 10:00. One date without an hour: the day before, at 10:00. A start hour: an hour before,
 * or the evening before the quiet hours when that hour is in them. Days are the venue's calendar, hours the recipient's.
 */
export function reminder(d, tz) {
  const day = (n) => { const date = addDays(d.startDate, n); return { at: instant(date, '10:00', tz), until: instant(date, '20:00', tz) }; };
  if (isMultiDay(d)) return day(-7);
  if (!d.startTime) return day(-1);
  const { startsAt } = interval(d);
  const at = startsAt - 3600;
  if (!isQuiet(at, tz)) return { at, until: startsAt - 600 };
  const p = localParts(at, tz);
  const date = Number(p.time.slice(0, 2)) < QUIET_TO ? addDays(p.date, -1) : p.date;
  return { at: instant(date, '20:00', tz), until: instant(date, '21:00', tz) };
}

// --- Audience --------------------------------------------------------------------------------------------------------

const EARTH_M = 6_371_008.8;
export function distanceM(a, b) {
  const r = Math.PI / 180; const la = a.lat * r; const lb = b.lat * r; const dLa = lb - la; const dLo = (b.lon - a.lon) * r;
  const h = Math.sin(dLa / 2) ** 2 + Math.cos(la) * Math.cos(lb) * Math.sin(dLo / 2) ** 2;
  return 2 * EARTH_M * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
}

/**
 * What's wrong with a rule, or null. A rule is { everyone: true }, { any: [conditions] } or { all: [conditions] }; a condition is
 * { home: ['RO'] }, { current: ['RO'] } or { within: 100 } (km from the pin).
 */
export function audienceProblem(rule, pin) {
  const only = (o) => { const k = o && typeof o === 'object' && !Array.isArray(o) ? Object.keys(o) : []; return k.length === 1 ? k[0] : null; };
  const kind = only(rule);
  if (kind === 'everyone' && rule.everyone === true) return null;
  if (kind !== 'any' && kind !== 'all') return 'Choose who the event is for';
  const list = rule[kind];
  if (!Array.isArray(list) || !list.length || list.length > 20) return 'Add at least one condition';
  for (const c of list) {
    const k = only(c); const v = c?.[k];
    if (k === 'home' || k === 'current') { if (!Array.isArray(v) || !v.length || !v.every(isCountry)) return 'Choose at least one country'; }
    else if (k !== 'within') return 'Unknown condition';
    else if (!pin) return 'A distance needs a map pin';
    else if (!finite(v) || v <= 0 || v > 20000) return 'The distance must be a number of km';
  }
  return null;
}

/**
 * 'yes', 'no' or 'unknown'. [who]: { home: 'RO' | null, current: ['RO'] (every country they may be in; [] when unknown),
 * at: { lat, lon, accuracyM } | null }. Only 'yes' counts, and a rule that isn't valid is for nobody.
 */
export function matches(rule, who, pin) {
  if (audienceProblem(rule, pin)) return 'no';
  if (rule.everyone) return 'yes';
  const test = (r) => {
    if (r.home) return !who.home ? 'unknown' : r.home.includes(who.home) ? 'yes' : 'no';
    if (r.current) {
      const inside = (who.current || []).filter((c) => r.current.includes(c)).length;
      return !who.current?.length ? 'unknown' : inside === who.current.length ? 'yes' : inside ? 'unknown' : 'no';
    }
    if (!who.at) return 'unknown';
    const m = distanceM(who.at, pin); const a = Math.max(0, who.at.accuracyM || 0);
    return m + a < r.within * 1000 ? 'yes' : m - a >= r.within * 1000 ? 'no' : 'unknown';
  };
  const all = (rule.any || rule.all).map(test);
  if (rule.any) return all.includes('yes') ? 'yes' : all.includes('unknown') ? 'unknown' : 'no';
  return all.includes('no') ? 'no' : all.includes('unknown') ? 'unknown' : 'yes';
}

/** The rule in plain words, for the staff page: "Home country is Romania, or in Romania when opening Pistio". */
export function audienceSummary(rule, pin) {
  if (audienceProblem(rule, pin)) return 'Nobody yet';
  const list = (codes) => new Intl.ListFormat('en', { type: 'disjunction' }).format(codes.map((c) => countryName(c)));
  if (rule.everyone) return 'Everyone';
  const say = (r) => (r.home ? `home country is ${list(r.home)}` : r.current ? `in ${list(r.current)} when opening Pistio` : `less than ${r.within} km from the venue`);
  const s = (rule.any || rule.all).map(say).join(rule.any ? ', or ' : ', and ');
  return s[0].toUpperCase() + s.slice(1);
}

// --- A listing -------------------------------------------------------------------------------------------------------

const text = (v, max) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : undefined);
const both = (v, max) => {
  const out = Object.fromEntries(LANGUAGES.map((l) => [l, text(v?.[l], max)]).filter(([, t]) => t));
  return Object.keys(out).length ? out : undefined;
};

/** An https page on a public host, or null. */
export function externalUrl(s) {
  try {
    const u = new URL(s);
    return u.protocol === 'https:' && !u.username && !u.password && /^[a-z0-9.-]+\.[a-z]{2,}$/i.test(u.hostname) && u.href.length <= 500 ? u.href : null;
  } catch { return null; }
}

export function cleanPin(p) {
  const lat = p?.lat; const lon = p?.lon;
  return finite(lat) && finite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && !(lat === 0 && lon === 0) ? { lat, lon } : null;
}

/**
 * What staff typed, cleaned: { data, problems }. problems is { field: what's wrong }; a listing with any stays a draft.
 */
export function cleanEvent(b = {}) {
  const problems = {};
  const given = (v) => v !== undefined && v !== null && v !== '';
  const data = {
    title: both(b.title, 120), description: both(b.description, 1500), organizer: text(b.organizer, 120),
    category: CATEGORIES.includes(b.category) ? b.category : 'other',
    venue: text(b.venue, 120), locality: text(b.locality, 120), country: isCountry(b.country) ? b.country : undefined,
    tz: isZone(b.tz) ? b.tz : undefined,
    startDate: isDate(b.startDate) ? b.startDate : undefined, startTime: isTime(b.startTime) ? b.startTime : undefined,
    endDate: isDate(b.endDate) ? b.endDate : undefined, endTime: isTime(b.endTime) ? b.endTime : undefined,
    url: given(b.url) ? externalUrl(b.url) ?? undefined : undefined,
    pin: cleanPin(b.pin) ?? undefined,
    free: b.free === true || undefined, price: b.free === true ? undefined : text(b.price, 60),
    availability: AVAILABILITY.includes(b.availability) ? b.availability : 'unknown',
    coverAlt: both(b.coverAlt, 200),
    audience: b.audience && typeof b.audience === 'object' ? b.audience : undefined,
  };
  if (data.endDate === data.startDate) data.endDate = undefined;
  for (const k of Object.keys(data)) if (data[k] === undefined) delete data[k];

  if (!data.title?.en || !data.title?.ro) problems.title = 'Both languages need a title';
  if (!data.description?.en || !data.description?.ro) problems.description = 'Both languages need a description';
  if (!data.organizer) problems.organizer = 'Who organizes it?';
  if (!data.venue && !data.locality) problems.venue = 'A venue or a resort is needed';
  if (!data.country) problems.country = 'Choose the venue’s country';
  if (!data.tz) problems.tz = 'A time zone like Europe/Paris is needed';
  if (!data.startDate) problems.startDate = given(b.startDate) ? 'Not a date' : 'Without a start date it stays a draft';
  for (const k of ['startTime', 'endDate', 'endTime']) if (given(b[k]) && !data[k] && !(k === 'endDate' && b.endDate === data.startDate)) problems[k] = 'Not valid';
  if (given(b.url) && !data.url) problems.url = 'It must be a full https:// address';
  if (b.pin && (given(b.pin.lat) || given(b.pin.lon)) && !data.pin) problems.pin = 'A pin needs a valid latitude and longitude';
  if (data.startDate && data.tz && !problems.endDate && !problems.endTime && !problems.startTime) {
    const { startsAt, endsAt } = interval(data);
    if (endsAt <= startsAt) problems.endDate = 'It ends before it starts';
    else if (data.endTime && !data.startTime && !data.endDate) problems.startTime = 'An end time needs a start time or an end date';
  }
  const who = audienceProblem(data.audience, data.pin);
  if (who) problems.audience = who;
  return { data, problems };
}

/** Changes people who saved the event must hear about. */
const MATERIAL = ['startDate', 'startTime', 'endDate', 'endTime', 'tz', 'venue', 'locality', 'country'];
export const changedFields = (a, b) => [...new Set([...Object.keys(a), ...Object.keys(b)])].filter((k) => JSON.stringify(a[k]) !== JSON.stringify(b[k]));
export const isMaterial = (fields) => fields.some((f) => MATERIAL.includes(f));
export const isReschedule = (fields) => fields.some((f) => ['startDate', 'startTime', 'tz'].includes(f));

export const slugOf = (title, date) => {
  const s = String(title || 'event').normalize('NFKD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60) || 'event';
  const year = date?.slice(0, 4);
  return !year || s.endsWith(year) ? s : `${s}-${year}`;
};

// --- Words -----------------------------------------------------------------------------------------------------------

/** "13–20 March", "27 February – 6 March", "30 December 2026 – 2 January 2027" (the year when it isn't [year]). */
export function dateRange(d, lang, year) {
  const end = d.endDate || d.startDate;
  const part = (date, o) => new Intl.DateTimeFormat(!lang || lang === 'en' ? 'en-GB' : lang, { timeZone: 'UTC', ...o }).format(new Date(`${date}T00:00:00Z`));
  const y = (date) => (year && date.slice(0, 4) !== String(year) || d.startDate.slice(0, 4) !== end.slice(0, 4) ? { year: 'numeric' } : {});
  const full = (date) => part(date, { day: 'numeric', month: 'long', ...y(date) });
  if (end === d.startDate) return full(end);
  return d.startDate.slice(0, 7) === end.slice(0, 7) ? `${Number(d.startDate.slice(8))}${lang === 'de' ? '.' : ''}–${full(end)}` : `${full(d.startDate)} – ${full(end)}`;
}
export const placeOf = (d, lang) => [d.venue, d.locality, d.country && countryName(d.country, lang)].filter((x, i, a) => x && a.indexOf(x) === i).join(', ');
