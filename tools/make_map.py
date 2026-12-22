#!/usr/bin/env python3
"""Builds the offline map in app/src/main/assets from Natural Earth (public domain) and the
Italian-language GeoNames extract (CC-BY) prepared for GPSTest.
Usage: make_map.py <naturalearth dir> <flight_geo.txt>"""
import collections, json, math, os, sys, unicodedata
NE, GEO = sys.argv[1:3]
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/assets/')
W, S, E, N = -25, 34, 45, 72
TOL = 0.004                       # degrees, about 400 m
load = lambda n: json.load(open(os.path.join(NE, n + '.geojson')))['features']
def clean(s):                     # the app only ships the glyphs up to U+01FF
    return ''.join(c if ord(c) < 512 else ''.join(x for x in unicodedata.normalize('NFD', c) if ord(x) < 512) for c in s)
def write(name, feats):
    path = OUT + name
    json.dump({'type': 'FeatureCollection', 'features': feats}, open(path, 'w'), separators=(',', ':'), ensure_ascii=False)
    print(f'{name:20} {len(feats):6} features {os.path.getsize(path)/1e6:5.2f} MB')
feat = lambda t, c, **p: {'type': 'Feature', 'properties': p, 'geometry': {'type': t, 'coordinates': c}}
def polys(g): return g['coordinates'] if g['type'] == 'MultiPolygon' else [g['coordinates']]
def inside(x, y): return W <= x <= E and S <= y <= N
def simplify(p):
    if len(p) < 3: return p
    keep = {0, len(p)-1}; stack = [(0, len(p)-1)]
    while stack:
        a, b = stack.pop(); (x0, y0), (x1, y1) = p[a], p[b]; k = math.cos(math.radians(y0))
        dx, dy = (x1-x0)*k, y1-y0; L = math.hypot(dx, dy); best, at = TOL, None
        for i in range(a+1, b):
            ux, uy = (p[i][0]-x0)*k, p[i][1]-y0
            d = abs(ux*dy-uy*dx)/L if L else math.hypot(ux, uy)
            if d > best: best, at = d, i
        if at is not None: keep.add(at); stack += [(a, at), (at, b)]
    return [p[i] for i in sorted(keep)]

# --- provinces, regions and countries share the same simplified arcs -----------------------------
RENAME = {'Apulia': 'Puglia', 'Sicily': 'Sicilia', 'Bozen': 'Bolzano', 'Oristrano': 'Oristano', 'Turin': 'Torino', 'Crotene': 'Crotone', 'Aoste': 'Aosta'}
units, owners, links = [], collections.defaultdict(set), collections.defaultdict(set)
for f in load('ne_10m_admin_1_states_provinces'):
    p = f['properties']; rings = []
    if not f['geometry'] or not inside(p['longitude'], p['latitude']): continue
    for poly in polys(f['geometry']):
        out = []
        for ring in poly:
            r = []
            for x, y in ring:
                q = (round(x, 3), round(y, 3))
                if not r or r[-1] != q: r.append(q)
            if len(r) > 3: out.append(r)
        if out: rings.append(out)
    u = len(units); name = p['name'] or ''
    units.append(dict(country=p['adm0_a3'], region=p['region'] or None, name=RENAME.get(name, name), code=p['postal'], rings=rings))
    for poly in rings:
        for r in poly:
            for a, b in zip(r, r[1:]):
                owners[(min(a, b), max(a, b))].add(u); links[a].add(b); links[b].add(a)
count = collections.Counter(u['country'] for u in units)
regions = collections.defaultdict(set)
for u in units: regions[u['country']].add(u['region'])
for u in units:                   # countries without a region level: their units are the regions
    if len(regions[u['country']] - {None}) < 2: u['region'] = u['name']
def level(seg):
    o = [units[i] for i in owners[seg]]
    if len(o) < 2: return 0                                        # coast
    if len({u['country'] for u in o}) > 1: return 1                # country
    if len({u['region'] for u in o}) > 1: return 2                 # region
    return 3 if count[o[0]['country']] <= 130 else 4               # province (4: too dense, not drawn)
def node(p): # an arc ends where more than two borders meet, or where the kind of border changes
    return len(links[p]) != 2 or len({frozenset(owners[(min(p, q), max(p, q))]) for q in links[p]}) > 1
nodes = {p for p in links if node(p)}
arcs = {}
def arc(p):
    k = min(tuple(p), tuple(reversed(p)))
    if k not in arcs: arcs[k] = simplify(list(k))
    return arcs[k] if tuple(p) == k else arcs[k][::-1]
