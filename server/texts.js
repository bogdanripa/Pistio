/**
 * What the server writes to people (notifications), in their language: strings/<language>.json.
 * `const t = texts(lang); t('freshSnow', { cm: 20, place: 'Sinaia' })`. The apps have their own files (shared/strings).
 */
import { readFileSync } from 'node:fs';

export const LANGUAGES = ['en', 'ro', 'it', 'pl', 'fr', 'de'];
const files = Object.fromEntries(LANGUAGES.map((l) => [l, JSON.parse(readFileSync(new URL(`./strings/${l}.json`, import.meta.url), 'utf8'))]));

/** The texts of a language; English for one we don't have. */
export function texts(lang) {
  const code = Object.hasOwn(files, lang ?? '') ? lang : 'en';
  const file = files[code];
  const t = (key, args = {}) => {
    if (!Object.hasOwn(file, key)) throw new Error(`strings/${code}.json has no "${key}"`);
    return file[key].replace(/\{(\w+)\}/g, (slot, name) => (args[name] === undefined ? slot : String(args[name])));
  };
  t.lang = code;
  t.has = (key) => Object.hasOwn(file, key);
  return t;
}
