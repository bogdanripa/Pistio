// The rules of Events (eventrules.js), on the cases the apps are tested on too.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { COUNTRIES, audienceSummary, cleanEvent, dateRange, discoverableUntil, externalUrl, interval, isMultiDay, matches, reminder, slugOf } from '../eventrules.js';

const cases = JSON.parse(readFileSync(new URL('../../shared/src/jvmTest/resources/event-rules.json', import.meta.url), 'utf8'));

test('the same countries as the apps', () => assert.equal(COUNTRIES.join(' '), cases.countries));

for (const c of cases.audience) {
  test(`audience: ${c.name}`, () => assert.equal(matches(c.rule, { home: c.home, current: c.current, at: c.at }, c.pin), c.want));
}

for (const c of cases.times) {
  test(`time: ${c.name}`, () => {
    assert.deepEqual({ ...interval(c.event), discoverableUntil: discoverableUntil(c.event), multiDay: isMultiDay(c.event) },
      { startsAt: c.startsAt, endsAt: c.endsAt, discoverableUntil: c.discoverableUntil, multiDay: c.multiDay });
    if (c.reminder) assert.deepEqual(reminder(c.event, c.reminder.tz), { at: c.reminder.at, until: c.reminder.until });
  });
}

const good = {
  title: { en: 'Concert', ro: 'Concert' }, description: { en: 'A band.', ro: 'O trupă.' }, organizer: 'Bradul', venue: 'Bradul', country: 'RO',
  tz: 'Europe/Bucharest', startDate: '2027-02-06', startTime: '19:00', audience: { everyone: true },
};

test('a listing needs its essentials, and optional things stay out when they are missing', () => {
  const { data, problems } = cleanEvent(good);
  assert.deepEqual(problems, {});
  for (const k of ['pin', 'url', 'endDate', 'endTime', 'price', 'free', 'coverAlt']) assert.ok(!(k in data), k);
  assert.deepEqual(Object.keys(cleanEvent({}).problems).sort(), ['audience', 'country', 'description', 'organizer', 'startDate', 'title', 'tz', 'venue']);
});

test('reversed dates, half a pin, a page that is not https and a distance without a pin are refused', () => {
  const p = (x) => cleanEvent({ ...good, ...x }).problems;
  assert.ok(p({ endDate: '2027-02-05' }).endDate);
  assert.ok(p({ endTime: '18:00' }).endDate);
  assert.ok(p({ endTime: '19:00' }).endDate);
  assert.ok(p({ startDate: '2027-02-30' }).startDate);
  assert.ok(p({ pin: { lat: 45 } }).pin);
  assert.ok(p({ pin: { lat: 0, lon: 0 } }).pin);
  assert.ok(p({ url: 'http://example.com' }).url);
  assert.ok(p({ url: 'javascript:alert(1)' }).url);
  assert.ok(p({ audience: { any: [{ within: 100 }] } }).audience);
  assert.ok(p({ audience: undefined }).audience);
  assert.deepEqual(p({ endDate: '2027-02-06' }), {});
  assert.equal(externalUrl('https://user:pw@example.com/'), null);
  assert.equal(externalUrl('https://localhost/'), null);
});

test('words', () => {
  assert.equal(audienceSummary({ any: [{ home: ['RO'] }, { current: ['RO'] }] }), 'Home country is Romania, or in Romania when opening Pistio');
  assert.equal(audienceSummary({ all: [{ home: ['RO', 'MD'] }, { within: 100 }] }, { lat: 45, lon: 25 }), 'Home country is Romania or Moldova, and less than 100 km from the venue');
  assert.equal(audienceSummary(undefined), 'Nobody yet');
  assert.equal(dateRange({ startDate: '2027-03-13', endDate: '2027-03-20' }, 'en', 2027), '13–20 March');
  assert.equal(dateRange({ startDate: '2027-03-13', endDate: '2027-03-20' }, 'ro', 2027), '13–20 martie');
  assert.equal(dateRange({ startDate: '2026-12-30', endDate: '2027-01-02' }, 'en', 2026), '30 December 2026 – 2 January 2027');
  assert.equal(dateRange({ startDate: '2027-01-02' }, 'en', 2026), '2 January 2027');
  assert.equal(slugOf('Snow Fest Les 2 Alpes', '2027-03-20'), 'snow-fest-les-2-alpes-2027');
  assert.equal(slugOf('Întâlnire la schi 2027', '2027-03-20'), 'intalnire-la-schi-2027');
});
