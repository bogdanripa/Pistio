// The language files: the same texts, with the same names to fill in, in every language.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { LANGUAGES, texts } from '../texts.js';
import { CODES, groupText, messageText } from '../messages.js';

const read = (file) => readFileSync(new URL(`../${file}`, import.meta.url), 'utf8');
const en = JSON.parse(read('strings/en.json'));
const slots = (s) => [...new Set([...s.matchAll(/\{(\w+)\}/g)].map((m) => m[1]))].sort();

test('all languages have the same texts and fill in the same names', () => {
  for (const lang of LANGUAGES) {
    const file = JSON.parse(read(`strings/${lang}.json`));
    assert.deepEqual(Object.keys(file), Object.keys(en), lang);
    for (const key of Object.keys(en)) assert.deepEqual(slots(file[key]), slots(en[key]), `${lang} ${key}`);
  }
});

test('fills in names, and speaks English for a language we do not have', () => {
  assert.equal(texts('ro')('freshSnow', { cm: 20, place: 'Sinaia' }), '20 cm de zăpadă proaspătă la Sinaia');
  assert.equal(texts('de')('someone'), 'Jemand');
  assert.equal(texts('es')('someone'), 'Someone');
  assert.equal(texts(null)('someone'), 'Someone');
  assert.throws(() => texts('ro')('nope'));
});

test('every text the code asks for by name exists', () => {
  for (const file of readdirSync(new URL('..', import.meta.url)).filter((f) => f.endsWith('.js'))) {
    for (const [, key] of read(file).matchAll(/\b(?:t|say)\('(\w+)'/g)) assert.ok(key in en, `${file}: ${key}`);
  }
});

test('every quick message has its words, for one friend and for a group', () => {
  for (const code of CODES) for (const lang of LANGUAGES) for (const place of [null, 'Fortini']) {
    for (const words of [messageText, groupText]) {
      const said = words({ code, place, placeKind: 'way', etaMin: 5 }, lang);
      assert.ok(said && !said.includes('{'), `${lang} ${code}: ${said}`);
    }
  }
});
