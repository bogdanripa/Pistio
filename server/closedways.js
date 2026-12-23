// Slopes and lifts that are closed for good stay off the maps (maps.js), so installed apps lose them without an update.
// The shared importer drops the tagged ones too (OsmImporter.closedForGood), for maps a phone gets elsewhere.

/** Raise it when the rules or the list below change: the files already published are then gone through again. */
export const CLOSED_RULES = 1;

/** Closed for good, but OpenStreetMap doesn't say so (yet). Way id -> what it is, and who says it's closed. */
const CLOSED = new Map([
  // azugaski.ro (the operator, 2019: "not opened in recent years"); info-turism-azuga.ro, read 2026-12-23: "nu functioneaza".
  [1469811660, 'Azuga, Teleschi Sorica Sud'],
  // Bogdan, who skis there, 2026-12-23. The operator's list (sinaiago.ro) still has it.
  [239038569, 'Sinaia, Pârtia Nouă'],
]);

/** Whether an Overpass element is a slope or lift that no longer runs. Closed for the day or the season isn't that. */
export function closedForGood({ type, id, tags: t }) {
  if (type !== 'way' || !t || !(t.aerialway || t['piste:type'] || t.railway === 'funicular')) return false;
  if (CLOSED.has(id) || t['piste:abandoned'] === 'yes') return true;
  if (![t.abandoned, t.disused, t.demolished, t.razed].includes('yes')) return false;
  // On a slope that's also a road or an old railway, the tag is about that.
  return !!t.aerialway || t.railway === 'funicular' || !(t.highway || t.railway);
}
