// Small charts for the staff pages, without a library: columns or a line over days, and meters ("6 of 9").
'use strict';
window.Charts = (() => {
  const { el } = window.Staff;
  const svg = (tag, attrs = {}, text) => { const x = document.createElementNS('http://www.w3.org/2000/svg', tag); for (const [k, v] of Object.entries(attrs)) x.setAttribute(k, v); if (text !== undefined) x.textContent = text; return x; };
  const date = (day, how = { day: 'numeric', month: 'short' }) => new Date(`${day}T12:00:00Z`).toLocaleDateString('en-GB', { ...how, timeZone: 'UTC' });
  const percent = (n, of) => (of ? Math.round((100 * n) / of) : 0);

  /** Whole, round steps up to at least [max]: 0, 1, 2 or 0, 20, 40. */
  function steps(max) {
    let step = 1;
    for (let p = 1; max / step > 4; p *= 10) for (const k of [1, 2, 5]) { step = k * p; if (max / step <= 4) break; }
    const top = Math.max(1, Math.ceil(max / step)) * step;
    return Array.from({ length: top / step + 1 }, (_, i) => i * step);
  }

  /**
   * [series]: [{ name, values, apart? }], one value per day, null where nothing was counted. kind 'columns' stacks
   * them, 'line' draws the first. Pointing, tapping or the arrow keys show a day's numbers.
   */
  function overDays({ days, series, kind, label }) {
    const box = el('div', { className: 'chart', tabIndex: 0 }), tip = el('div', { className: 'tip', hidden: true });
    box.setAttribute('role', 'img'); box.setAttribute('aria-label', label);
    let at = null, place = () => {};
    const H = 210, TOP = 26, BOTTOM = 28, floor = H - BOTTOM;
    function draw() {
      const W = Math.round(box.clientWidth); if (!W) return;
      const totals = days.map((_, i) => series.reduce((n, s) => n + (s.values[i] || 0), 0));
      const ticks = steps(Math.max(...totals)), top = ticks.at(-1);
      const LEFT = 12 + 8 * top.toLocaleString('en').length, RIGHT = 10, slot = (W - LEFT - RIGHT) / days.length;
      const x = (i) => LEFT + slot * (i + 0.5), y = (v) => floor - ((floor - TOP) * v) / top;
      const s = svg('svg', { viewBox: `0 0 ${W} ${H}`, height: H, 'aria-hidden': 'true' });
      for (const t of ticks) { s.append(svg('line', { x1: LEFT, x2: W - RIGHT, y1: y(t), y2: y(t), class: t ? 'grid' : 'base' }), svg('text', { x: LEFT - 8, y: y(t) + 4, 'text-anchor': 'end' }, t.toLocaleString('en'))); }
      const here = svg('line', { y1: TOP - 8, y2: floor, class: 'here', visibility: 'hidden' }); s.append(here);
      if (kind === 'line') {
        const v = series[0].values, points = v.map((n, i) => `${x(i)},${y(n)}`);
        s.append(svg('path', { class: 'area', d: `M${x(0)},${floor}L${points.join('L')}L${x(v.length - 1)},${floor}Z` }), svg('path', { class: 'line', d: `M${points.join('L')}` }));
        const last = v.length - 1; s.append(svg('circle', { class: 'dot', r: 5, cx: x(last), cy: y(v[last]) }), svg('text', { class: 'now', x: Math.min(x(last), W - 12), y: y(v[last]) - 11, 'text-anchor': 'end' }, v[last].toLocaleString('en')));
      } else {
        const w = Math.max(2, Math.min(24, slot - (slot > 6 ? 4 : 1)));
        days.forEach((_, i) => {
          const parts = series.map((p) => ({ n: p.values[i] || 0, apart: p.apart })).filter((p) => p.n); let from = 0;
          parts.forEach((p, k) => {
            const end = k === parts.length - 1, low = y(from) - (k ? 2 : 0), high = y(from + p.n), r = end ? Math.min(4, w / 2, low - high) : 0, l = x(i) - w / 2; from += p.n;
            s.append(svg('path', { class: `bar${p.apart ? ' apart' : ''}`, d: `M${l},${low}V${high + r}Q${l},${high} ${l + r},${high}H${l + w - r}Q${l + w},${high} ${l + w},${high + r}V${low}Z` }));
          });
        });
      }
      const every = Math.max(1, Math.ceil(64 / slot));
      // Counted back from the last day, so that today always has its date.
      for (let i = days.length - 1; i >= 0; i -= every) { if (x(i) < LEFT + 14 && days.length > 1) break; s.append(svg('text', { x: Math.min(x(i), W - 22), y: H - 6, 'text-anchor': 'middle' }, date(days[i]))); }
      box.replaceChildren(s, tip);
      place = (i) => {
        at = i; tip.hidden = i === null; here.setAttribute('visibility', i === null ? 'hidden' : 'visible'); if (i === null) return;
        here.setAttribute('x1', x(i)); here.setAttribute('x2', x(i));
        tip.replaceChildren(el('b', { textContent: date(days[i], { weekday: 'short', day: 'numeric', month: 'short' }) }), ...series.map((p) => el('div', { textContent: `${p.name}: ${p.values[i] ?? 'not counted'}` })));
        tip.style.left = `${Math.max(0, Math.min(x(i) - tip.offsetWidth / 2, W - tip.offsetWidth))}px`;
      };
      s.onpointermove = s.onpointerdown = (e) => place(Math.max(0, Math.min(days.length - 1, Math.floor((e.clientX - s.getBoundingClientRect().left - LEFT) / slot))));
      s.onpointerleave = (e) => { if (e.pointerType === 'mouse') place(null); };
      if (at !== null) place(Math.min(at, days.length - 1));
    }
    box.onkeydown = (e) => { const by = { ArrowLeft: -1, ArrowRight: 1 }[e.key]; if (e.key === 'Escape') place(null); if (by) { e.preventDefault(); place(Math.max(0, Math.min(days.length - 1, (at ?? days.length) + by))); } };
    box.onblur = () => place(null);
    new ResizeObserver(draw).observe(box);
    return box;
  }

  const keys = (series) => el('div', { className: 'keys' }, ...series.map((s) => el('span', {}, el('i', { className: s.apart ? 'apart' : '' }), s.name)));

  /** "Have a friend  6 of 9 · 67%" above its bar. */
  function meter(name, n, of, hint) {
    const fill = el('i'); fill.style.width = `${percent(n, of)}%`;
    return el('div', { className: 'meter' }, el('div', {}, el('span', { textContent: name }), el('b', { textContent: of ? `${n.toLocaleString('en')} of ${of.toLocaleString('en')} · ${percent(n, of)}%` : 'Nobody yet' })), ...(hint ? [el('small', { textContent: hint })] : []), el('span', { className: 'track' }, fill));
  }

  function table(labels, rows) {
    const line = (tag, cells) => el('tr', {}, ...cells.map((c) => el(tag, { textContent: c ?? '–', className: c === null ? 'none' : '' })));
    const scroll = el('div', { className: 'scroll', tabIndex: 0 }, el('table', { className: 'numbers' }, el('thead', {}, line('th', labels)), el('tbody', {}, ...rows.map((r) => line('td', r)))));
    // A fade at the right edge while there is more to scroll to.
    const box = el('div', { className: 'numbers-box' }, scroll), fade = () => box.classList.toggle('goes-on', scroll.scrollWidth - scroll.clientWidth - scroll.scrollLeft > 4);
    scroll.onscroll = fade; new ResizeObserver(fade).observe(scroll);
    return box;
  }
  const panel = (title, sub, ...kids) => el('section', { className: 'panel' }, el('h2', { textContent: title }), ...(sub ? [el('p', { className: 'sub', textContent: sub })] : []), ...kids);
  return { overDays, keys, meter, table, panel, percent, date };
})();
