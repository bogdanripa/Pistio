// What every staff page shares: the Google sign-in, requests to /api/admin, and small helpers. The partners' page uses it
// too, with its own address in <html data-api> and no tabs. These files are public and
// hold nothing private; the server checks who asks on every request. Everything is in functions: a global called open()
// once replaced the browser's, and Google's window couldn't.
'use strict';
window.Staff = (() => {
  const CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
  const API = document.documentElement.dataset.api || '/api/admin/';
  const $ = (id) => document.getElementById(id);
  const el = (tag, props = {}, ...kids) => { const x = Object.assign(document.createElement(tag), props); x.append(...kids); return x; };
  /** Every page of /admin: address, name, who may open it (null: any staff), and its number in /api/admin/waiting. */
  const TABS = [
    ['/admin/', 'Overview', null], ['/admin/website/', 'Website', 'analytics'], ['/admin/map/', 'Map', 'analytics'], ['/admin/events/', 'Events', 'events', 'events'], ['/admin/closed/', 'Closed runs', 'moderation', 'closed'], ['/admin/found/', 'New on the map', 'moderation', 'found'],
    ['/admin/webcams/', 'Webcams', 'moderation', 'webcams'], ['/admin/messages/', 'Messages', 'moderation', 'messages'],
    ['/admin/problems/', 'Problems', 'moderation', 'problems'], ['/admin/campaigns/', 'Campaigns', 'moderation'], ['/admin/analytics/', 'Analytics', 'analytics'],
  ];
  let counted = false, begin = null, begun = false, drawn = false;

  /** [path] under API as JSON; with a [body] it's a POST. Throws Error(code); asks to sign in when that has run out. */
  async function call(path, body, method = body === undefined ? 'GET' : 'POST') {
    const r = await fetch(API + path, method === 'GET' ? {} : { method, headers: { 'content-type': 'application/json' }, body: JSON.stringify(body ?? {}) });
    const j = await r.json().catch(() => ({}));
    if (r.status === 401) { askSignIn(); throw new Error('sign_in'); }
    if (!r.ok) throw new Error(j.error || r.status);
    return j;
  }

  // What's typed on the page stays while signing in again: Google's sign-in lasts an hour.
  function askSignIn(why = '') {
    $('signin').hidden = false; $('signinError').textContent = why;
    if (drawn) return; drawn = true;
    const s = el('script', { src: 'https://accounts.google.com/gsi/client', async: true });
    s.onerror = () => { drawn = false; $('signinError').textContent = 'Google’s sign-in didn’t load. Check your connection, or what blocks it, and reload the page.'; };
    s.onload = () => {
      window.google.accounts.id.initialize({ client_id: CLIENT, callback: async ({ credential }) => {
        $('signinError').textContent = 'Signing in…';
        try { signedIn(await call('session', { credential })); }
        catch (e) { $('signinError').textContent = e.message === 'not_staff' ? (document.documentElement.dataset.refused || 'This account isn’t on the staff list. Try another one.') : 'Sign-in failed. Try again.'; }
      } });
      window.google.accounts.id.renderButton($('google'), { shape: 'pill', size: 'large', text: document.documentElement.dataset.google || 'signin_with' });
    };
    document.head.append(s);
  }

  function drawTabs(roles) {
    if (!$('tabs')) return;
    $('tabs').replaceChildren(...TABS.filter(([, , role]) => !role || roles[role]).map(([href, name, , key]) => {
      const a = el('a', { href, textContent: name }); if (key) a.dataset.key = key;
      if (href === location.pathname.replace(/index\.html$/, '')) a.setAttribute('aria-current', 'page');
      return a;
    }));
    toHere();
  }
  /** On a phone the bar scrolls sideways: show the tab we're on. */
  function toHere() {
    const bar = $('tabs'), here = bar.querySelector('[aria-current]');
    if (here) bar.scrollLeft = here.offsetLeft - (bar.clientWidth - here.offsetWidth) / 2;
  }

  /** The numbers on the tabs: what waits for a decision. Call it again after making one. */
  async function counts() {
    if (!$('tabs')) return;
    const waiting = await call('waiting').catch(() => null); if (!waiting) return;
    for (const a of $('tabs').querySelectorAll('[data-key]')) {
      a.querySelector('.count')?.remove(); const n = waiting[a.dataset.key];
      if (n) a.append(el('span', { className: 'count' }, String(n > 99 ? '99+' : n), el('span', { className: 'spoken', textContent: ' waiting' })));
    }
    if (!counted) { counted = true; toHere(); } // the numbers made the tabs wider
  }

  function signedIn(me) {
    $('me').textContent = me.email; $('signout').hidden = false; drawTabs(me.roles); counts();
    document.querySelectorAll('[data-role]').forEach((a) => { a.hidden = !me.roles[a.dataset.role]; });
    if (begin.role && !me.roles[begin.role]) { $('page').hidden = true; return askSignIn('This account can’t open this page. Try another one.'); }
    $('signin').hidden = true; $('page').hidden = false;
    if (!begun) { begun = true; begin.run(); }
  }

  /** Runs [run] once, as soon as someone who may see this page ([role]; null: any staff) is signed in. */
  async function start(role, run) {
    begin = { role, run };
    // Nothing of Google's here: after a reload its script isn't loaded, and window.google is our <div id="google">.
    $('signout').onclick = async () => {
      try { await call('session', null, 'DELETE'); } catch { $('signout').textContent = 'Didn’t work. Try again'; return; }
      location.reload();
    };
    try { const me = await call('session'); if (me.email) signedIn(me); else askSignIn(); }
    catch { askSignIn('Pistio’s server didn’t answer. Reload the page in a moment.'); }
  }

  /** Our own question: true when they press [yes]; [bad]: it can't be taken back. */
  function ask(text, yes, { bad = false, no: stay = 'Not now' } = {}) {
    const d = $('ask'), [ok, no] = d.querySelectorAll('button'); d.querySelector('p').textContent = text; ok.textContent = yes; no.textContent = stay; ok.className = bad ? 'bad' : 'go';
    return new Promise((done) => { d.returnValue = ''; ok.onclick = () => d.close('yes'); no.onclick = () => d.close('no'); d.onclose = () => done(d.returnValue === 'yes'); d.showModal(); });
  }
  const day = (t) => new Date(t * 1000).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' });
  return { $, el, call, start, ask, day, counts };
})();
