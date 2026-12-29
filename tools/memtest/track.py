"""A made-up ski day (up a lift, down beside it) for the memory measurement."""
import json, math, sys
d = json.load(open('shared/src/jvmTest/resources/poiana-osm.json'))['elements']
nodes = {e['id']: (e['lat'], e['lon']) for e in d if e['type'] == 'node'}
lift = next(e for e in d if e['id'] == 151628773)
geo = lift.get('geometry')
line = [(g['lat'], g['lon']) for g in geo] if geo else [nodes[n] for n in lift['nodes']]
def at(f):
    x = f * (len(line) - 1); i = min(int(x), len(line) - 2); t = x - i
    return tuple(line[i][k] + (line[i + 1][k] - line[i][k]) * t for k in (0, 1))
print('time,lat,lon,alt,course,speed,haccuracy,vaccuracy')
t0 = 1766995200
for s in range(0, 6 * 3600):
    c = s % 900
    if c < 60: la, lo = at(0); h = 0; v = 0
    elif c < 540: f = (c - 60) / 480; la, lo = at(f); h = f; v = 5
    elif c < 570: la, lo = at(1); h = 1; v = 0
    else:
        f = 1 - (c - 570) / 330; la, lo = at(f); h = f; v = 9
        lo += 0.0025 * math.sin(math.pi * f) + 0.0004 * math.sin(f * 60)
    print(f'{t0+s},{la:.6f},{lo:.6f},{1000+700*h:.1f},0,{v},5,5')
