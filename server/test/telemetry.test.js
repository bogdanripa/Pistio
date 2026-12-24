import { test } from 'node:test';
import assert from 'node:assert/strict';
import { cleanSamples, liveWaits, cleanLogs, plausibleRide, liftRides, MAX_SAMPLES_PER_POST } from '../telemetry.js';

const now = 1_800_000_000;

test('queue samples: bad ones are dropped, good ones kept', () => {
  const { area, samples } = cleanSamples({ area: 'madonna', samples: [
    { liftId: 'w1', wait: 240.4, measuredAt: now - 60, ride: 300 },
    { liftId: 'w1', wait: 240, measuredAt: now - 60 }, // no ride: never boarded
    { liftId: 'w1', wait: 240, measuredAt: now - 60, ride: 5 }, // a "ride" of seconds: GPS noise at the station
    { liftId: 'w1', wait: 70 * 60, measuredAt: now - 60, ride: 300 }, // over an hour: a break, not a queue
    { liftId: 'w1', wait: -5, measuredAt: now },
    { liftId: 'w1', wait: 99999, measuredAt: now },
    { liftId: 'w2', wait: 60, measuredAt: now + 3600 },
    { liftId: '', wait: 60, measuredAt: now },
    { wait: 60 },
  ] }, now);
  assert.equal(area, 'madonna');
  assert.deepEqual(samples, [{ liftId: 'w1', wait: 240, measuredAt: now - 60, ride: 300, slot: null, dayType: null, liftLength: null, alone: false }]);
  assert.deepEqual(cleanSamples({ samples: [] }, now).samples, []);
  assert.equal(cleanSamples({ area: 'a', samples: Array.from({ length: 200 }, (_, i) => ({ liftId: 'x', wait: 1, measuredAt: now - i, ride: 300 })) }, now).samples.length,
    MAX_SAMPLES_PER_POST);
});

test('live waits: a recency-weighted median per lift, one sample flagged, old ones ignored', () => {
  const rows = [
    { lift_id: 'gondola', wait_s: 600, measured_at: now - 25 * 60 },
    { lift_id: 'gondola', wait_s: 120, measured_at: now - 60 },
    { lift_id: 'gondola', wait_s: 180, measured_at: now - 120 },
    { lift_id: 'chair', wait_s: 300, measured_at: now - 300 },
    { lift_id: 'old', wait_s: 900, measured_at: now - 2 * 3600 },
  ];
  const out = liveWaits(rows, now);
  assert.deepEqual(out.map((x) => x.liftId), ['chair', 'gondola']);
  const g = out.find((x) => x.liftId === 'gondola');
  // The 10-minute wait 25 minutes ago counts much less than the two recent short ones.
  assert.ok(g.wait <= 180, String(g.wait));
  assert.equal(g.samples, 3);
  assert.equal(g.latestAt, now - 60);
  assert.equal(g.lowConfidence, false);
  assert.equal(out.find((x) => x.liftId === 'chair').lowConfidence, true);
});

test('logs: fields are cleaned, sizes capped, bad timestamps replaced', () => {
  const out = cleanLogs({ deviceId: 'd1', platform: 'ios', appVersion: '1.0.1', build: '6', events: [
    { ts: now - 5, level: 'error', category: 'routing', event: 'no_route', area: 'madonna', data: { from: 'a', to: 'b' } },
    { ts: now + 99999, category: 'app', event: 'start' },
    { category: 'app' },
    { ts: now, level: 'shout', category: 'x', event: 'big', data: { s: 'y'.repeat(10000) } },
  ] }, now);
  assert.equal(out.length, 3);
  assert.equal(out[0].level, 'error');
  assert.equal(JSON.parse(out[0].data).to, 'b');
  assert.equal(out[1].ts, now);
  assert.equal(out[2].level, 'info');
  assert.ok(out[2].data.length < 4000);
  assert.equal(out[0].device, 'd1');
});

test('logs: a crash keeps its whole trace, up to a limit', () => {
  const crash = (n) => cleanLogs({ deviceId: 'd1', events: [{ ts: now, level: 'error', category: 'crash', event: 'previous_run', data: { trace: 'at a.b\n'.repeat(n) } }] }, now)[0].data;
  assert.equal(JSON.parse(crash(2000)).trace.length, 14000);
  assert.ok(crash(9000).length > 20000 && crash(9000).length < 60000);
  assert.ok(JSON.parse(crash(9000)).truncated);
});

