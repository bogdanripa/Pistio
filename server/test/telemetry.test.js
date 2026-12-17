import { test } from 'node:test';
import assert from 'node:assert/strict';
import { cleanSamples, liveWaits, cleanLogs, MAX_SAMPLES_PER_POST } from '../telemetry.js';

const now = 1_800_000_000;

test('queue samples: bad ones are dropped, good ones kept', () => {
  const { area, samples } = cleanSamples({ area: 'madonna', samples: [
    { liftId: 'w1', wait: 240.4, measuredAt: now - 60 },
    { liftId: 'w1', wait: -5, measuredAt: now },
    { liftId: 'w1', wait: 99999, measuredAt: now },
    { liftId: 'w2', wait: 60, measuredAt: now + 3600 },
    { liftId: '', wait: 60, measuredAt: now },
    { wait: 60 },
  ] }, now);
  assert.equal(area, 'madonna');
  assert.deepEqual(samples, [{ liftId: 'w1', wait: 240, measuredAt: now - 60 }]);
  assert.deepEqual(cleanSamples({ samples: [] }, now).samples, []);
  assert.equal(cleanSamples({ area: 'a', samples: Array(200).fill({ liftId: 'x', wait: 1, measuredAt: now }) }, now).samples.length,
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
