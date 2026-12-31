// The SkiWelt's own two lists, the ones its lift status and slope status pages draw: JSON, one request each.
const API = 'https://www.skiwelt.at/webapi/micadoweb?api=', WHERE = '&client=https%3A%2F%2Fsgm.skiwelt.at&lang=de&region=skiwelt';
const LIFTS = `${API}Micado.Ski.Web/Micado.Ski.Web.IO.Api.FacilityApi/List.api${WHERE}&season=winter&typeIDs=1`;
// Without the season, as the page asks: with it five slopes are missing.
const SLOPES = `${API}SkigebieteManager/Micado.SkigebieteManager.Plugin.FacilityApi/ListFacilities.api${WHERE}&type=piste`;
/** The lifts' words, and the slopes' numbers for the same ones. Partly open and in preparation don't say enough: unknown. */
const LIFT = { opened: 'open', closed: 'closed', restricted: 'closed', underconstruction: 'closed', technicaldisorder: 'hold' };
const SLOPE = { 1: 'open', 2: 'closed', 3: 'closed', 6: 'closed', 7: 'hold' };
/** As the server does: an "open" read in the last quarter of an hour before the start counts. */
const EARLY_MIN = 15;
/** On evenings with floodlights three lifts are listed with one long span, though the evening only starts at 18:30. */
const DAY_ENDS = 16 * 60 + 30, EVENING = 18 * 60 + 30;

const minutes = (s) => { const [h, m] = s.split(':'); return h * 60 + Number(m); };
const clean = (s) => text(String(s ?? '')).replace(/\s+/g, ' ').trim();

function requests(responses) {
  return responses.length ? [] : [{ url: LIFTS }, { url: SLOPES }];
}

function list(response, key) {
  let board; try { board = JSON.parse(response.body); } catch { throw new Error(`${key}: not JSON`); }
  if (!Array.isArray(board[key]) || !board[key].length) throw new Error(`no ${key}`);
  if (!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d/.test(board.meta?.lastUpdate || '')) throw new Error(`${key}: no time of the last update`);
  return board;
}

/** The board's time has no zone: it's the time there. */
function zoned(local, ctx) {
  const there = Date.parse(`${ctx.localDate}T${ctx.localTime}:00Z`), offset = Math.round((there - Date.parse(ctx.now)) / 900000) * 15;
  return `${local.slice(0, 19)}+${String(Math.floor(offset / 60)).padStart(2, '0')}:${String(offset % 60).padStart(2, '0')}`;
}

/** Today's spans of a lift in minutes; null when none of its periods is for this date, [] when they are but not for this weekday. */
function today(times, date) {
  const day = 1 << ((new Date(`${date}T12:00:00Z`).getUTCDay() + 6) % 7); // Monday is the first bit
  const now = (times || []).filter((p) => p.timeFrom && p.timeTo && (!p.dateFrom || p.dateFrom.slice(0, 10) <= date) && (!p.dateTo || p.dateTo.slice(0, 10) >= date));
  return now.length ? now.filter((p) => p.weekdays & day).map((p) => [minutes(p.timeFrom), minutes(p.timeTo)]) : null;
}

/** "Open" on the board means that the lift runs today, also early in the morning: its hours say whether it does now. */
function byHours(times, ctx) {
  const spans = today(times, ctx.localDate), at = minutes(ctx.localTime);
  if (!spans) return at < DAY_ENDS ? 'open' : 'unknown'; // six small lifts have no hours, and keep the day's word at night
  if (!spans.length) return 'unknown';
  const on = spans.find(([from, to]) => at >= from - EARLY_MIN && at < to);
  if (on) return on[0] < 12 * 60 && on[1] > EVENING && at >= DAY_ENDS && at < EVENING - EARLY_MIN ? 'unknown' : 'open';
  return spans.some(([from]) => at < from) ? 'scheduled' : 'closed';
}

function read(responses, ctx) {
  const lifts = list(responses[0], 'items'), slopes = list(responses[1], 'facilities'), items = [];
  for (const l of lifts.items) {
    let status = Object.hasOwn(LIFT, l.state) ? LIFT[l.state] : 'unknown';
    if (status === 'open') status = byHours(l.operatingTimes, ctx);
    items.push({ id: `lift-${l.id}`, name: `${clean(l.number)} ${clean(l.title)}`.trim(), kind: 'lift', status });
  }
  for (const s of slopes.facilities) {
    items.push({ id: `slope-${s.id}`, name: `${clean(s.identifier)} ${clean(s.title)}`.trim(), kind: 'slope', status: Object.hasOwn(SLOPE, s.status) ? SLOPE[s.status] : 'unknown' });
  }
  // The older of the two: neither list may look newer than it is.
  return { updatedAt: zoned([lifts.meta.lastUpdate, slopes.meta.lastUpdate].sort()[0], ctx), items };
}
