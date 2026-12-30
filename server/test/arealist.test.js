import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import zlib from 'node:zlib';
import { parseCatalog } from '../overpass.js';
import { partsOf } from '../live.js';
import { LIST_KEY, listFile, publishList } from '../arealist.js';

const tsv = readFileSync(new URL('../../shared/catalog/skiareas.tsv', import.meta.url), 'utf8');

test('the list in the repo can be published, and says how many areas it has', () => {
  const lines = listFile(tsv).trimEnd().split('\n');
  const [, count] = lines.at(-1).split('\t');
  assert.equal(lines.at(-1), `#end\t${count}`);
  assert.equal(Number(count), lines.length - 2);
  assert.ok(Number(count) > 4000);
});

test("areas too big for a map of ours are last, so phones open the one inside them; what they're made of is in the list", () => {
  const known = new Set(parseCatalog(tsv).map((a) => a.id)), ids = tsv.trimEnd().split('\n').slice(1).map((l) => `ska-${l.split('\t')[0]}`);
  const first = ids.findIndex((id) => !known.has(id));
  assert.ok(ids.slice(first).every((id) => !known.has(id))); assert.ok(ids.length - first < 20);
  for (const id of ['ska-53a8bb068a', 'ska-e7e3d13c43']) {
    assert.ok(ids.indexOf(id) >= first); assert.ok(partsOf(id).length > 10);
    for (const part of partsOf(id)) assert.ok(known.has(part), part);
  }
});

test("a row the phones can't read, an id twice or an empty list isn't published", () => {
  const row = 'a\tSinaia\tRO\t45\t25\t45.1\t25.1';
  for (const rows of [['a\tSinaia\tRO\t45\t25\t45.1'], ['a\tSinaia\tRO\t45\t25\t45.1\tx'], ['a\tSinaia\tRO\t45\t25\t45.1\t25.1\tSinaia\tx'], ['a\t\tRO\t45\t25\t45.1\t25.1'], [row, row], []]) {
    assert.throws(() => listFile(['h', ...rows].join('\n')));
  }
  assert.ok(listFile(`h\n${row}\tSinaia|Bușteni`).includes('Bușteni')); // the villages next to it
});

test('it goes to the bucket gzipped, and again only when it changed', async () => {
  const objects = new Map(); let puts = 0;
  const store = { async get(k) { return objects.get(k)?.bytes ?? null; }, async put(k, bytes, headers) { puts++; objects.set(k, { bytes, headers }); } };
  assert.equal(await publishList(store, tsv), true);
  assert.equal(objects.get(LIST_KEY).headers['content-encoding'], 'gzip');
  assert.equal(zlib.gunzipSync(objects.get(LIST_KEY).bytes).toString(), listFile(tsv));
  assert.equal(await publishList(store, tsv), false);
  // As the real bucket's answer arrives: already unzipped.
  objects.get(LIST_KEY).bytes = Buffer.from(listFile(tsv));
  assert.equal(await publishList(store, tsv), false);
  assert.equal(await publishList(store, `${tsv.trimEnd()}\nnew\tNou\tRO\t45\t25\t45.1\t25.1\n`), true);
  assert.equal(puts, 2);
});
