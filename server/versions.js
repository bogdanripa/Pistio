// "A new version is available": the newest build on each channel, and one push to phones on an older one.
//
// Channels: appstore, testflight (iPhone), play, apk (Android, the website download). The release pipeline on
// the Mac sets a channel's newest build with POST /api/app/builds (Bearer RELEASE_KEY, server env only). Apps
// send their build and channel with their push token (PUT /api/push-token) and ask GET /api/app/latest when they
// open, never on a timer. App Store builds only ever point to the App Store.
//
// Google Play and the App Store need no pipeline: once an hour the server reads which version each store has out (a build
// in review isn't there) and looks it up among the builds main has had (androidApp/build.gradle.kts and project.yml, noted
// at each deploy). So two builds sent to a store must not share a version name. When that fails for STORE_FAILURES hours
// in a row, Bogdan gets a message: the Google Play number was once stale for a week without anyone noticing. TestFlight
// has no public page, and tells its testers about new builds itself.
//
// The push goes out once per phone and build, and never while that person is recording a ski day (their phone
// shared a position in the last RECORDING_WINDOW_S): it waits for a sweep after the day ends. Nor at night
// (20:00–07:00 UTC, the Alps' evening and night): the morning sweep catches up. Sweeps run every 10 minutes.

import { readFileSync } from 'node:fs';
import { allows } from './notifyprefs.js';
import { onlyDayPosition, DAY_POSITION_QUIET_S } from './friendrequests.js';
import { texts } from './texts.js';
import { sendEach } from './push.js';

export const VERSION_SCHEMA = `
CREATE TABLE IF NOT EXISTS app_builds (
  channel text PRIMARY KEY,
  version text NOT NULL,
  build integer NOT NULL,
  url text NOT NULL,
  published_at double precision NOT NULL
);
CREATE TABLE IF NOT EXISTS store_versions (
  channel text NOT NULL,
  version text NOT NULL,
  build integer NOT NULL,
  PRIMARY KEY (channel, version)
);
ALTER TABLE push_tokens ADD COLUMN IF NOT EXISTS app_build integer;
ALTER TABLE push_tokens ADD COLUMN IF NOT EXISTS channel text;
ALTER TABLE push_tokens ADD COLUMN IF NOT EXISTS notified_build integer;
`;

export const CHANNELS = ['appstore', 'testflight', 'play', 'apk'];
const IOS_APP_ID = '6848737771';
/** Where each channel's update lives. */
export const CHANNEL_URLS = {
  appstore: `https://apps.apple.com/app/pistio/id${IOS_APP_ID}`,
  testflight: `https://beta.itunes.apple.com/v1/app/${IOS_APP_ID}`,
  play: 'https://play.google.com/store/apps/details?id=app.pistio.android',
  apk: 'https://pistioapp.com/download/pistio.apk',
};
/** A phone that shared a position this recently is recording a day: no update push now. */
export const RECORDING_WINDOW_S = 20 * 60;
/** Hourly checks of a store that fail in a row before Bogdan is told. */
export const STORE_FAILURES = 6;
const QUIET_FROM_UTC = 20; // 21:00 CET
const QUIET_TO_UTC = 7; // 08:00 CET

export const cleanChannel = (c) => (CHANNELS.includes(c) ? c : null);

/** True at night (UTC hours [QUIET_FROM_UTC, QUIET_TO_UTC)): pushes wait for the morning. */
export function quietHours(t) {
  const h = new Date(t * 1000).getUTCHours();
  return h >= QUIET_FROM_UTC || h < QUIET_TO_UTC;
}

/** { version, build } of the Android app in this commit, from its build.gradle.kts; null when it isn't there. */
export function androidBuild(gradle) {
  const build = /^\s*versionCode = (\d+)/m.exec(gradle)?.[1];
  const version = /^\s*versionName = "([^"]+)"/m.exec(gradle)?.[1];
  return build && version ? { version, build: Number(build) } : null;
}

/** The same for the iPhone app, from project.yml. */
export function iosBuild(project) {
  const build = /^\s*CURRENT_PROJECT_VERSION: "?(\d+)/m.exec(project)?.[1];
  const version = /^\s*MARKETING_VERSION: "?([\d.]+)/m.exec(project)?.[1];
  return build && version ? { version, build: Number(build) } : null;
}

/** What this commit builds, per store. The files are next to the server in the image (Dockerfile), else in the repository. */
function ownBuilds() {
  const read = (...places) => {
    for (const at of places) {
      try { return readFileSync(new URL(at, import.meta.url), 'utf8'); } catch { /* the other place */ }
    }
    return '';
  };
  return {
    play: androidBuild(read('./build.gradle.kts', '../androidApp/build.gradle.kts')),
    appstore: iosBuild(read('./project.yml', '../project.yml')),
  };
}

