// What the pages with a list and a decision share (closed runs, webcams, messages, problems, campaigns): fetch, draw, decide, fetch again.
'use strict';
window.Desk = (() => {
  const { $, el, call, start, counts } = window.Staff;
  const say = (t) => { $('said').textContent = t; $('said').hidden = !t; };
  const button = (textContent, onclick, className = '') => el('button', { type: 'button', textContent, onclick, className });
  const link = (textContent, href) => el('a', { textContent, href, target: '_blank', rel: 'noopener noreferrer' });
  const text = (tag, textContent, className = '') => el(tag, { textContent, className });
  /** A heading with cards under it, or a sentence when there are none. */
  const section = (title, cards, none) => el('section', {}, text('h2', title), cards.length ? el('div', { className: 'cards' }, ...cards) : text('p', none, 'empty'));
  const card = (...kids) => el('article', { className: 'panel case' }, ...kids.filter(Boolean));

  /** The page [name]: [draw] turns what /api/admin/[name] lists into what's on the page. */
  function open(name, draw) {
    async function load() {
      try { $('desk').replaceChildren(...draw(await call(name))); return true; }
      catch (e) { if (e.message !== 'sign_in') { console.error(e); $('desk').replaceChildren(text('p', 'The list didn’t load. Reload the page in a moment.', 'empty')); } return false; }
    }
    /** Sends a decision from the card [at], says [done], and draws the list again. */
    async function decide(at, body, done) {
      const buttons = [...at.querySelectorAll('button')]; buttons.forEach((b) => { b.disabled = true; }); say('Saving…');
      try { const r = await call(name, body); say(typeof done === 'function' ? done(r) : done); }
      catch (e) {
        buttons.forEach((b) => { b.disabled = false; });
        if (e.message === 'sign_in') return say('');
        if (e.message !== 'not_found') return say('It may not have been saved. Reload the page to see how it stands.');
        say('Someone already dealt with this one.');
      }
      await load(); counts();
    }
    start('moderation', load);
    return decide;
  }
  return { button, link, text, section, card, open, say };
})();
