// The forecast for the coming weekend at the ski areas of articles/weekend.json, for the weekend article.
//   node tools/articles/weekend.mjs            -> articles/posts/weekend-<saturday>.json
// Weather data by Open-Meteo.com (CC BY 4.0), taken on a slope at the height half of the skiing is above, in the hours lifts run.

import { readFileSync, writeFileSync } from 'node:fs';
import { catalog, loadMap, middle } from './map.mjs';

const root = new URL('../../', import.meta.url);
const regions = JSON.parse(readFileSync(new URL('articles/weekend.json', root), 'utf8'));
const day = (ms) => new Date(ms).toISOString().slice(0, 10);
const now = Date.now(), saturday = now + ((6 - new Date(now).getUTCDay() + 7) % 7) * 86400000;
const days = [day(saturday), day(saturday + 86400000)];
const areas = catalog();

async function forecast({ lat, lon, alt }) {
  const u = new URL('https://api.open-meteo.com/v1/forecast');
  u.search = new URLSearchParams({ latitude: lat.toFixed(4), longitude: lon.toFixed(4), elevation: String(alt), timezone: 'auto', start_date: days[0], end_date: days[1],
    hourly: 'temperature_2m,sunshine_duration,wind_gusts_10m,precipitation', daily: 'snowfall_sum' }).toString();
  const r = await fetch(u, { signal: AbortSignal.timeout(20000) });
  if (!r.ok) throw new Error(`open-meteo ${r.status}`);
  const j = await r.json();
  return days.map((d, i) => {
    // 9:00 to 16:00; an hour's sun is that of the hour before its time.
    const at = j.hourly.time.flatMap((t, k) => (t.startsWith(d) && +t.slice(11, 13) >= 9 && +t.slice(11, 13) <= 16 ? [k] : []));
    const of = (name) => at.map((k) => j.hourly[name][k]).filter(Number.isFinite);
    const sun = of('sunshine_duration').slice(1).reduce((s, v) => s + v, 0) / 3600, temps = of('temperature_2m');
    if (at.length < 8 || temps.length < 8) throw new Error('the forecast has holes');
    return { day: d, sunH: Math.round(sun), minC: Math.round(Math.min(...temps)), maxC: Math.round(Math.max(...temps)), gustKmh: Math.round(Math.max(...of('wind_gusts_10m'))), rainMm: Math.round(of('precipitation').reduce((s, v) => s + v, 0)), snowCm: Math.round(j.daily.snowfall_sum[i] ?? 0) };
  });
}

/** Sun counts most; thaw, bitter cold and gusts that stop lifts take away. */
const score = (list) => list.reduce((s, d) => s + d.sunH - Math.max(0, d.maxC - 3) * 0.7 - Math.max(0, -12 - d.maxC) * 0.5 - Math.max(0, d.gustKmh - 45) * 0.1, 0);

const out = [];
for (const r of regions) {
  const list = [];
  for (const id of r.areas) {
    const a = areas.find((x) => x.id === id);
    if (!a) throw new Error(`${r.around}: no ski area ${id}`);
    try {
      const p = middle(await loadMap(id), a), f = await forecast(p);
      list.push({ id, name: a.name, country: a.country, alt: p.alt, days: f, score: Math.round(score(f) * 10) / 10 });
    } catch (e) { console.error(`${a.name}: ${e.message}`); }
  }
  if (list.length) out.push({ around: r.around, areas: list.sort((x, y) => y.score - x.score) });
}
if (out.length < regions.length) throw new Error('some regions have no forecast at all');
writeFileSync(new URL(`articles/posts/weekend-${days[0]}.json`, root), `${JSON.stringify({ kind: 'weekend', at: day(now), days, regions: out })}\n`);
console.log(JSON.stringify(out, null, 1));
