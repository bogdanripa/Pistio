// What the server does by itself: sweeps every minute or so, clean-ups once a day.

const DAY_MS = 24 * 3600 * 1000;

/**
 * Runs [job] every [ms], first after [first] ms (0: right away; left out: after [ms]). [ms] can be a function giving the
 * wait until the next run. A run that fails is logged and the next one comes as usual; one still going when the next is
 * due is left to finish instead of being started twice. Never keeps the process alive.
 */
export function every(ms, name, job, { first = null, log = console } = {}) {
  let running = false;
  const run = async () => {
    if (running) return;
    running = true;
    try { await job(); } catch (e) { log.error(`${name}:`, e.message); } finally { running = false; }
  };
  if (typeof ms === 'function') {
    const next = () => setTimeout(async () => { await run(); next(); }, ms()).unref();
    if (first === 0) void run().then(next); else next();
    return;
  }
  if (first === 0) void run();
  else if (first !== null) setTimeout(run, first).unref();
  setInterval(run, ms).unref();
}

/** Now and then once a day: clean-ups. */
export const daily = (name, job, options = {}) => every(DAY_MS, name, job, { first: 0, ...options });

/** Until 00:05 UTC, when yesterday is complete. */
export function untilTomorrow(at = new Date()) {
  const next = new Date(at);
  next.setUTCHours(24, 5, 0, 0);
  return next.getTime() - at.getTime();
}

/**
 * What comes in faster than it should be written: it's gathered in memory, and [write] puts all of it away at once, [ms] after
 * the first of it (soon()) or right now (flush()). Never two at a time. What a failed write had is lost, and logged.
 */
export function gathered(ms, name, write, { log = console } = {}) {
  let timer = null, last = Promise.resolve();
  const flush = () => {
    clearTimeout(timer); timer = null;
    last = last.then(write).catch((e) => log.error(`${name}:`, e.message));
    return last;
  };
  return { soon: () => { timer ??= setTimeout(flush, ms).unref(); }, flush };
}
