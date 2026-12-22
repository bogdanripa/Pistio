// "A new version is available": the newest build on each channel, and one push to phones on an older one.
//
// Channels: appstore, testflight (iPhone), play, apk (Android, the website download). The release pipeline on
// the Mac sets a channel's newest build with POST /api/app/builds (Bearer RELEASE_KEY, server env only). Apps
// send their build and channel with their push token (PUT /api/push-token) and ask GET /api/app/latest when they
// open, never on a timer. App Store builds only ever point to the App Store.
//
// The push goes out once per phone and build, and never while that person is recording a ski day (their phone
// shared a position in the last RECORDING_WINDOW_S): it waits for a sweep after the day ends. Nor at night
// (20:00–07:00 UTC, the Alps' evening and night): the morning sweep catches up. Sweeps run every 10 minutes.

import { allows } from './notifyprefs.js';
import { onlyDayPosition, DAY_POSITION_QUIET_S } from './friendrequests.js';

export const VERSION_SCHEMA = `
CREATE TABLE IF NOT EXISTS app_builds (
  channel text PRIMARY KEY,
  version text NOT NULL,
  build integer NOT NULL,
  url text NOT NULL,
  published_at double precision NOT NULL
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
const QUIET_FROM_UTC = 20; // 21:00 CET
const QUIET_TO_UTC = 7; // 08:00 CET

export const cleanChannel = (c) => (CHANNELS.includes(c) ? c : null);

/** True at night (UTC hours [QUIET_FROM_UTC, QUIET_TO_UTC)): pushes wait for the morning. */
export function quietHours(t) {
  const h = new Date(t * 1000).getUTCHours();
  return h >= QUIET_FROM_UTC || h < QUIET_TO_UTC;
}

export function versionRoutes({ q, HttpError, readJson, str, now, push, releaseKey, quiet = quietHours }) {
  const latest = async (channel) => (await q('SELECT * FROM app_builds WHERE channel = $1', [channel])).rows[0] || null;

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
      const ro = row.lang === 'ro';
      const out = await push.send([row], {
        title: ro ? 'Versiune nouă Pistio' : 'New Pistio version',
        body: ro ? `Pistio ${row.version} (${row.build}) e gata de instalat.` : `Pistio ${row.version} (${row.build}) is ready to install.`,
        data: { kind: 'update', channel: row.channel, build: String(row.build), url: CHANNEL_URLS[row.channel] },
        quiet: true,
      });
      sent += out.sent;
      // Once per build, whatever happened: a phone that missed it sees the banner when it opens.
      await q('UPDATE push_tokens SET notified_build = $2 WHERE token = $1', [row.token, row.build]);
      if (out.gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [out.gone]);
    }
    return { sent };
  }

  return {
    flush,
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
        await q(`INSERT INTO app_builds (channel, version, build, url, published_at) VALUES ($1, $2, $3, $4, $5)
                 ON CONFLICT (channel) DO UPDATE SET version = EXCLUDED.version, build = EXCLUDED.build, url = EXCLUDED.url,
                   published_at = EXCLUDED.published_at WHERE app_builds.build < EXCLUDED.build`,
          [channel, version, build, url, now()]);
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
