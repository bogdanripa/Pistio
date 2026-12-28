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
