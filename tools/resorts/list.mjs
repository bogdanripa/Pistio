// The resorts with a page of their own: every one in live-status/resorts that has a connector, so a new one shows up by itself.
// Names and addresses come from the connector; names.json has the few that read better another way. An address stays for good.

import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { catalog } from '../articles/map.mjs';

const root = new URL('../../', import.meta.url);
/** Built into the apps under an id of their own (server/areaids.js): the catalog's id has the place and country. */
const CATALOG = { 'madonna-di-campiglio': 'ska-fd830ae87b' };

/** "Drumul Roșu" -> "drumul-rosu": what stands in an address. */
export const slugOf = (s) => s.replace(/ß/g, 'ss').replace(/ł/gi, 'l').replace(/ø/gi, 'o').replace(/æ/gi, 'ae').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60).replace(/-+$/, '');

export function resorts() {
  const dir = new URL('live-status/resorts/', root), names = JSON.parse(readFileSync(new URL('names.json', import.meta.url), 'utf8')), areas = new Map(catalog().map((a) => [a.id, a]));
  const all = readdirSync(dir).filter((id) => existsSync(new URL(`${id}/connector.json`, dir))).map((id) => {
    const spec = JSON.parse(readFileSync(new URL(`${id}/connector.json`, dir), 'utf8')), area = areas.get(CATALOG[id] || id);
    if (!area) throw new Error(`${id} isn't in shared/catalog/skiareas.tsv`);
    const name = names[id]?.name || spec.name;
    return { id, area, name, slug: names[id]?.slug || slugOf(name), country: area.country, tz: spec.timeZone, source: spec.source, thirdParty: spec.thirdParty || null };
  }).sort((a, b) => a.name.localeCompare(b.name, 'en'));
  const twice = all.find((r, i) => !r.slug || all.findIndex((o) => o.slug === r.slug) !== i);
  if (twice) throw new Error(`${twice.id}: the address /resorts/${twice.slug}/ is taken. Give it another in tools/resorts/names.json`);
  return all;
}
