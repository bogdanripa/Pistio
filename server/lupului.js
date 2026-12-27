// Lupului in Poiana Brașov is one way on OpenStreetMap, and its resort opens and closes its two zones apart. It's split in the
// published maps (maps.js), so a route can use the open part and stay off the closed one. Only this slope: no other resort does this.

/** Raise it when the split changes: the files already published are then gone through again. */
export const LUPULUI_RULES = 1;

/** The slope, and its point where the way to the bottom of the Ruia chairlift leaves it (live-status/resorts/ska-e057dafbfd/notes.md). */
const LUPULUI = 208664632, TO_RUIA = 468083786;
/** Our own id for the part above that point, below those of the slopes skiers found (foundslopes.js). The rest keeps OpenStreetMap's. */
const UPPER = 700_000_208_664_632;

/** [elements] of a map with Lupului in two. When it's split already, or no longer has that point, it stays as it is. */
export function splitLupului(elements) {
  const way = elements.find((e) => e.type === 'way' && e.id === LUPULUI), at = way?.nodes?.indexOf(TO_RUIA) ?? -1;
  if (at < 1 || at === way.nodes.length - 1) return elements;
  return elements.flatMap((e) => (e === way ? [{ ...way, id: UPPER, nodes: way.nodes.slice(0, at + 1) }, { ...way, nodes: way.nodes.slice(at) }] : [e]));
}
