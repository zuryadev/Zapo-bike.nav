param(
  [string]$PackId = "alappuzha",
  [string]$South = "9.05",
  [string]$West = "76.20",
  [string]$North = "9.90",
  [string]$East = "76.70",
  [int]$MinZoom = 8,
  [int]$MaxZoom = 15
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root "offline-packs\build\$PackId"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$py = "python"

Write-Host "== Building MBTiles =="
& $py (Join-Path $PSScriptRoot "build_mbtiles.py") --out (Join-Path $out "$PackId.mbtiles") --south $South --west $West --north $North --east $East --min-zoom $MinZoom --max-zoom $MaxZoom

Write-Host "== Building places.db =="
& $py (Join-Path $PSScriptRoot "build_places_db.py") --out (Join-Path $out "$PackId-places.db") --south $South --west $West --north $North --east $East

Write-Host "== Building GraphHopper graph =="
$ghJar = Join-Path $root "tools\graphhopper-web-9.1.jar"
if (!(Test-Path $ghJar)) {
  Write-Host "Downloading GraphHopper 9.1..."
  Invoke-WebRequest -Uri "https://repo1.maven.org/maven2/com/graphhopper/graphhopper-web/9.1/graphhopper-web-9.1.jar" -OutFile $ghJar
}
$pbf = Join-Path $root "tools\southern-zone-latest.osm.pbf"
if (!(Test-Path $pbf)) {
  Write-Host "Downloading southern-zone OSM extract (large)..."
  Invoke-WebRequest -Uri "https://download.geofabrik.de/asia/india/southern-zone-latest.osm.pbf" -OutFile $pbf
}
$graphDir = Join-Path $out "graph"
if (Test-Path $graphDir) { Remove-Item -Recurse -Force $graphDir }
$java = "C:\Users\surya\.jdks\jbr-21.0.11\bin\java.exe"
if (!(Test-Path $java)) { $java = "java" }
$config = Join-Path $out "gh-config.yml"
@"
graphhopper:
  datareader.file: $($pbf -replace '\\','/')
  graph.location: $($graphDir -replace '\\','/')
  profiles:
    - name: car
      custom_model:
        distance_influence: 15
  import.osm.ignored_highways: []
"@ | Set-Content -Encoding UTF8 $config
& $java "-Xmx4g" "-jar" $ghJar "import" $config
$zip = Join-Path $out "$PackId-graph.zip"
if (Test-Path $zip) { Remove-Item -Force $zip }
Compress-Archive -Path (Join-Path $graphDir "*") -DestinationPath $zip

Write-Host "DONE. Files in $out"
Get-ChildItem $out | Select-Object Name,Length