/** The version name on a Google Play page (in the data its scripts read: [[["1.0.13"]],[[[36…); null when it isn't there. */
export const playVersion = (html) => /\[\[\["(\d+(?:\.\d+)+)"\]\],\[\[\[\d+/.exec(html)?.[1] ?? null;

async function get(url) {
  const r = await fetch(url, { signal: AbortSignal.timeout(20_000) });
  if (!r.ok) throw new Error(`the store answered ${r.status}`);
  return r.text();
}

/** The version each store has out now; null when its answer doesn't say. */
const STORES = {
  play: async () => playVersion(await get(`${CHANNEL_URLS.play}&hl=en&gl=US`)),
  appstore: async () => JSON.parse(await get(`https://itunes.apple.com/lookup?id=${IOS_APP_ID}&country=us`)).results?.[0]?.version ?? null,
};
const STORE_NAMES = { play: 'Google Play', appstore: 'the App Store' };

export function versionRoutes({ q, HttpError, readJson, str, now, push, releaseKey, notifyAdmin, quiet = quietHours, stores = STORES, own = ownBuilds() }) {
  const latest = async (channel) => (await q('SELECT * FROM app_builds WHERE channel = $1', [channel])).rows[0] || null;

  /** A channel's newest build. Never goes back. */
  const publish = (channel, version, build, url) => q(
    `INSERT INTO app_builds (channel, version, build, url, published_at) VALUES ($1, $2, $3, $4, $5)
     ON CONFLICT (channel) DO UPDATE SET version = EXCLUDED.version, build = EXCLUDED.build, url = EXCLUDED.url,
       published_at = EXCLUDED.published_at WHERE app_builds.build < EXCLUDED.build`,
    [channel, version, build, url, now()]);

  /** Which build does a store have out? Asks it only until it's this commit's. */
  async function readStore(channel) {
    const mine = own[channel];
    if (!mine) throw new Error('no version of the app in this image');
    await q(`INSERT INTO store_versions (channel, version, build) VALUES ($1, $2, $3)
             ON CONFLICT (channel, version) DO UPDATE SET build = GREATEST(store_versions.build, EXCLUDED.build)`,
      [channel, mine.version, mine.build]);
    const known = await latest(channel);
    if (known?.build >= mine.build) return;
    const version = await stores[channel]();
    if (!version) throw new Error('its answer has no version');
    if (version === known?.version) return;
    const build = (await q('SELECT build FROM store_versions WHERE channel = $1 AND version = $2', [channel, version])).rows[0]?.build;
    if (!build) throw new Error(`it has ${version}, a version main never had`);
    await publish(channel, version, build, CHANNEL_URLS[channel]);
  }

  const failures = {};
  /** Every store, each on its own: one that can't be read doesn't hold up the other. */
  async function checkStores() {
    for (const channel of Object.keys(stores)) {
      try {
        await readStore(channel);
        failures[channel] = 0;
      } catch (e) {
        failures[channel] = (failures[channel] || 0) + 1;
        console.error(`store check, ${channel}:`, e.message);
        if (failures[channel] === STORE_FAILURES) {
          await notifyAdmin?.(`Phones may not hear about new versions\nThe server can't tell which build is out on ${STORE_NAMES[channel]}: ${e.message}`);
        }
      }
    }
  }

  /** Sends the update push to phones on an older build of a channel with a newer one, unless they're skiing. */
  async function flush() {
    const t = now();
    if (quiet(t)) return { sent: 0 };
    const r = await q(
      `SELECT p.token, p.platform, p.env, p.lang, p.user_id, b.version, b.build, b.channel
         FROM push_tokens p JOIN app_builds b ON b.channel = p.channel
        WHERE p.app_build IS NOT NULL AND p.app_build < b.build AND COALESCE(p.notified_build, 0) < b.build
          AND p.user_id NOT LIKE 'review:%' AND ${allows('updates', 'p.user_id')}
          AND NOT EXISTS (SELECT 1 FROM locations l WHERE l.user_id = p.user_id AND l.updated_at > $1)
          AND NOT ${onlyDayPosition('p.user_id', '$2')}`,
      [t - RECORDING_WINDOW_S, t - DAY_POSITION_QUIET_S]);
    let sent = 0;
    for (const row of r.rows) {
      const out = await sendEach(q, push, [row], (lang) => ({
        title: texts(lang)('updateTitle'),
        body: texts(lang)('updateBody', { version: row.version, build: row.build }),
        data: { kind: 'update', channel: row.channel, build: String(row.build), url: CHANNEL_URLS[row.channel] },
        quiet: true,
      }));
      sent += out.sent;
      // Once per build, whatever happened: a phone that missed it sees the banner when it opens.
      await q('UPDATE push_tokens SET notified_build = $2 WHERE token = $1', [row.token, row.build]);
    }
    return { sent };
  }

  return {
    flush,
    checkStores,
    routes: {
      /** { channel, version, build, url? } from the release pipeline (Bearer RELEASE_KEY). A build never goes back. */
      'POST /api/app/builds': async (req) => {
        const h = req.headers.authorization || '';
        if (!releaseKey || h !== `Bearer ${releaseKey}`) throw new HttpError(401, 'no_release_key');
        const b = await readJson(req, 4096);
        const channel = cleanChannel(b.channel);
        const build = Number.isInteger(b.build) ? b.build : null;
        const version = str(b.version, 20);
        if (!channel || !build || build < 1 || !version) throw new HttpError(400, 'bad_build');
        // App Store builds only ever link to the App Store.
        const url = channel === 'appstore' ? CHANNEL_URLS.appstore : (str(b.url, 300) || CHANNEL_URLS[channel]);
        await publish(channel, version, build, url);
        return { ok: true, latest: await latest(channel) };
      },

      /** GET /api/app/latest?channel=…: { channel, version, build, url } or { channel, build: null }. No sign-in. */
      'GET /api/app/latest': async (req) => {
        const channel = cleanChannel(new URL(req.url, 'http://x').searchParams.get('channel'));
        if (!channel) throw new HttpError(400, 'bad_channel');
        const l = await latest(channel);
        return l ? { channel, version: l.version, build: l.build, url: l.url } : { channel, build: null };
      },
    },
  };
}