test('logs: an event id repeated in one batch is kept once; no id or no device, no dedupe', () => {
  const ev = (id) => ({ id, ts: now, category: 'app', event: 'start' });
  const out = cleanLogs({ deviceId: 'd1', events: [ev('a1'), ev('a1'), ev('b2'), ev(undefined), ev(undefined)] }, now);
  assert.deepEqual(out.map((e) => e.id), ['a1', 'b2', null, null]);
  assert.deepEqual(cleanLogs({ events: [ev('a1'), ev('a1')] }, now).map((e) => e.id), [null, null]);
  assert.equal(cleanLogs({ deviceId: 'd1', events: [ev('x'.repeat(100))] }, now)[0].id.length, 64);
});

test('ride times: per-lift median, needs two rides, bad rides dropped', async () => {
  const { liftRides, cleanSamples } = await import('../telemetry.js');
  const now = 1_800_000_000;
  const rows = [
    { lift_id: 'a', ride_s: 400, measured_at: now - 86400 },
    { lift_id: 'a', ride_s: 420, measured_at: now - 3600 },
    { lift_id: 'a', ride_s: 900, measured_at: now - 100 * 86400 },
    { lift_id: 'b', ride_s: 300, measured_at: now - 60 },
    { lift_id: 'c', ride_s: null, measured_at: now - 60 },
  ];
  const r = liftRides(rows, now);
  assert.ok(r.a >= 400 && r.a <= 420, JSON.stringify(r));
  assert.equal(r.b, undefined);
  const { samples } = cleanSamples({ area: 'x', samples: [
    { liftId: 'a', wait: 60, measuredAt: now, ride: 5, slot: 21, dayType: 'we' },
    { liftId: 'a', wait: 60, measuredAt: now, ride: 400, slot: 99, dayType: 'nope' },
    { liftId: 'a', wait: 60, measuredAt: now - 1, ride: 410, slot: 21, dayType: 'we' }] }, now);
  assert.deepEqual(samples.map((x) => [x.ride, x.slot, x.dayType]), [[400, null, null], [410, 21, 'we']]);
});

test('usual waits by half hour and day type, borrowing neighbours', async () => {
  const { typicalWaits } = await import('../telemetry.js');
  const now = 1_800_000_000;
  const at = (slot, wait, day = 'we', age = 86400) => ({ lift_id: 'L', wait_s: wait, measured_at: now - age, slot, day_type: day });
  const rows = [at(21, 600), at(21, 540), at(21, 660), at(22, 300), at(16, 60), at(21, 30, 'wd')];
  const t = typicalWaits(rows, now);
  assert.ok(t.L['we-21'] >= 540 && t.L['we-21'] <= 660, JSON.stringify(t));
  assert.ok(t.L['we-22'] > 300, 'the 11:00 slot leans on the busy 10:30 samples');
  assert.equal(t.L['we-16'], undefined, 'one sample is not a pattern');
  assert.equal(t.L['wd-21'], undefined);
});

test('today factor: busier than usual, shrunk while samples are few, applied to the rest of today', async () => {
  const { todayForecast } = await import('../telemetry.js');
  const now = 1_800_000_000;
  const day = 86400;
  const usual = [];
  for (const back of [1, 2, 3, 8, 9]) for (const slot of [20, 21, 22, 23, 24]) usual.push({ lift_id: 'L', wait_s: 300, measured_at: now - back * 7 * day, slot, day_type: 'we' });
  const one = todayForecast([...usual, { lift_id: 'L', wait_s: 600, measured_at: now - 600, slot: 21, day_type: 'we' }], now);
  assert.ok(one.factor > 1 && one.factor < 1.3, `one sample barely moves it: ${one.factor}`);
  const many = [...usual, ...[0, 1, 2, 3, 4, 5, 6, 7].map((i) => ({ lift_id: 'L', wait_s: 600, measured_at: now - 300 - i * 120, slot: 21, day_type: 'we' }))];
  const t = todayForecast(many, now);
  assert.ok(t.factor > 1.5, `eight samples at twice usual: ${t.factor}`);
  assert.ok(t.lifts.L > 1.5);
  assert.equal(t.forecast.L['we-20'], undefined, 'past slots are not forecast');
  assert.ok(t.forecast.L['we-23'] > 450, JSON.stringify(t.forecast));
  const none = todayForecast(usual, now);
  assert.equal(none.factor, 1);
  assert.deepEqual(none.forecast, {});
});

test('queue samples: one measurement sent twice in a post counts once; the lift length is kept when sane', () => {
  const t = 1_800_000_000;
  const { samples } = cleanSamples({ area: 'm', samples: [
    { liftId: 'w1', wait: 55, measuredAt: t - 600, ride: 94, liftLength: 1329.4 },
    { liftId: 'w1', wait: 55, measuredAt: t - 600, ride: 348, liftLength: 1329 },
    { liftId: 'w2', wait: 30, measuredAt: t - 600, ride: 200, liftLength: 3 },
    { liftId: 'w3', wait: 30, measuredAt: t - 600, ride: 200, liftLength: 'long' },
  ] }, t);
  assert.deepEqual(samples.map((x) => [x.liftId, x.ride, x.liftLength]), [['w1', 94, 1329.4], ['w2', 200, null], ['w3', 200, null]]);
});

