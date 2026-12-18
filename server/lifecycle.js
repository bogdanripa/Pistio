// Starting and stopping the HTTP server so a deploy doesn't drop requests.
//
// A deploy starts the new container, waits for its healthcheck, then sends the old one SIGTERM and
// SIGKILLs it after Docker's stop timeout (10 s unless the platform sets another). Before this, node
// ran as PID 1 with no SIGTERM handler, which means it ignored the signal: it kept serving until the
// SIGKILL cut every open request mid-reply, and the edge answered those 500/502. Now SIGTERM drains:
//
//   1. /api/health answers 503 and every reply says `Connection: close`, so the proxy stops reusing
//      connections to this container. New requests are still served for [drainDelayMs] while the
//      proxy notices (it routes to the new container meanwhile).
//   2. The listener closes (no new connections), idle keep-alive connections are closed, and requests
//      in flight get up to [graceMs] to finish; whatever is left after that is cut.
//   3. The Postgres pool is closed and the process exits 0.
//
// drainDelayMs + graceMs stays under Docker's default 10 s stop timeout.

import http from 'node:http';

export function serve(handle, {
  port = 80, host = '::', pool = null, drainDelayMs = 2000, graceMs = 6000, log = console,
  // Behind a proxy that keeps connections to us open: ours must outlive its idle timeout, or it reuses
  // one we just closed and answers 502 (node's default is 5 s).
  keepAliveTimeoutMs = 65_000,
} = {}) {
  let draining = false;
  let inFlight = 0;
  const server = http.createServer((req, res) => {
    inFlight++;
    res.on('close', () => { inFlight--; });
    if (draining) {
      res.setHeader('connection', 'close');
      if (req.url === '/api/health') {
        res.writeHead(503, { 'content-type': 'application/json' });
        return res.end('{"ok":false,"draining":true}');
      }
    }
    return handle(req, res);
  });
  server.keepAliveTimeout = keepAliveTimeoutMs;
  server.headersTimeout = keepAliveTimeoutMs + 1000;

  let stopped = null;
  /** Drains and stops; resolves once the server and the pool are closed. Safe to call twice. */
  function shutdown(signal = 'shutdown') {
    if (stopped) return stopped;
    draining = true;
    log.log(`${signal}: draining (${inFlight} in flight)`);
    stopped = (async () => {
      if (drainDelayMs > 0) await new Promise((r) => setTimeout(r, drainDelayMs));
      const closed = new Promise((r) => server.close(() => r()));
      server.closeIdleConnections();
      const cut = setTimeout(() => {
        if (inFlight) log.error(`${signal}: ${inFlight} request(s) still running after ${graceMs} ms, cutting them`);
        server.closeAllConnections();
      }, graceMs);
      // Keep-alive connections that go idle once their request finishes are closed as they do.
      const sweep = setInterval(() => server.closeIdleConnections(), 100);
      await closed;
      clearTimeout(cut); clearInterval(sweep);
      if (pool) await pool.end().catch((e) => log.error('pool.end failed:', e.message));
      log.log(`${signal}: stopped`);
    })();
    return stopped;
  }

  const listening = new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(port, host, () => { server.off('error', reject); resolve(server.address()); });
  });

  return { server, shutdown, listening, get draining() { return draining; } };
}

/** SIGTERM (Docker stop) and SIGINT (Ctrl-C) drain, then exit. */
export function exitOnSignals(shutdown, { log = console } = {}) {
  for (const sig of ['SIGTERM', 'SIGINT']) {
    process.once(sig, () => {
      shutdown(sig).then(() => process.exit(0), (e) => { log.error(`${sig}: shutdown failed:`, e); process.exit(1); });
    });
  }
}
