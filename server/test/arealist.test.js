import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import zlib from 'node:zlib';
import { LIST_KEY, listFile, publishList } from '../arealist.js';

const tsv = readFileSync(new URL('../../shared/catalog/skiareas.tsv', import.meta.url), 'utf8');

test('the list in the repo can be published, and says how many areas it has', () => {
  const lines = listFile(tsv).trimEnd().split('\n');
  const [, count] = lines.at(-1).split('\t');
  assert.equal(lines.at(-1), `#end\t${count}`);
  assert.equal(Number(count), lines.length - 2);
  assert.ok(Number(count) > 4000);
});

test("a row the phones can't read, an id twice or an empty list isn't published", () => {
  const row = 'a\tSinaia\tRO\t45\t25\t45.1\t25.1';
  for (const rows of [['a\tSinaia\tRO\t45\t25\t45.1'], ['a\tSinaia\tRO\t45\t25\t45.1\tx'], ['a\t\tRO\t45\t25\t45.1\t25.1'], [row, row], []]) {
    assert.throws(() => listFile(['h', ...rows].join('\n')));
  }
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
