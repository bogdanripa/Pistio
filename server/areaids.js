// Ski areas that phones know under more than one id. Whatever compares or looks up areas by id goes through here, or people at
// the same ski area don't see each other, their lift waits or their reports.

/** Two ski areas are built into the apps under an id of their own next to the catalog's (ResortInfo.presets in shared/). Here each is
 *  one: the id its live status connector's folder has.
 *  The osm- ids: builds up to 57 could swap to OpenStreetMap's copy of the ski area they were in when the map was moved past its edge. */
const SAME_AREA = { 'poiana-brasov': 'ska-e057dafbfd', 'ska-fd830ae87b': 'madonna-di-campiglio',
  'osm-poiana-brașov-4558-2555': 'ska-e057dafbfd', 'osm-sinaia-4536-2551': 'ska-249b71bbd0', 'osm-livigno-4653-1012': 'ska-4c87ad2b81' };

/** The one id [id]'s ski area goes by here. */
export const liveArea = (id) => (Object.hasOwn(SAME_AREA, id) ? SAME_AREA[id] : id);

/** Every id [id]'s ski area may be stored under, for `area = ANY(...)`. */
export function areaIds(id) {
  const one = liveArea(id);
  return [one, ...Object.keys(SAME_AREA).filter((other) => SAME_AREA[other] === one)];
}

/**
 * Ski areas of our catalog that lie inside a bigger one whose board has them all. They have no connector. Their
 * status is the bigger one's, only what is on their own map (onMapOf), and whoever is there has the bigger one's board read.
 * Les 3 Vallées: Courchevel, Méribel, Les Ménuires, Val Thorens, Val Thorens - Orelle and Orelle. Zermatt - Breuil-Cervinia: Valtournenche.
 * Val di Fassa: Belvedere - Col Rodella - Passo Pordoi, Buffaure - Ciampac and Vigo di Fassa - Ciampedie.
 */
export const INSIDE = {
  'ska-23365b5cea': 'ska-68b126bc31', 'ska-e13d9d82f7': 'ska-68b126bc31', 'ska-b66cd0bd82': 'ska-68b126bc31', 'ska-3ab7375c47': 'ska-68b126bc31', 'ska-13ba869607': 'ska-68b126bc31',
  'ska-075db54045': 'ska-68b126bc31',
  'ska-097fee0cf5': 'ska-fc76f378a2', 'ska-ae637e469a': 'ska-9b2093b6f5', 'ska-3bfbf3fc95': 'ska-9b2093b6f5', 'ska-8ff7c34b93': 'ska-9b2093b6f5',
};
/** The bigger ski area [id] lies in, or null. */
export const wholeOf = (id) => (Object.hasOwn(INSIDE, id) ? INSIDE[id] : null);
