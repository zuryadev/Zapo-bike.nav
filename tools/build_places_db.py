import argparse, os, sqlite3, urllib.request, urllib.parse, json

ap = argparse.ArgumentParser()
ap.add_argument('--out', required=True)
ap.add_argument('--south', type=float, required=True)
ap.add_argument('--west', type=float, required=True)
ap.add_argument('--north', type=float, required=True)
ap.add_argument('--east', type=float, required=True)
args = ap.parse_args()

q = """
[out:json][timeout:120];
(
  node["name"](%s,%s,%s,%s);
  way["name"](%s,%s,%s,%s);
  relation["name"](%s,%s,%s,%s);
);
out center tags 50000;
""" % (args.south,args.west,args.north,args.east,args.south,args.west,args.north,args.east,args.south,args.west,args.north,args.east)
url = 'https://overpass-api.de/api/interpreter?data=' + urllib.parse.quote(q)
req = urllib.request.Request(url, headers={'User-Agent':'ZapoBikeNav-packbuilder/1.0'})
print('querying overpass...')
with urllib.request.urlopen(req, timeout=180) as r:
    data = json.loads(r.read().decode('utf-8'))

if os.path.exists(args.out): os.remove(args.out)
conn = sqlite3.connect(args.out)
c = conn.cursor()
c.execute('CREATE TABLE places(name TEXT, lat REAL, lon REAL, display_name TEXT)')
c.execute('CREATE INDEX idx_places_name ON places(lower(name))')
seen = set()
count = 0
for el in data.get('elements', []):
    tags = el.get('tags') or {}
    name = (tags.get('name') or '').strip()
    if not name: continue
    lat = el.get('lat'); lon = el.get('lon')
    if lat is None or lon is None:
        center = el.get('center') or {}
        lat = center.get('lat'); lon = center.get('lon')
    if lat is None or lon is None: continue
    disp = name
    city = tags.get('addr:city') or tags.get('addr:district') or tags.get('addr:state')
    if city and city.lower() not in name.lower(): disp = f"{name}, {city}"
    key = (name.lower(), round(float(lat),5), round(float(lon),5))
    if key in seen: continue
    seen.add(key)
    c.execute('INSERT INTO places(name,lat,lon,display_name) VALUES(?,?,?,?)', (name, float(lat), float(lon), disp))
    count += 1
conn.commit(); conn.close()
print('DONE places=', count, 'out=', args.out)
