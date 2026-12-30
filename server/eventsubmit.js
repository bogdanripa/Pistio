// What partners send in and staff haven't answered yet (event_submissions; partners.js writes it, eventadmin.js answers), and
// where a resort or town is. /add-event, the address in the app, leads to the form at /partners.

import { existsSync, readFileSync } from 'node:fs';
import { COUNTRIES } from './eventrules.js';

export const SUBMISSIONS_SCHEMA = `
CREATE TABLE IF NOT EXISTS event_submissions (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  at double precision NOT NULL,
  data jsonb NOT NULL,
  photo bytea,
  status text NOT NULL DEFAULT 'new' CHECK (status IN ('new', 'drafted', 'dismissed'))
);
-- Whose it is, and for a change to a listing, which one. data is { event, fields, notes }. dismissed: sent back, with the reason.
ALTER TABLE event_submissions ADD COLUMN IF NOT EXISTS owner text;
ALTER TABLE event_submissions ADD COLUMN IF NOT EXISTS event_id uuid REFERENCES events(id) ON DELETE CASCADE;
ALTER TABLE event_submissions ADD COLUMN IF NOT EXISTS reason text;
`;
/** What was sent in goes after this long (site/privacy.html says so). */
export const SUBMISSION_KEPT_S = 180 * 86400;
/** "At the resort" is this close to its middle, in km. */
export const IN_KM = 25;

/** Towns people type that the list of ski areas has under another name (Campiglio Dolomiti di Brenta), or on the wrong side of a border. */
export const TOWNS = [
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

/** What a resort or town says about where an event is: its name as we write it, the time zone when its country has one, and its middle when we know it. */
export function located(d) {
  let zones = []; const place = catalog().find(d.locality, d.country);
  try { const l = new Intl.Locale(`und-${d.country}`); zones = l.getTimeZones?.() ?? l.timeZones ?? []; } catch { /* left empty */ }
  return { locality: place?.[0] ?? d.locality, tz: zones.length === 1 ? zones[0] : undefined, pin: place && { lat: place[2], lon: place[3] } };
}

export function eventSubmitRoutes({ q, now, RAW }) {
  const routes = {
    'GET /add-event': async (_req, _me, _p, res) => { res.writeHead(302, { location: '/partners/?new', 'cache-control': 'no-cache' }); res.end(); return RAW; },
    // For the suggestions under "Resort or town"; changes with a new list of ski areas, so with a deploy.
    'GET /api/resort-names': async (_req, _me, _p, res) => {
      res.writeHead(200, { 'content-type': 'application/json', 'cache-control': 'public, max-age=86400' }); res.end(catalog().json);
      return RAW;
    },
  };
  return { routes, open: new Set(Object.keys(routes)), purge: (t = now()) => q('DELETE FROM event_submissions WHERE at < $1', [t - SUBMISSION_KEPT_S]) };
}
