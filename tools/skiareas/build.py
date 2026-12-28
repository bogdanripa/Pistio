import json, sys, math, gzip
d = json.load(open(sys.argv[1]))
out = []; seen=set()
# Areas the export names wrongly, by the first 10 characters of their id.
NAMES = {
    '2c9988f79b': 'Băișoara',  # the old slope at Muntele Băișorii; Buscat is the resort next to it
    'b4b7ce46a8': 'Transalpina (Vidra)',  # its own name is Domeniul Schiabil Transalpina; "Ski Vidra" in the export
}
def walk(c, acc):
    if isinstance(c[0], (int, float)): acc.append(c)
    else:
        for x in c: walk(x, acc)
for f in d['features']:
    p = f['properties']
    if p.get('type') != 'skiArea' or 'downhill' not in (p.get('activities') or []): continue
    if p.get('status') not in (None, 'operating'): continue
    name = NAMES.get(p['id'][:10]) or (p.get('name') or '').strip()
    if not name:
        loc = ((p.get('places') or [{}])[0].get('localized') or {}).get('en') or {}
        name = loc.get('locality') or ''
    name = name.replace('\t', ' ').replace('\n', ' ')
    # "ニセコユナイテッド, Niseko United": keep one name, the first in Latin script if there is one.
    parts = [x.strip() for x in name.replace(' / ', ', ').split(', ') if x.strip()]
    if len(parts) > 1:
        latin = [x for x in parts if any('a' <= ch.lower() <= 'z' for ch in x)]
        name = (latin or parts)[0]
    if not name: continue
    st = p.get('statistics') or {}
    lifts = sum(v.get('count', 0) for v in ((st.get('lifts') or {}).get('byType') or {}).values())
    runs = sum(v.get('count', 0) for v in (((st.get('runs') or {}).get('byActivity') or {}).get('downhill') or {}).get('byDifficulty', {}).values())
    if lifts < 1 or runs < 1: continue
    pts = []; walk(f['geometry']['coordinates'], pts)
    lons = [q[0] for q in pts]; lats = [q[1] for q in pts]
    if len(pts) == 1:
        vh = p.get('viewportHint') or {}
        r = max(vh.get('rotatedWidthMeters') or 600, vh.get('rotatedHeightMeters') or 600) / 2
        dlat = r / 111000; dlon = r / (111000 * max(0.2, math.cos(math.radians(lats[0]))))
        box = (lats[0]-dlat, lons[0]-dlon, lats[0]+dlat, lons[0]+dlon)
    else:
        box = (min(lats), min(lons), max(lats), max(lons))
    cc = (p.get('places') or [{}])[0].get('iso3166_1Alpha2') or ''
    key = (name, round(box[0], 2), round(box[1], 2))
    if key in seen: continue
    seen.add(key)
    out.append('\t'.join([p['id'][:10], name, cc] + ['%.4f' % v for v in box]) + '\n')
def too_big(line):
    # As validBox in server/overpass.js, with the 1 km the apps add on every side.
    a, b, c, d = map(float, line.split('\t')[3:7])
    return c - a + 2000 / 110540 > 0.4 or d - b + 2000 / (111320 * max(0.1, math.cos(math.radians((a + c) / 2)))) > 0.5
# Phones open the first area in the list that they're in. Ski amadé and the like go last, so a skier in Gastein gets Gastein, which has a map of ours.
out.sort(key=lambda line: (too_big(line), line))
open(sys.argv[2], 'w').write('id\tname\tcountry\tminLat\tminLon\tmaxLat\tmaxLon\n' + ''.join(out))
print(len(out))
