// The apps' list of ski areas (shared/catalog/skiareas.tsv) as a file next to the maps in the public bucket:
//
//   https://maps.pistioapp.com/v1/skiareas.tsv
//
// Phones ask for it once a day with its ETag and keep it (shared SkiAreaList.kt), so a change to the list is live with
// this server's next deploy, without a new build of the apps. The last line, `#end <areas>`, tells a phone it has all of it.

import zlib from 'node:zlib';
import { promisify } from 'node:util';

const gzip = promisify(zlib.gzip);
const gunzip = promisify(zlib.gunzip);

export const LIST_KEY = 'v1/skiareas.tsv';
const HEADERS = { 'content-type': 'text/tab-separated-values; charset=utf-8', 'content-encoding': 'gzip', 'cache-control': 'public, max-age=3600' };

/** The list as it's published. Throws on a row the phones couldn't read: they would refuse the whole list. */
export function listFile(tsv) {
  const [header, ...rows] = tsv.trimEnd().split('\n');
  const ids = new Set();
  for (const row of rows) {
    const f = row.split('\t');
    if ((f.length !== 7 && f.length !== 8) || !f[0] || !f[1] || !f.slice(3, 7).every((x) => x.trim() && Number.isFinite(Number(x)))) throw new Error(`bad row: ${row}`);
    if (ids.has(f[0])) throw new Error(`twice: ${f[0]}`);
    ids.add(f[0]);
  }
  if (!rows.length) throw new Error('no ski areas');
  return `${[header, ...rows].join('\n')}\n#end\t${rows.length}\n`;
}

/** Puts [tsv] in the bucket if it isn't what's there. Returns whether it was. */
export async function publishList(store, tsv) {
  const text = listFile(tsv);
  const bytes = await store.get(LIST_KEY);
  if (bytes) {
    // fetch() has already unzipped it, going by its content-encoding.
    const old = bytes[0] === 0x1f && bytes[1] === 0x8b ? await gunzip(bytes) : bytes;
    if (old.toString('utf8') === text) return false;
  }
  await store.put(LIST_KEY, await gzip(text, { level: 9 }), HEADERS);
  return true;
}
