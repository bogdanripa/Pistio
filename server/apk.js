// The newest Android build, for the website's "Download for Android" button.
//
// APKs are attached to public GitHub releases of this repo (the Mac build uploads them there), so
// nothing big is stored on the Pi. GET /download/pistio.apk asks GitHub which published release is
// newest and has an .apk attached, and redirects there. Drafts are invisible to this lookup, which is
// the point: a build goes live on the site the moment its release is published.

const REPO = process.env.APK_REPO || 'bogdanripa/Pistio';

export function createApkResolver({ fetchImpl = fetch, repo = REPO, ttlMs = 10 * 60 * 1000, now = Date.now } = {}) {
  let cached = null; // { at, value }
  let inflight = null;

  async function lookup() {
    const r = await fetchImpl(`https://api.github.com/repos/${repo}/releases?per_page=100`, {
      headers: { accept: 'application/vnd.github+json', 'user-agent': 'pistio-server' },
    });
    if (!r.ok) throw new Error(`github ${r.status}`);
    const releases = await r.json();
    const candidates = []; let downloads = 0;
    for (const rel of releases) {
      if (rel.draft) continue;
      for (const a of rel.assets || []) {
        if (!/\.apk$/i.test(a.name)) continue;
        downloads += a.download_count || 0;
        candidates.push({
          url: a.browser_download_url,
          name: a.name,
          size: a.size,
          tag: rel.tag_name,
          version: versionOf(a.name, rel.tag_name),
          publishedAt: a.updated_at || rel.published_at,
        });
      }
    }
    // Newest upload wins, so a re-uploaded build beats an older release that happens to sort first.
    candidates.sort((x, y) => String(y.publishedAt).localeCompare(String(x.publishedAt)));
    return candidates[0] ? { ...candidates[0], downloads } : null;
  }

  /** The newest APK ({ url, name, size, version, tag, downloads: of every build so far }) or null. A stale answer beats none if GitHub is down. */
  return async function latest() {
    if (cached && now() - cached.at < ttlMs) return cached.value;
    if (!inflight) {
      inflight = lookup()
        .then((value) => { cached = { at: now(), value }; return value; })
        .catch((e) => { console.error('apk lookup failed:', e.message); if (cached) return cached.value; throw e; })
        .finally(() => { inflight = null; });
    }
    return inflight;
  };
}

/** "Pistio-1.0.0-4.apk" -> "1.0.0 (4)". Falls back to the release tag. */
function versionOf(name, tag) {
  const m = /(\d+\.\d+\.\d+)[-_ ]+(\d+)/.exec(name) || /(\d+\.\d+\.\d+)\D+(\d+)/.exec(tag || '');
  return m ? `${m[1]} (${m[2]})` : (tag || null);
}
