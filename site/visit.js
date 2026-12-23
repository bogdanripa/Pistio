// Counts this visit, without cookies: server/visits.js.
if (!navigator.webdriver) fetch('/api/visit', { method: 'POST', keepalive: true }).catch(() => {});
