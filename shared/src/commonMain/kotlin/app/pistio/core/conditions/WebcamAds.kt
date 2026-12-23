package app.pistio.core.conditions

/**
 * Hides the ads on a webcam's page, so the camera is what you see: on a phone an ad box often fills the first screen.
 * One script for both apps. It runs in the page as it starts loading and again when it's done; twice is harmless.
 *
 * It only hides. The page still loads whole, and cookie questions stay for the skier to answer.
 * - What ad networks put in a page goes at once, by style.
 * - Boxes the sites themselves keep for ads go too, with their "Advertisement" label, unless there's a player inside.
 * - A box left with nothing but hidden ads goes with them, so no gap stays above the camera.
 */
object WebcamAds {
    val script: String = """
(function () {
  if (window.__pistioAds) { window.__pistioAds(); return; }

  // Made by ad networks: never the camera.
  var NETWORK = [
    'ins.adsbygoogle', '.google-auto-placed', '[id^="google_ads_"]', '[id^="div-gpt-ad"]', 'amp-ad', 'amp-embed',
    '[id^="taboola-"]', '.trc_rbox_container', '.OUTBRAIN', '[id^="ezoic-pub-ad"]',
    'iframe[src*="doubleclick.net"]', 'iframe[src*="googlesyndication.com"]', 'iframe[src*="amazon-adsystem.com"]',
    'iframe[src*="adnxs.com"]', 'iframe[src*="criteo."]', 'iframe[src*="taboola.com"]', 'iframe[src*="outbrain.com"]'
  ].join(',');
  // Named by the sites: whole class names only ("has-ads" is SkylineWebcams' camera itself).
  var NAMED = [
    '.adbox', '.ad-box', '.ad-container', '.ad-wrapper', '.ad-banner', '.ad-slot', '.ad-unit', '.adsense',
    '.advertisement', '.advertising', '.banner-ad', '.sticky-ad',
    '.da-horizontal', '.da-sticky-bottom', '.da-sidebar'
  ].join(',');
  var PLAYER = 'video,canvas,object,embed,iframe';
  var CAMERA = /player|webcam|livecam|camera|video|stream|(^|[-_ ])cams?([-_ ]|$)/i; // not "live": ad boxes say "is-live"
  var LABEL = /^(advertisements?|advertising|ads?|sponsored|werbung|anzeige|pubblicit\u00e0|publicit\u00e9|publicitate|reclam\u0103)?$/i;

  var style = document.createElement('style');
  style.textContent = NETWORK + ',[data-pistio-ad]{display:none!important}';

  function isAd(e) { return !!e.closest(NETWORK + ',[data-pistio-ad]'); }
  function hasPlayer(e) {
    return Array.prototype.some.call(e.querySelectorAll(PLAYER), function (p) {
      return !isAd(p) && (p.tagName !== 'IFRAME' || !!p.getAttribute('src'));
    });
  }
  // Nothing to see in it but ads and their label.
  function onlyAds(e) {
    if (hasPlayer(e) || CAMERA.test(e.id + ' ' + e.getAttribute('class'))) return false;
    // A place kept for the camera, still empty: hiding it now would start the player with no size.
    for (var c = e.firstElementChild; c; c = c.nextElementSibling) {
      if (isAd(c) || c.querySelector(NETWORK + ',[data-pistio-ad]')) continue;
      if (c.offsetHeight > 60 || CAMERA.test(c.id + ' ' + c.getAttribute('class'))) return false;
    }
    var things = e.querySelectorAll('img,svg,picture,input,button,a,form,script[src]');
    for (var i = 0; i < things.length; i++) if (things[i].tagName !== 'SCRIPT' && !isAd(things[i])) return false;
    var text = '', walk = document.createTreeWalker(e, NodeFilter.SHOW_TEXT), n;
    while ((n = walk.nextNode())) {
      var p = n.parentElement;
      if (p && !/^(SCRIPT|STYLE|NOSCRIPT)$/.test(p.tagName) && !isAd(p)) text += n.nodeValue;
      if (text.length > 200) return false;
    }
    return LABEL.test(text.trim());
  }
  function sweep() {
    if (!document.documentElement) return;
    if (!style.isConnected) (document.head || document.documentElement).appendChild(style);
    if (!document.body) return;
    // From scratch each time: a box that was empty may hold the camera by now.
    document.querySelectorAll('[data-pistio-ad]').forEach(function (e) { e.removeAttribute('data-pistio-ad'); });
    document.querySelectorAll(NAMED).forEach(function (e) { if (!hasPlayer(e)) e.setAttribute('data-pistio-ad', ''); });
    document.querySelectorAll(NETWORK + ',[data-pistio-ad]').forEach(function (e) {
      var box = e.parentElement;
      while (box && box !== document.body && box !== document.documentElement && !/^(MAIN|ARTICLE)$/.test(box.tagName) && onlyAds(box)) {
        box.setAttribute('data-pistio-ad', '');
        box = box.parentElement;
      }
    });
  }
  // Ads arrive late: look again when the page changes, at most twice a second.
  var waiting = false;
  function soon() {
    if (waiting) return;
    waiting = true;
    setTimeout(function () { waiting = false; sweep(); }, 500);
  }
  window.__pistioAds = sweep;
  sweep();
  new MutationObserver(soon).observe(document, { childList: true, subtree: true });
  document.addEventListener('DOMContentLoaded', sweep);
})();
""".trim()
}