def rebuild(r):
    r = r[:-1]; at = [i for i, p in enumerate(r) if p in nodes]
    if not at: i = r.index(min(r)); at = [i]
    r = r[at[0]:] + r[:at[0]] + [r[at[0]]]; out = [r[0]]; start = 0
    for i in range(1, len(r)):
        if i == len(r)-1 or r[i] in nodes: out += arc(r[start:i+1])[1:]; start = i
    return out
land, area = [], []
for u in units:
    good = []; best = (0, 0, 0)
    for poly in u['rings']:
        new = [r for r in map(rebuild, poly) if len(r) > 3]
        if not new: continue
        good.append(new); r = new[0]; a = cx = cy = 0
        for (x0, y0), (x1, y1) in zip(r, r[1:]): c = x0*y1-x1*y0; a += c; cx += (x0+x1)*c; cy += (y0+y1)*c
        if a and abs(a) > best[0]: best = (abs(a), cx/(3*a), cy/(3*a))
    u['area'], u['x'], u['y'] = best
    if good: land.append(feat('MultiPolygon', good))
write('land.geojson', land)
lines = collections.defaultdict(list)
for k, a in arcs.items(): lines[level((min(k[0], k[1]), max(k[0], k[1])))].append(a)
write('borders.geojson', [feat('MultiLineString', lines[l], l=l) for l in (0, 1, 2, 3)])
mapped = {u['country'] for u in units}

# --- everything else -----------------------------------------------------------------------------
labels = []; world = []
for f in load('ne_50m_admin_0_countries'):
    p = {k.lower(): v for k, v in f['properties'].items()}
    if p['adm0_a3'] not in mapped or p['adm0_a3'] in ('RUS', 'KAZ'):
        world.append(feat('MultiPolygon', [[[[round(x, 2), round(y, 2)] for x, y in r] for r in q] for q in polys(f['geometry'])]))
    labels.append(feat('Point', [p['label_x'], p['label_y']], n=clean(p['name_it'] or p['name']).upper(), k='country', r=p['labelrank'] or 5, p=round((p['labelrank'] or 5) - (p['pop_est'] or 0)/2e9, 4)))
write('world.geojson', world)
groups = collections.defaultdict(list)
for u in units:
    if u['area']: groups[u['country'], u['region']].append(u)
for (c, r), us in groups.items():
    t = sum(u['area'] for u in us)
    labels.append(feat('Point', [round(sum(u[k]*u['area'] for u in us)/t, 3) for k in 'xy'], n=clean(RENAME.get(r, r or '')), k='region', r=0 if c == 'ITA' else 1))
for u in units:
    if u['country'] == 'ITA' and u['area']: labels.append(feat('Point', [round(u['x'], 3), round(u['y'], 3)], n=u['code'], k='province', r=0))
capitals = {u['name'] for u in units if u['country'] == 'ITA'}; capitals |= {x for n in capitals for x in n.replace(' e ', '-').replace(' ', '-').split('-') if len(x) > 3}
capitals |= {"L'Aquila", "Reggio nell'Emilia", 'Reggio Emilia', 'Reggio Calabria', 'Monza', 'Aosta', 'Bolzano', 'Forlì', 'Pesaro', 'Massa', 'Verbania', 'Urbino', 'La Spezia', 'Ascoli Piceno', 'Vibo Valentia'}
cities = []
for l in open(GEO):
    if not l.startswith('P|'): continue
    _, n, country, _, pop, lat, lon = l.rstrip('\n').split('|'); pop = int(pop); y, x = int(lat)/1e4, int(lon)/1e4
    if not inside(x, y): continue
    chief = country == 'Italia' and n in capitals
    r = 1 if pop > 1e6 else 2 if pop > 4e5 else 3 if pop > 1.5e5 or chief else 4 if pop > 6e4 else 5 if pop > 25000 and country == 'Italia' else None
    if r: cities.append(feat('Point', [round(x, 3), round(y, 3)], n=clean(n), k='city', r=r, p=-pop))
