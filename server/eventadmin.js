// What the Events staff page (site/admin/events) fetches, under /api/admin/events: write, check, publish, change and cancel
// listings. staff.js has checked who asks.
//
// Every change is kept in event_history with who made it. Changing the dates or the place of a published event, postponing
// it or cancelling it tells the people who saved it (events.js); anything else changes quietly.

import { noticeText } from './events.js';
import { draftOf, wishText } from './eventsubmit.js';
import { SNOW_FEST } from './events-seed.js';
import { AVAILABILITY, CATEGORIES, COUNTRIES, audienceSummary, changedFields, cleanEvent, countryName, dateRange, discoverableUntil, interval, isMaterial, isReschedule,
  localParts, matches, reminder, slugOf } from './eventrules.js';

const PATH = '/api/admin/events';
const MAX_COVER = 1024 * 1024;

/** What the page's lists offer. */
const CHOICES = { categories: CATEGORIES, availability: AVAILABILITY, countries: COUNTRIES.map((c) => [c, countryName(c)]).sort((a, b) => a[1].localeCompare(b[1], 'en')) };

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

export function eventAdmin({ q, pool, HttpError, readJson, now, log = console }) {
  const row = (e) => ({ id: e.id, slug: e.slug, status: e.status, data: e.data, version: e.version, publishedAt: e.published_at,
    startsAt: e.starts_at, endsAt: e.ends_at, cover: e.cover_version ? `${PATH}/cover/${e.id}?v=${e.cover_version}` : null, seeded: !!e.seed_key, saves: e.saves });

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
      const submissions = (await q("SELECT id, at, data, photo IS NOT NULL AS photo FROM event_submissions WHERE status = 'new' ORDER BY at")).rows.map((s) => ({ ...s, show: wishText(s.data) }));
      return { events, submissions, choices: CHOICES };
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

  /** A request of staff's: [name, id] is what follows /api/admin/events; throws HttpError for server.js to send. */
  return async function handle(req, res, [name = '', id], email, json) {
    if (id !== undefined && !/^[0-9a-f-]{36}$/i.test(id)) throw new HttpError(404, 'not_found');
    if (req.method === 'GET' && name === 'cover' && id) {
      const c = (await q('SELECT type, bytes FROM event_covers WHERE event_id = $1', [id])).rows[0];
      if (!c) throw new HttpError(404, 'no_cover');
      res.writeHead(200, { 'content-type': c.type, 'x-content-type-options': 'nosniff' }); res.end(c.bytes);
      return;
    }
    if (req.method === 'GET' && name === 'photo' && id) {
      const s = (await q("SELECT photo FROM event_submissions WHERE id = $1 AND status = 'new'", [id])).rows[0];
      if (!s?.photo) throw new HttpError(404, 'no_photo');
      res.writeHead(200, { 'content-type': 'image/jpeg', 'x-content-type-options': 'nosniff' }); res.end(s.photo);
      return;
    }
    const act = Object.hasOwn(api, `${req.method} ${name}`) && api[`${req.method} ${name}`];
    if (!act) throw new HttpError(404, 'not_found');
    const body = req.method === 'POST' ? await readJson(req, name === 'cover' ? MAX_COVER * 1.4 + 1024 : 64 * 1024) : null;
    if (body?.id !== undefined && body.id !== null && !/^[0-9a-f-]{36}$/i.test(body.id)) throw new HttpError(400, 'bad_id');
    json(await act({ id }, email, body));
  };
}
