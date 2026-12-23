// What the fields of an event do, at /partners and on the staff's page: suggest resorts, finish web addresses, and show and shrink a photo.
'use strict';
window.PistioForms = (() => {
  // "Poiana Brasov" and "poiana brașov" are the same place to someone typing.
  const plain = (s) => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/ł/g, 'l').replace(/ø/g, 'o').replace(/ß/g, 'ss').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
  let list = null;
  const resorts = () => (list ??= fetch('/api/resort-names').then((r) => { if (!r.ok) throw new Error(r.status); return r.json(); })
    .then((j) => j.resorts.map(([name, country, lat, lon]) => ({ name, country, lat, lon, key: plain(name) }))).catch(() => { list = null; return []; }));

  /** The best few for what's typed: names that begin with it, then names with a word that does. */
  function find(all, typed, max = 7) {
    const q = plain(typed); if (q.length < 2) return [];
    const at = (r) => (r.key.startsWith(q) ? 0 : ` ${r.key}`.includes(` ${q}`) ? 1 : 2);
    return all.map((r) => [at(r), r]).filter(([n]) => n < 2).sort((a, b) => a[0] - b[0] || a[1].key.length - b[1].key.length || a[1].key.localeCompare(b[1].key)).slice(0, max).map(([, r]) => r);
  }

  /** Suggestions under [input]; any other town is fine too. A pick also sets the [country] list. */
  function suggestResorts(input, country, picked = () => {}) {
    const box = document.createElement('span'), ul = document.createElement('ul'); let shown = [], on = -1;
    box.className = 'pick'; ul.id = `${input.name}-list`; ul.hidden = true; ul.setAttribute('role', 'listbox'); ul.setAttribute('aria-label', 'Resorts');
    input.replaceWith(box); box.append(input, ul);
    for (const [k, v] of Object.entries({ role: 'combobox', autocomplete: 'off', 'aria-autocomplete': 'list', 'aria-controls': ul.id, 'aria-expanded': 'false', spellcheck: 'false' })) input.setAttribute(k, v);
    const label = input.closest('label')?.querySelector('.name'); if (label) { label.id ||= `${input.name}-name`; input.setAttribute('aria-labelledby', label.id); }
    const nation = (code) => [...country.options].find((o) => o.value === code)?.textContent || '';
    const close = () => { ul.hidden = true; on = -1; input.setAttribute('aria-expanded', 'false'); input.removeAttribute('aria-activedescendant'); };
    const mark = (i) => { on = i; [...ul.children].forEach((li, n) => li.setAttribute('aria-selected', String(n === i))); if (i < 0) input.removeAttribute('aria-activedescendant'); else { input.setAttribute('aria-activedescendant', ul.children[i].id); ul.children[i].scrollIntoView({ block: 'nearest' }); } };
    const choose = (r) => {
      input.value = r.name; if (nation(r.country)) country.value = r.country; close();
      for (const x of [input, country]) x.dispatchEvent(new Event('input', { bubbles: true })); close(); picked(r);
    };
    async function show() {
      const typed = input.value, all = await resorts(); if (typed !== input.value || document.activeElement !== input) return;
      shown = find(all, typed); if (!shown.length || (shown.length === 1 && shown[0].name === typed && country.value === shown[0].country)) return close();
      ul.replaceChildren(...shown.map((r, i) => { const li = document.createElement('li'), where = document.createElement('small'); li.id = `${ul.id}-${i}`; li.setAttribute('role', 'option'); li.setAttribute('aria-selected', 'false');
        where.textContent = nation(r.country); li.append(r.name, where); li.addEventListener('click', (e) => { e.preventDefault(); choose(r); }); return li; }));
      ul.hidden = false; on = -1; input.removeAttribute('aria-activedescendant'); input.setAttribute('aria-expanded', 'true');
    }
    ul.addEventListener('mousedown', (e) => e.preventDefault()); // the box keeps the focus
    input.addEventListener('focus', resorts); input.addEventListener('blur', close);
    input.addEventListener('input', (e) => { if (e.isTrusted) show(); });
    input.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowDown' && ul.hidden) { e.preventDefault(); show(); return; }
      if (ul.hidden) return;
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); const n = shown.length; mark(e.key === 'ArrowDown' ? (on + 1) % n : (on < 1 ? n : on) - 1); }
      else if (e.key === 'Enter' && on >= 0) { e.preventDefault(); choose(shown[on]); }
      else if (e.key === 'Escape') { e.preventDefault(); close(); }
    });
  }

  /** "race.ro" becomes "https://race.ro" when leaving the box. */
  const webAddress = (s) => { const v = s.trim(); return !v ? '' : /^[a-z][a-z0-9+.-]*:/i.test(v) ? v.replace(/^http:/i, 'https:') : `https://${v.replace(/^\/+/, '')}`; };
  const finishAddress = (input) => input.addEventListener('blur', () => { const v = webAddress(input.value); if (v !== input.value) { input.value = v; input.dispatchEvent(new Event('input', { bubbles: true })); } });

  // A photo leaves smaller, as a plain JPEG: quicker to send, and without the place it was taken.
  async function shrink(file) {
    const p = await createImageBitmap(file, { imageOrientation: 'from-image' });
    const c = document.createElement('canvas'), k = Math.min(1, 1600 / Math.max(p.width, p.height));
    c.width = Math.round(p.width * k); c.height = Math.round(p.height * k);
    const x = c.getContext('2d'); x.fillStyle = '#fff'; x.fillRect(0, 0, c.width, c.height); x.drawImage(p, 0, 0, c.width, c.height);
    for (const q of [0.85, 0.7, 0.5, 0.3]) { const s = c.toDataURL('image/jpeg', q); if (s.length < 1300000) return { url: s, base64: s.split(',')[1], width: p.width, height: p.height }; }
    throw new Error('too big');
  }

  /**
   * A .snap field: its file input, preview and "Remove". Returns { photo(): shrunk photo, null, or throws when it can't be read;
   * show(url, removable): a picture that's already there }. [changed] hears of a new one, a removed one (null) and an unreadable one (undefined).
   */
  function photoField(root, changed = () => {}) {
    const input = root.querySelector('input[type=file]'), figure = root.querySelector('figure'), img = root.querySelector('img'), text = root.querySelector('figcaption'), choose = root.querySelector('.choose span'), drop = root.querySelector('.drop');
    let turn = 0, now = Promise.resolve(null);
    const draw = (url, note) => { figure.hidden = !url; drop.hidden = !url; if (url) img.src = url; else img.removeAttribute('src'); text.textContent = note; choose.textContent = url ? 'Choose another photo' : 'Add a photo'; };
    const NOTE = 'This is how the app crops it.';
    input.addEventListener('change', async () => {
      const file = input.files[0]; if (!file) return;
      const mine = ++turn; now = shrink(file); now.catch(() => {});
      try { const p = await now; if (mine !== turn) return; draw(p.url, `${file.name}. ` + (p.width < 1000 ? `${NOTE} It’s only ${p.width} pixels wide, so it may look blurry.` : NOTE)); changed(p); } catch { if (mine === turn) { draw(null, ''); changed(undefined); } }
    });
    drop.addEventListener('click', () => { turn++; now = Promise.resolve(null); input.value = ''; draw(null, ''); changed(null); });
    return { input, photo: () => now, show(url, removable = true) { turn++; now = Promise.resolve(null); input.value = ''; draw(url, url ? NOTE : ''); if (!removable) drop.hidden = true; } };
  }
  return { plain, find, shrink, suggestResorts, webAddress, finishAddress, photoField };
})();
