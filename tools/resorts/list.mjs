// The resorts with a page of their own: every one in live-status/resorts that has a connector, so a new one shows up by itself.
// Names and addresses come from the connector; names.json has the few that read better another way. An address stays for good.

import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { INSIDE } from '../../server/areaids.js';
import { catalog } from '../articles/map.mjs';

const root = new URL('../../', import.meta.url);
/** Built into the apps under an id of their own (server/areaids.js): the catalog's id has the place and country. */
const CATALOG = { 'madonna-di-campiglio': 'ska-fd830ae87b' };

/** "Drumul Roșu" -> "drumul-rosu": what stands in an address. */
export const slugOf = (s) => s.replace(/ß/g, 'ss').replace(/ł/gi, 'l').replace(/ø/gi, 'o').replace(/æ/gi, 'ae').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60).replace(/-+$/, '');

/** Resorts with a page but no live status: more.tsv, picked by hand from those whose map has 3 lifts or more, 8 named slopes or more, and colours.
 *  One that gets a connector moves over to [resorts] and keeps its address. */
const extra = () => readFileSync(new URL('more.tsv', import.meta.url), 'utf8').trim().split('\n').slice(1).map((l) => { const [id, name, tz, site, hours] = l.split('\t'); return { id, name, tz, source: site || null, hours: hours ? hours.split('|') : null, slug: slugOf(name.replace(/ \(.*\)/, '').replace(/['’]/g, '')) }; });
export function others() {
  const own = resorts(), had = new Set(own.map((r) => r.area.id)), areas = new Map(catalog().map((a) => [a.id, a])), slugs = new Set(own.map((r) => r.slug)), out = [];
  for (const r of extra()) {
    const area = areas.get(r.id);
    if (!area) throw new Error(`${r.id} in more.tsv isn't in shared/catalog/skiareas.tsv`);
    if (had.has(r.id)) continue;
    if (!r.slug || slugs.has(r.slug)) throw new Error(`${r.id}: the address /resorts/${r.slug}/ is taken`);
    slugs.add(r.slug); out.push({ ...r, area, country: area.country, thirdParty: null, quiet: true });
  }
  return out.sort((a, b) => a.name.localeCompare(b.name, 'en'));
}

/** The pieces of our map that the live list of [r] is matched to. */
export const listedOf = (r) => new Set(r.quiet ? [] : Object.values(JSON.parse(readFileSync(new URL(`live-status/resorts/${r.board || r.id}/connector.json`, root), 'utf8')).items || {}).flat());

export function resorts() {
  const dir = new URL('live-status/resorts/', root), names = JSON.parse(readFileSync(new URL('names.json', import.meta.url), 'utf8')), areas = new Map(catalog().map((a) => [a.id, a])), before = new Map(extra().map((r) => [r.id, r]));
  const all = readdirSync(dir).filter((id) => existsSync(new URL(`${id}/connector.json`, dir))).map((id) => {
    const spec = JSON.parse(readFileSync(new URL(`${id}/connector.json`, dir), 'utf8')), area = areas.get(CATALOG[id] || id);
    if (!area) throw new Error(`${id} isn't in shared/catalog/skiareas.tsv`);
    const name = names[id]?.name || before.get(id)?.name || spec.name;
    return { id, area, name, slug: names[id]?.slug || before.get(id)?.slug || slugOf(name), country: area.country, tz: spec.timeZone, source: spec.source, thirdParty: spec.thirdParty || null };
  });
  // Inside a bigger ski area, told by its board (server/areaids.js): live too. [board]: whose connector it is.
  for (const r of extra()) {
    const whole = INSIDE[r.id] && all.find((o) => o.id === INSIDE[r.id]), area = areas.get(r.id);
    if (whole && area && !all.some((o) => o.id === r.id)) all.push({ ...r, area, country: area.country, thirdParty: whole.thirdParty, board: whole.id });
  }
  all.sort((a, b) => a.name.localeCompare(b.name, 'en'));
  const twice = all.find((r, i) => !r.slug || all.findIndex((o) => o.slug === r.slug) !== i);
  if (twice) throw new Error(`${twice.id}: the address /resorts/${twice.slug}/ is taken. Give it another in tools/resorts/names.json`);
  return all;
}
