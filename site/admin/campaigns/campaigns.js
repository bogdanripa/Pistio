// /admin/campaigns/: clicks on each link pistioapp.com/c-<code>, and the names we give them. Data and rules: server/campaigns.js.
'use strict';
(() => {
  const { el, ask, day } = window.Staff, { button, text, section, card, open, say } = window.Desk;
  const num = (n) => n.toLocaleString('en');
  const url = (c) => `https://pistioapp.com/c-${c.code}`;

  function campaign(c) {
    const called = c.name || `c-${c.code}`;
    const input = el('input', { maxLength: 80, value: c.name || '', placeholder: 'For example: Reel, Madonna' });
    const wrong = el('span', { className: 'err', hidden: true, textContent: 'Write a name first.' });
    input.oninput = () => { wrong.hidden = true; input.removeAttribute('aria-invalid'); };
    const save = () => {
      const name = input.value.trim();
      if (!name) { wrong.hidden = false; input.setAttribute('aria-invalid', 'true'); input.focus(); return; }
      decide(at, { code: c.code, name }, `Saved: ${name}.`);
    };
    input.onkeydown = (e) => { if (e.key === 'Enter') save(); };
    const copy = button('Copy link', async () => {
      try { await navigator.clipboard.writeText(url(c)); say(`Copied: ${url(c)}`); } catch { say(`Copying didn’t work. The link is ${url(c)}`); }
    });
    // Naming comes first on a new one. Later it's rare, like removing: both are behind Edit.
    const edit = button('Edit', () => { form.hidden = false; bar.hidden = true; input.focus(); });
    const form = el('div', { className: 'case', hidden: !!c.name }, el('label', { className: 'field' }, text('span', 'Name', 'name'), input, wrong),
      el('div', { className: 'bar' }, button('Save name', save, 'go'), ...(c.name ? [button('Cancel', () => { input.value = c.name; input.oninput(); form.hidden = true; bar.hidden = false; edit.focus(); })] : [copy]),
        button('Remove', async () => {
          if (await ask(`Remove ${called} and its ${num(c.clicks)} ${c.clicks === 1 ? 'click' : 'clicks'}? The link still opens the homepage, and a new click starts it again from 1.`, 'Remove', { bad: true })) decide(at, { code: c.code, remove: true }, `${called} is removed.`);
        })));
    const bar = el('div', { className: 'bar', hidden: !c.name }, ...(c.name ? [copy, edit] : []));
    const at = card(text('h3', c.name || 'No name yet'), text('p', `pistioapp.com/c-${c.code}`, 'meta'),
      el('div', { className: 'clicks' }, text('strong', num(c.clicks)), text('span', c.clicks === 1 ? 'click' : 'clicks')),
      text('p', `${num(c.today)} today, ${num(c.week)} in the last 7 days${c.last ? `. Last one ${day(c.last)}.` : ''}`, 'meta'), bar, form);
    return at;
  }

  const decide = open('campaigns', ({ campaigns }) => {
    const fresh = campaigns.filter((c) => !c.name), named = campaigns.filter((c) => c.name).sort((a, b) => b.clicks - a.clicks);
    if (!campaigns.length) return [section('Your campaigns', [], 'No clicks yet. Share a link like pistioapp.com/c-madonna, and it shows up here after the first click.')];
    return [...(fresh.length ? [section('Waiting for a name', fresh.map(campaign), '')] : []), section('Your campaigns', named.map(campaign), 'None has a name yet.')];
  });
})();