test('ride plausibility: against the lift length, else the crowd\'s usual ride, else only the 20–3600 s bounds', () => {
  // Nube d'Oro, a 1329 m chair: 94 s (sent mid-ride) would be 14 m/s; 348 s is the real ride.
  assert.equal(plausibleRide(94, 1329, null), null);
  assert.equal(plausibleRide(348, 1329, null), 348);
  // Spinale, a 1525 m gondola: 192 s (cut off by a relaunch) is 7.9 m/s.
  assert.equal(plausibleRide(192, 1525, 340), null);
  // The length wins over a (possibly skewed) usual ride.
  assert.equal(plausibleRide(600, 2271, 100), 600);
  // No length (apps before build 12): judged against the usual ride.
  assert.equal(plausibleRide(94, null, 341), null);
  assert.equal(plausibleRide(348, null, 341), 348);
  assert.equal(plausibleRide(1100, null, 341), null);
  // Nothing known: kept (cleanSamples already bounds it to 20–3600 s).
  assert.equal(plausibleRide(94, null, undefined), 94);
  assert.equal(plausibleRide(null, 1329, 341), null);
  // The usual ride needs three rides before it judges anything.
  const now = 1_800_000_000;
  const rows = [340, 350].map((r) => ({ lift_id: 'a', ride_s: r, measured_at: now - 60 }));
  assert.equal(liftRides(rows, now, 3).a, undefined);
  assert.equal(liftRides([...rows, { lift_id: 'a', ride_s: 345, measured_at: now - 60 }], now, 3).a, 345);
});

test('medians: odd and even counts, outliers, weights', async () => {
  const { median, weightedMedian } = await import('../telemetry.js');
  assert.equal(median([300, 60, 120]), 120);
  assert.equal(median([60, 120, 180, 240]), 150, 'even count: the midpoint of the middle two');
  assert.equal(median([60, 90, 120, 3000]), 105, 'one 50-minute "queue" (a coffee by the station) barely moves it');
  assert.equal(median([42]), 42);
  assert.equal(median([]), null);
  assert.equal(weightedMedian([{ v: 60, w: 3 }, { v: 600, w: 1 }]), 60, 'a heavy value wins');
  assert.equal(weightedMedian([{ v: 60, w: 1 }, { v: 600, w: 1 }]), 330);
  assert.equal(weightedMedian([{ v: 60, w: 0 }, { v: 600, w: 1 }]), 600, 'zero weight counts for nothing');
});

test('live waits: an outlier does not drag the live wait up, an even count gives the midpoint', () => {
  const rows = [
    { lift_id: 'chair', wait_s: 120, measured_at: now - 60 },
    { lift_id: 'chair', wait_s: 150, measured_at: now - 60 },
    { lift_id: 'chair', wait_s: 180, measured_at: now - 60 },
    { lift_id: 'chair', wait_s: 3000, measured_at: now - 60 },
    { lift_id: 'tbar', wait_s: 60, measured_at: now - 30 },
    { lift_id: 'tbar', wait_s: 120, measured_at: now - 30 },
  ];
  const out = liveWaits(rows, now);
  // A mean would say 862 s; the median says what most people stood.
  assert.equal(out.find((x) => x.liftId === 'chair').wait, 165);
  assert.equal(out.find((x) => x.liftId === 'tbar').wait, 90);
});

test('ride times and usual waits: below the minimum samples there is no number (apps keep their defaults)', async () => {
  const { typicalWaits } = await import('../telemetry.js');
  const rides = liftRides([
    { lift_id: 'a', ride_s: 400, measured_at: now - 60 },
    { lift_id: 'a', ride_s: 410, measured_at: now - 60 },
    { lift_id: 'a', ride_s: 3000, measured_at: now - 60 },
    { lift_id: 'b', ride_s: 300, measured_at: now - 60 },
  ], now, 3);
  assert.equal(rides.a, 410, 'a stop mid-ride does not stretch the lift\'s usual ride');
  assert.equal(rides.b, undefined);
  const at = (wait) => ({ lift_id: 'L', wait_s: wait, measured_at: now - 86400, slot: 21, day_type: 'we' });
  assert.equal(typicalWaits([at(300), at(300)], now).L, undefined, 'two samples are not a pattern');
  assert.equal(typicalWaits([at(240), at(300), at(360), at(3000)], now).L['we-21'], 330);
});
