/**
 * An answer that's the same for everyone at a ski area, kept for [ttlS] seconds: phones there ask for it every few
 * minutes and it reads months of samples. Phones asking at the same moment share one computation. A failed one isn't
 * kept. `forget(area)` when something new came in. At most [max] areas; the oldest answer goes first.
 */
export function areaCache(compute, { ttlS = 60, max = 200, now = () => Date.now() / 1000 } = {}) {
  const kept = new Map();
  return {
    get(area) {
      const old = kept.get(area);
      if (old && now() - old.at < ttlS) return old.answer;
      const entry = { at: now(), answer: Promise.resolve().then(() => compute(area)) };
      kept.delete(area);
      kept.set(area, entry);
      entry.answer.catch(() => { if (kept.get(area) === entry) kept.delete(area); });
      if (kept.size > max) kept.delete(kept.keys().next().value);
      return entry.answer;
    },
    forget(area) { kept.delete(area); },
  };
}
