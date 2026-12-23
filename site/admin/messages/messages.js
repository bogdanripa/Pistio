// /admin/messages/: typed messages someone reported. Data and rules: server/moderation.js.
'use strict';
(() => {
  const { el, ask, day } = window.Staff, { button, text, section, card, open } = window.Desk;
  const allow = (at, id, name) => decide(at, { userId: id, action: 'allow_texts' }, `${name} can type messages again.`);
  function report(r) {
    const at = card(text('h3', `Written by ${r.name}`), text('p', `Reported ${day(r.at)}`, 'meta'),
      ...(r.reports > 1 || r.textsStopped ? [el('div', { className: 'tags' }, ...(r.reports > 1 ? [text('span', `Reported ${r.reports} times`, 'tag alert')] : []), ...(r.textsStopped ? [text('span', 'Already stopped', 'tag')] : []))] : []),
      ...r.messages.map((m) => el('p', { className: 'push' }, m.text, text('small', day(m.at)))),
      el('div', { className: 'bar' }, ...(r.textsStopped ? [] : [button(`Stop their messages`, async () => { if (await ask(`Stop ${r.name} from typing messages to anyone?`, 'Stop them')) decide(at, { id: r.id, action: 'stop_texts' }, `${r.name} can’t type messages any more.`); }, 'bad')]),
        button(r.textsStopped ? 'Close the report' : 'Nothing wrong here', () => decide(at, { id: r.id, action: 'dismiss' }, 'The report is closed.'))));
    return at;
  }
  function person(u) {
    const at = card(text('h3', u.name), text('p', 'Can’t type messages'), el('div', { className: 'bar' }, button('Let them write again', () => allow(at, u.id, u.name))));
    return at;
  }
  const decide = open('messages', (l) => [section('Waiting for you', l.reports.map(report), 'Nothing was reported.'), ...(l.stopped.length ? [section('Stopped', l.stopped.map(person), '')] : [])]);
})();
