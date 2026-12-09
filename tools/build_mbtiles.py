import argparse, math, os, sqlite3, time, urllib.request

def deg2num(lat, lon, zoom):
    lat_rad = math.radians(lat)
    n = 2.0 ** zoom
    xtile = int((lon + 180.0) / 360.0 * n)
    ytile = int((1.0 - math.asinh(math.tan(lat_rad)) / math.pi) / 2.0 * n)
    return xtile, ytile

def clamp(v, a, b): return max(a, min(b, v))

ap = argparse.ArgumentParser()
ap.add_argument('--out', required=True)
ap.add_argument('--south', type=float, required=True)
ap.add_argument('--west', type=float, required=True)
ap.add_argument('--north', type=float, required=True)
ap.add_argument('--east', type=float, required=True)
ap.add_argument('--min-zoom', type=int, default=8)
ap.add_argument('--max-zoom', type=int, default=15)
ap.add_argument('--url', default='https://tile.openstreetmap.org/{z}/{x}/{y}.png')
ap.add_argument('--sleep', type=float, default=0.05)
args = ap.parse_args()

if os.path.exists(args.out): os.remove(args.out)
conn = sqlite3.connect(args.out)
c = conn.cursor()
c.execute('CREATE TABLE metadata (name text, value text)')
c.execute('CREATE TABLE tiles (zoom_level integer, tile_column integer, tile_row integer, tile_data blob)')
c.execute('CREATE UNIQUE INDEX tile_index on tiles (zoom_level, tile_column, tile_row)')
meta = {
    'name': os.path.basename(args.out),
    'type': 'baselayer', 'version': '1', 'format': 'png',
    'bounds': f"{args.west},{args.south},{args.east},{args.north}",
    'minzoom': str(args.min_zoom), 'maxzoom': str(args.max_zoom),
    'attribution': 'OpenStreetMap contributors'
}
c.executemany('INSERT INTO metadata(name,value) VALUES(?,?)', list(meta.items()))
conn.commit()

ua = 'ZapoBikeNav-packbuilder/1.0 (personal offline use)'
count = 0
for z in range(args.min_zoom, args.max_zoom+1):
    x0,y1 = deg2num(args.south, args.west, z)
    x1,y0 = deg2num(args.north, args.east, z)
    x0,x1 = min(x0,x1), max(x0,x1)
    y0,y1 = min(y0,y1), max(y0,y1)
    n = 2**z
    for x in range(x0, x1+1):
        for y in range(y0, y1+1):
            if x<0 or y<0 or x>=n or y>=n: continue
            url = args.url.format(z=z,x=x,y=y)
            req = urllib.request.Request(url, headers={'User-Agent': ua})
            try:
                with urllib.request.urlopen(req, timeout=20) as r:
                    data = r.read()
            except Exception as e:
                print('skip', z,x,y, e)
                continue
            tms_y = (2**z - 1) - y
            c.execute('INSERT OR REPLACE INTO tiles(zoom_level,tile_column,tile_row,tile_data) VALUES(?,?,?,?)', (z,x,tms_y, sqlite3.Binary(data)))
            count += 1
            if count % 200 == 0:
                conn.commit(); print('tiles', count, 'z', z)
            time.sleep(args.sleep)
conn.commit(); conn.close()
print('DONE tiles=', count, 'out=', args.out)
