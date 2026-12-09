# Offline pack build (Kerala / Alappuzha)

This app supports 100% offline navigation after a region pack is downloaded.

Each pack must contain:
- `<id>.mbtiles`  - offline map tiles
- `<id>-places.db` - offline place search SQLite DB
- `graph/` (zipped as `<id>-graph.zip`) - GraphHopper routing graph built with **GraphHopper 9.1**

## 1) Get OSM extract (.osm.pbf)
Download the region extract (example Kerala) from Geofabrik:
- https://download.geofabrik.de/asia/india/kerala-latest.osm.pbf

For Alappuzha, clip Kerala extract to the bbox from `offline-packs/manifest.json`.

## 2) Build GraphHopper routing graph (must match app GH version 9.1)
Use GraphHopper 9.1 tools on desktop:

```bash
# example
wget https://repo1.maven.org/maven2/com/graphhopper/graphhopper-web/9.1/graphhopper-web-9.1.jar
java -Xmx8g -jar graphhopper-web-9.1.jar import --input kerala-latest.osm.pbf --graph-location kerala-graph --vehicle car --profiles car
# zip the folder contents so graph files are under graph/ in the zip
```

The zipped folder must contain GraphHopper files (`properties`, `nodes`, `edges`, etc.). App loads it from `graph/`.

## 3) Build places DB (SQLite)
Create `<id>-places.db` with table:

```sql
CREATE TABLE places(name TEXT, lat REAL, lon REAL, display_name TEXT);
CREATE INDEX idx_places_name ON places(lower(name));
```

Populate from OSM `name` points/POIs within the bbox.

## 4) Build MBTiles
Create raster MBTiles for the bbox/zoom range (e.g. z8-z16).
Name file `<id>.mbtiles`.

## 5) Publish pack files
Upload assets to GitHub release tag `offline-packs`:
- `kerala.mbtiles`, `kerala-places.db`, `kerala-graph.zip`
- `alappuzha.mbtiles`, `alappuzha-places.db`, `alappuzha-graph.zip`

Manifest used by app: `offline-packs/manifest.json` (raw GitHub URL configured in app).

## 6) In app
Open **Maps** -> Download pack -> set Active. After download/active pack, app uses offline MBTiles + offline place DB + offline GraphHopper graph (no internet needed).
