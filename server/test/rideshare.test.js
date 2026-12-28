import { test } from 'node:test';
import assert from 'node:assert/strict';
import { cleanDestination, cleanHeading, fixTime, sameArea, sameWorld, visibleShare, isLive, shareJson, SHARE_TTL_S } from '../rideshare.js';

const t = 1_800_000_000;
const here = { lat: 46.2305, lon: 10.8235, area: 'madonna-di-campiglio', paused: false, updated_at: t - 30 };

test('destination: kept when usable, trimmed, unknown kinds dropped', () => {
  assert.deepEqual(cleanDestination({ lat: 46.23051234567, lon: 10.8235, name: '  Rifugio Graffer ', kind: 'poi', ref: 'n123', extra: 1 }),
    { lat: 46.230512, lon: 10.8235, name: 'Rifugio Graffer', kind: 'poi', ref: 'n123' });
  assert.deepEqual(cleanDestination({ lat: 46.2, lon: 10.8, name: 'Top of Spinale', kind: 'rocket' }), { lat: 46.2, lon: 10.8, name: 'Top of Spinale' });
  assert.equal(cleanDestination(null), null);
  assert.equal(cleanDestination({ lat: 46.2, lon: 10.8 }), null);
  assert.equal(cleanDestination({ lat: 0, lon: 0, name: 'Null Island' }), null);
  assert.equal(cleanDestination({ lat: 91, lon: 10, name: 'x' }), null);
  assert.equal(cleanDestination({ lat: '46', lon: 10, name: 'x' }), null);
  assert.equal(cleanDestination({ lat: 46, lon: 10, name: 'x'.repeat(500) }).name.length, 120);
});

test('review accounts and real people never mix', () => {
  assert.equal(sameWorld('google:1', 'apple:2'), true);
  assert.equal(sameWorld('review:play', 'review:friend-1'), true);
  assert.equal(sameWorld('review:play', 'google:1'), false);
  assert.equal(sameWorld('google:1', 'review:friend-1'), false);
});

test('same area: area ids decide when both have one, else distance', () => {
  assert.equal(sameArea(here, { lat: 46.21, lon: 10.80, area: 'madonna-di-campiglio' }, 25000), true);
  assert.equal(sameArea(here, { lat: 46.21, lon: 10.80, area: 'pinzolo' }, 25000), false);
  assert.equal(sameArea(here, { lat: 46.21, lon: 10.80 }, 25000), true);
  assert.equal(sameArea(here, { lat: 44.43, lon: 26.10 }, 25000), false);
  assert.equal(sameArea(here, { lat: 0, lon: 0 }, 25000), false);
  assert.equal(sameArea(null, here, 25000), false);
});

test('same area: two phones may know one ski area under different ids', () => {
  const marc = { lat: 45.59, lon: 25.55, area: 'poiana-brasov', paused: false, updated_at: t - 30 };
  const antonio = { ...marc, lat: 45.58, area: 'osm-poiana-brașov-4558-2555' };
  assert.equal(sameArea(marc, antonio, 25000), true);
  assert.equal(sameArea(marc, { ...antonio, area: 'ska-e057dafbfd' }, 25000), true);
  assert.equal(sameArea(marc, { ...antonio, area: 'ska-249b71bbd0' }, 25000), false);
  const share = { area: antonio.area };
  assert.equal(visibleShare({ viewerId: 'google:1', viewerLoc: marc, ownerId: 'google:2', ownerLoc: antonio, share, t, maxAgeS: 900, maxM: 25000 }), true);
});

test('a share is visible to friends live at the same ski area only', () => {
  const share = { area: 'madonna-di-campiglio' };
  const base = { viewerId: 'google:ana', viewerLoc: here, ownerId: 'google:bogdan',
    ownerLoc: { ...here, lat: 46.22 }, share, t, maxAgeS: 12 * 3600, maxM: 25000 };
  assert.equal(visibleShare(base), true);
  // At home, or paused, or never shared a position: no.
  assert.equal(visibleShare({ ...base, viewerLoc: { lat: 44.43, lon: 26.10, paused: false, updated_at: t } }), false);
  assert.equal(visibleShare({ ...base, viewerLoc: { ...here, paused: true } }), false);
  assert.equal(visibleShare({ ...base, viewerLoc: undefined }), false);
  // The sharer turned sharing off, or their position is a day old.
  assert.equal(visibleShare({ ...base, ownerLoc: { ...here, paused: true } }), false);
  assert.equal(visibleShare({ ...base, ownerLoc: { ...here, updated_at: t - 86400 } }), false);
  // The share was made at another ski area.
  assert.equal(visibleShare({ ...base, share: { area: 'pinzolo' } }), false);
  // Demo reviewer accounts never see real people's shares, nor the other way round.
  assert.equal(visibleShare({ ...base, viewerId: 'review:play' }), false);
  assert.equal(visibleShare({ ...base, ownerId: 'review:friend-1' }), false);
});

test('a share is live until ended or 30 minutes pass; json shape', () => {
  const row = { id: 's1', destination: { lat: 46.2, lon: 10.8, name: 'Graffer' }, area: null, created_at: t, ends_at: t + SHARE_TTL_S, ended: false };
  assert.equal(isLive(row, t + 60), true);
  assert.equal(isLive(row, t + SHARE_TTL_S + 1), false);
  assert.equal(isLive({ ...row, ended: true }, t + 60), false);
  const owner = { id: 'google:bogdan', name: 'Bogdan' };
  const json = shareJson(row, { owner, following: true, followerCount: 3, t: t + 60 });
  assert.deepEqual(json, { id: 's1', owner, destination: row.destination, area: undefined, createdAt: t, endsAt: t + SHARE_TTL_S,
    ended: false, following: true, followerCount: 3 });
  const mine = shareJson(row, { owner, followers: [{ id: 'google:ana', name: 'Ana' }], t: t + SHARE_TTL_S + 5 });
  assert.equal(mine.ended, true);
  assert.equal(mine.followerCount, 1);
  assert.equal(mine.followers[0].name, 'Ana');
});

test('heading: a destination plus an ETA within the next 12 h', () => {
  assert.deepEqual(cleanHeading({ lat: 46.23, lon: 10.82, name: 'Rifugio Graffer', kind: 'poi', etaAt: t + 360.4 }, t),
    { lat: 46.23, lon: 10.82, name: 'Rifugio Graffer', kind: 'poi', etaAt: t + 360 });
  assert.deepEqual(cleanHeading({ lat: 46.23, lon: 10.82, name: 'Graffer', etaAt: t + 2 * 86400 }, t), { lat: 46.23, lon: 10.82, name: 'Graffer' });
  assert.deepEqual(cleanHeading({ lat: 46.23, lon: 10.82, name: 'Graffer', etaAt: 'soon' }, t), { lat: 46.23, lon: 10.82, name: 'Graffer' });
  assert.equal(cleanHeading(null, t), null);
  assert.equal(cleanHeading({ name: 'Graffer' }, t), null);
});

test('fix time: when the phone took it, never in the future, never older than the limit', () => {
  assert.equal(fixTime(t - 600, t, 12 * 3600), t - 600);
  assert.equal(fixTime(t + 600, t, 12 * 3600), t);
  assert.equal(fixTime(t - 86400, t, 12 * 3600), t - 12 * 3600);
  assert.equal(fixTime(undefined, t, 12 * 3600), t);
  assert.equal(fixTime('1', t, 12 * 3600), t);
});
