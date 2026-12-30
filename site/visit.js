// Tells our server what happens on this page, without cookies and without what anyone types: server/visits.js. It sends
// the page's address (never its ?query, nor an invite's /i/ address: they can hold a friend's name) and one word per thing done.
(() => {
  if (navigator.webdriver) return;
  const address = () => (location.pathname.startsWith('/i/') ? '/invite.html' : location.pathname);
  let page = address(), told = new Set(), active = Date.now();
  let every = 30, timer = 0;
  /** Says it, and hears back in how many seconds to say "here": later when many people are on the site. */
  const send = (did, more) => { fetch('/api/visit', { method: 'POST', keepalive: true, headers: { 'content-type': 'application/json' }, body: JSON.stringify({ did, page, ...more }) }).then((r) => r.json()).then((r) => { every = r.every || every; }).catch(() => {}); };
  /** Once per page: the second tap on the same thing says nothing new. */
  const tell = (did) => { if (did && !told.has(did)) { told.add(did); send(did); } };
  const open = (more) => { told = new Set(); send('open', more); };

  /** What a tap means, or null when only the page it leads to matters. */
  function meaning(at) {
    const on = (what) => at.closest?.(what), a = on('a[href]'), ua = navigator.userAgent;
    // On a phone this button goes straight to the store.
    if (on('[data-download]')) return ['get_app', /iPhone|iPad|iPod/.test(ua) ? 'store_ios' : /Android/.test(ua) ? 'store_android' : null];
    if (on('[data-shots]')) return ['screens'];
    if (on('[data-ads]')) return [`ads_${on('[data-ads]').dataset.ads}`];
    if (on('[data-map="full"]')) return ['map_full'];
    if (on('[data-map]') || on('.rz-map canvas')) return ['map'];
    if (on('[data-share]')) return ['share'];
    if (!a) return [];
    if (a.protocol === 'pistio:') return ['open_app'];
    if (a.protocol === 'mailto:') return ['mail'];
    if (a.hostname === 'apps.apple.com') return ['store_ios'];
    if (a.hostname === 'play.google.com') return ['store_android'];
    if (a.hostname !== location.hostname) return ['link'];
    if (a.pathname === '/download/pistio.apk') return ['apk'];
    return a.pathname.startsWith('/partners') ? ['partners'] : [];
  }

  function start() {
    let from = '';
    try { from = new URL(document.referrer).hostname; } catch { /* came straight here */ }
    open(from === location.hostname ? {} : { from });
    addEventListener('click', (e) => {
      meaning(e.target).forEach(tell);
      // A resort's page changes its address when a slope or lift is picked; closing it isn't a new page.
      setTimeout(() => { const now = address(), was = page; if (now === was) return; page = now; if (!was.startsWith(now)) open(); }, 0);
    }, true);
    addEventListener('input', (e) => { if (e.target.closest?.('.rz-search')) tell('search'); }, true);
    for (const kind of ['pointerdown', 'pointermove', 'keydown', 'scroll', 'wheel']) addEventListener(kind, () => { active = Date.now(); }, { passive: true });
    const end = document.querySelector('footer');
    if (end && window.IntersectionObserver) new IntersectionObserver((all) => { if (scrollY > 100 && all.some((x) => x.isIntersecting)) tell('end'); }).observe(end);
    // A page left open on a desk isn't someone looking.
    const later = () => { clearTimeout(timer); timer = setTimeout(() => { if (!document.hidden && Date.now() - active < 180_000) send('here'); later(); }, every * 1000); };
    later();
    document.addEventListener('visibilitychange', () => { active = Date.now(); send(document.hidden ? 'away' : 'here'); });
    addEventListener('pageshow', (e) => { if (e.persisted) open(); });
  }
  if (document.prerendering) document.addEventListener('prerenderingchange', start, { once: true }); else start();
})();
