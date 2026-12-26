// Meta's pixel on the homepage: tells Meta which ads bring visitors, and which of them go on to a store. It sets cookies,
// so nothing of it loads before the visitor says yes. The answer stays in their browser; "Ad cookies" in the footer
// opens the question again. Not on the invite page: its address holds a friend's name, and the pixel sends addresses.
(() => {
  const ID = '2171525410131974', KEY = 'ad-cookies';
  const box = document.getElementById('ads-ask');
  let answer = null;
  try { answer = localStorage.getItem(KEY); } catch { /* storage is off: we ask on every visit */ }

  function start() {
    // Meta's own snippet, unchanged.
    !function(f,b,e,v,n,t,s){if(f.fbq)return;n=f.fbq=function(){n.callMethod?n.callMethod.apply(n,arguments):n.queue.push(arguments)};
      if(!f._fbq)f._fbq=n;n.push=n;n.loaded=!0;n.version='2.0';n.queue=[];t=b.createElement(e);t.async=!0;t.src=v;
      s=b.getElementsByTagName(e)[0];s.parentNode.insertBefore(t,s)}(window,document,'script','https://connect.facebook.net/en_US/fbevents.js');
    // Only the two events we send: not every button tapped, nor a second visit when the download question changes the address.
    fbq.disablePushState = true;
    fbq('set', 'autoConfig', false, ID);
    fbq('init', ID);
    fbq('track', 'PageView');
  }
  function forget() {
    if (window.fbq) fbq('consent', 'revoke');
    for (const name of ['_fbp', '_fbc']) for (const domain of ['', `;domain=.${location.hostname}`]) document.cookie = `${name}=;path=/;max-age=0${domain}`;
  }
  function decide(yes) {
    const before = answer; answer = yes ? 'yes' : 'no'; box.hidden = true;
    try { localStorage.setItem(KEY, answer); } catch { /* see above */ }
    if (!yes) return forget();
    if (!window.fbq) return start();
    if (before !== 'yes') fbq('consent', 'grant');
  }

  /** Someone leaves for a store. The link opens by itself; nothing here holds it back. */
  window.storeLead = (href) => {
    if (answer !== 'yes' || !window.fbq) return;
    const host = new URL(href, location.href).hostname;
    const store = { 'apps.apple.com': 'ios', 'play.google.com': 'android' }[host];
    if (store) fbq('track', 'Lead', { content_name: store });
  };
  document.addEventListener('click', (e) => { const a = e.target.closest?.('a[href]'); if (a) window.storeLead(a.href); }, true);

  box.addEventListener('click', (e) => { const b = e.target.closest('[data-ads]'); if (b) decide(b.dataset.ads === 'yes'); });
  document.querySelector('[data-ads-open]').addEventListener('click', () => { box.hidden = false; box.querySelector('button').focus(); });
  if (answer === 'yes') start(); else if (answer !== 'no') box.hidden = false;
})();