found = {c['properties']['n'] for c in cities if c['properties']['r'] <= 3}
print('Italian provinces whose capital is not labelled:', sorted(u['name'] for u in units if u['country'] == 'ITA' and not any(x in found for x in [u['name'], *u['name'].replace(' e ', '-').replace(' ', '-').split('-')])))
write('labels.geojson', labels + cities)
def cut(line): return simplify([(round(x, 3), round(y, 3)) for x, y in line])
water = []
for f in load('ne_10m_lakes'):
    g = f['geometry']
    if g and any(inside(*q[0][0][:2]) for q in polys(g)) and f['properties']['scalerank'] <= 8:
        ps = [[r for r in map(cut, q) if len(r) > 3] for q in polys(g)]; ps = [q for q in ps if q]
        if ps: water.append(feat('MultiPolygon', ps))
for f in load('ne_10m_rivers_lake_centerlines'):
    g = f['geometry']
    if not g or f['properties']['scalerank'] > 8: continue
    ls = [g['coordinates']] if g['type'] == 'LineString' else g['coordinates']
    ls = [cut(l) for l in ls if any(inside(*q[:2]) for q in l)]
    if ls: water.append(feat('MultiLineString', ls, r=f['properties']['scalerank']))
write('water.geojson', water)

# --- style ---------------------------------------------------------------------------------------
sea, ink = '#08090B', '#0B0B0E'
z = lambda *s: ['interpolate', ['linear'], ['zoom'], *s]
is_ = lambda k, v: ['==', ['get', k], v]
def line(i, l, color, width, **kw):
    paint = {'line-color': color, 'line-width': width}; paint.update(kw.pop('paint', {}))
    return dict(id=i, type='line', source='borders', filter=is_('l', l), paint=paint, layout={'line-join': 'round'}, **kw)
def text(i, filt, size, color, sort=None, **kw):
    lay = {'text-field': ['get', 'n'], 'text-font': ['NotoSans-Bold'], 'text-size': size, 'text-max-width': 8, 'text-padding': 4}
    if sort: lay['symbol-sort-key'] = sort
    lay.update(kw.pop('layout', {}))
    return dict(id=i, type='symbol', source='labels', filter=filt, layout=lay, paint={'text-color': color, 'text-halo-color': ink, 'text-halo-width': 1.3}, **kw)
src = {n: {'type': 'geojson', 'data': f'asset://{n}.geojson', 'tolerance': .3} for n in ('world', 'land', 'borders', 'water', 'labels')}
src['land']['attribution'] = 'Natural Earth, GeoNames'
json.dump({'version': 8, 'name': 'offline', 'glyphs': 'asset://glyphs/{fontstack}/{range}.pbf', 'sources': src, 'layers': [
    {'id': 'sea', 'type': 'background', 'paint': {'background-color': sea}},
    {'id': 'world', 'type': 'fill', 'source': 'world', 'paint': {'fill-color': '#24262B', 'fill-outline-color': '#4A4D57'}},
    {'id': 'land', 'type': 'fill', 'source': 'land', 'paint': {'fill-color': '#24262B', 'fill-antialias': False}},
    {'id': 'lake', 'type': 'fill', 'source': 'water', 'filter': ['!', ['has', 'r']], 'paint': {'fill-color': sea}},
    {'id': 'river', 'type': 'line', 'source': 'water', 'minzoom': 5, 'filter': ['has', 'r'], 'paint': {'line-color': '#17191D', 'line-width': z(5, .5, 9, 1.8)}},
    line('coast', 0, '#3B3E46', z(4, .5, 9, 1.2)),
    line('province', 3, '#3B3E46', z(6, .5, 9, 1.2), minzoom=5.8, paint={'line-dasharray': [3, 2]}),
    line('region', 2, '#5D606B', z(4.5, .4, 9, 1.8), minzoom=4.5),
    line('country', 1, '#A5A8B3', z(3, .6, 9, 2.4)),
    text('names-country', ['all', is_('k', 'country'), ['<=', ['get', 'r'], ['step', ['zoom'], 3, 3, 5, 4.5, 8]]], 12, '#B9B9C2', ['get', 'p'], maxzoom=5.5),
    text('names-region', is_('k', 'region'), z(5.5, 11, 8, 14), '#A9ABB5', ['get', 'r'], minzoom=5.5, maxzoom=9.5, layout={'text-transform': 'uppercase', 'text-letter-spacing': .08}),
    text('names-city', ['all', is_('k', 'city'), ['<=', ['get', 'r'], ['step', ['zoom'], 1, 5.5, 2, 6.5, 3, 8, 4, 9, 5]]], z(5, 10.5, 9, 13), '#9B9DA7', ['get', 'p'], minzoom=4.5),
    text('names-province', is_('k', 'province'), 11, '#7F818B', minzoom=7.2),
]}, open(OUT + 'offline.json', 'w'))
