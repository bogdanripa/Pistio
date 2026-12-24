// Places skiers go to that OpenStreetMap doesn't have (yet). They're added to the published maps (maps.js), so installed
// apps get them without an update. Once OpenStreetMap has one, take it off this list.

/** Raise it when the list below changes: the files already published are then gone through again. */
export const PLACES_RULES = 1;

/** Ids of our own, far above OpenStreetMap's. */
const FIRST_ID = 9_000_000_000_000_000;

const PLACES = [
  // Bogdan, who skis there, 2026-12-24: next to blue 17, by the bottom of drag lift 9. Not "Apres Ski - Valea Soarelui", 600 m lower.
  { lat: 45.3594573, lon: 25.4822841, tags: { amenity: 'bar', name: 'Apres ski Panoramic' } },
];

/** [elements] of a map with our places inside [box] (minLat, minLon, maxLat, maxLon) added, unless it already has one called so. */
export function withPlaces(elements, [minLat, minLon, maxLat, maxLon], places = PLACES) {
  const osm = elements.filter((e) => !(e.type === 'node' && e.id >= FIRST_ID));
  const names = new Set(osm.map((e) => e.tags?.name?.toLowerCase()).filter(Boolean));
  const missing = places.map((p, i) => ({ type: 'node', id: FIRST_ID + i, ...p }))
    .filter((p) => p.lat >= minLat && p.lat <= maxLat && p.lon >= minLon && p.lon <= maxLon && !names.has(p.tags.name.toLowerCase()));
  return missing.length || osm.length < elements.length ? [...osm, ...missing] : elements;
}
