// Staff: who may use the pages under /admin (static files, site/admin) and what those pages fetch under /api/admin.
// Sign-in is a Google account; the signed ID token is the cookie and is checked again on every request. No Pistio
// account is made. Events: EVENTS_STAFF (comma-separated; ANALYTICS_EMAIL when unset). Analytics and moderation (closed
// slopes and lifts, webcams, reported messages, problem reports): ANALYTICS_EMAIL.

import { existsSync, readFileSync } from 'node:fs';
import { distanceM } from './conditions.js';

export const STAFF_API = '/api/admin';
const COOKIE = '__Secure-pistioStaff';
const ORIGIN = 'https://pistioapp.com';
/** Pages by the address people type or bookmarked: without the slash. */
const PAGES = { '/admin': '/admin/', '/admin/events': '/admin/events/', '/admin/analytics': '/admin/analytics/',
  '/admin/closed': '/admin/closed/', '/admin/webcams': '/admin/webcams/', '/admin/messages': '/admin/messages/', '/admin/problems': '/admin/problems/' };

const list = (s) => String(s || '').split(',').map((x) => x.trim().toLowerCase()).filter(Boolean);

/** The part of a page that is a list and a decision: GET answers [list], POST hands its body to [decide]. */
export const desk = ({ HttpError, readJson }, { list: all, decide }) => async (req, _res, rest, _email, json) => {
  if (rest.length || !['GET', 'POST'].includes(req.method)) throw new HttpError(404, 'not_found');
  if (req.method === 'GET') return json(await all());
  const body = await readJson(req, 16384);
  if (!body || typeof body !== 'object') throw new HttpError(400, 'bad_action');
  return json(await decide(body));
};

/** What to call the ski areas of the catalog: name(id), and near(lat, lon), the closest one within 15 km or null. */
export function resortNames() {
  let areas = null;
  const load = () => {
    if (areas) return areas;
    const file = [new URL('./skiareas.tsv', import.meta.url), new URL('../shared/catalog/skiareas.tsv', import.meta.url)].find((f) => existsSync(f));
    const rows = file ? readFileSync(file, 'utf8').split('\n').slice(1).map((l) => l.split('\t')).filter((r) => r.length >= 7) : [];
    areas = new Map(rows.map((r) => ['ska-' + r[0], { name: r[1], lat: (+r[3] + +r[5]) / 2, lon: (+r[4] + +r[6]) / 2 }]));
    areas.set('madonna-di-campiglio', { name: 'Madonna di Campiglio', lat: 46.24, lon: 10.82 });
    areas.set('poiana-brasov', { name: 'Poiana Brașov', lat: 45.587, lon: 25.55 });
    return areas;
  };
  return {
    name: (id) => load().get(id)?.name || id,
    near: (lat, lon) => {
      let best = null, far = 15000;
      for (const a of load().values()) { const d = distanceM({ lat, lon }, a); if (a.name && d < far) { far = d; best = a.name; } }
      return best;
    },
  };
}

/**
 * [parts]: what's under /api/admin besides the session: name -> { role (none: any staff), handle(req, res, rest, email, json, roles) }.
 * The answer is a function that handles a request, or returns false when [path] isn't staff's.
 */
export function staffRoutes({ HttpError, readJson, verify, client, env, parts }) {
  const roles = (email) => ({ events: list(env.EVENTS_STAFF || env.ANALYTICS_EMAIL).includes(email), analytics: list(env.ANALYTICS_EMAIL).includes(email), moderation: list(env.ANALYTICS_EMAIL).includes(email) });

  /** { email, roles } of the member of staff the token belongs to, or throws 401 / 403. */
  async function who(token) {
    const user = typeof token === 'string' && token ? await verify(token, 'google').catch(() => null) : null;
    if (!user) throw new HttpError(401, 'sign_in');
    const email = user.email?.toLowerCase(); const may = roles(email);
    if (!user.emailVerified || user.audience !== client || !Object.values(may).some(Boolean)) throw new HttpError(403, 'not_staff');
    return { email, roles: may };
  }

  return async function handle(req, res, path) {
    if (req.method === 'GET' && Object.hasOwn(PAGES, path)) { res.writeHead(302, { location: PAGES[path], 'cache-control': 'no-store' }); res.end(); return true; }
    if (!path.startsWith(`${STAFF_API}/`)) return false;
    res.setHeader('Cache-Control', 'no-store');
    const json = (body, headers = {}) => { res.writeHead(200, { 'content-type': 'application/json', ...headers }); res.end(JSON.stringify(body)); };
    const cookie = (value, age) => ({ 'set-cookie': `${COOKIE}=${value}; Path=${STAFF_API}; Max-Age=${age}; Secure; HttpOnly; SameSite=Strict` });
    if (req.method !== 'GET' && req.headers.origin !== ORIGIN) throw new HttpError(403, 'bad_origin');
    const [name, ...rest] = path.slice(STAFF_API.length + 1).split('/');
    if (name === 'session' && !rest.length) {
      if (req.method === 'DELETE') { json({}, cookie('', 0)); return true; }
      if (req.method === 'POST') { const { credential } = await readJson(req, 8192); json(await who(credential), cookie(credential, 3600)); return true; }
    }
    const token = req.headers.cookie?.match(new RegExp(`(?:^|; *)${COOKIE}=([^;]+)`))?.[1];
    if (name === 'session' && !rest.length && req.method === 'GET') { json(await who(token).catch(() => ({ email: null, roles: {} }))); return true; }
    const me = await who(token);
    if (!Object.hasOwn(parts, name)) throw new HttpError(404, 'not_found');
    if (parts[name].role && !me.roles[parts[name].role]) throw new HttpError(403, 'not_staff');
    await parts[name].handle(req, res, rest, me.email, json, me.roles);
    return true;
  };
}
