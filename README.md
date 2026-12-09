# Zapo BikeNav

Zapo BikeNav is a DIY bike navigation display system that keeps your phone in your pocket and shows navigation cues on a small handlebar-mounted screen.

It has two parts:
- **Android app** (`bikenav-app/`): map-based companion app (no manual coordinates). Pick a destination by tapping the map or searching a place, preview the route, then start navigation.
- **ESP8266 firmware** (`bikenav-esp8266/`): receives live navigation data over WiFi and renders it on a 1.8" TFT display.

## TFT display preview (simulated)

| Turn left | Continue straight |
|---|---|
| ![Turn left screen](release/screen-turn-left.png) | ![Straight screen](release/screen-straight.png) |

## Features

### Android app (Zapo BikeNav)
- Real map view using OpenStreetMap (`osmdroid`) with current-location marker.
- Destination selection by map tap or place search (Nominatim, free) — no lat/lon typing.
- Route preview and turn guidance using OSRM (free routing API).
- Offline Maps downloader (Kerala/Alappuzha): after download, map tiles + place search + road routing run offline on-device (no internet during navigation). Download requires internet once.
- Auto reroute when off-route (uses offline graph when pack is active).
- Sends display-ready navigation JSON every 1 second over WebSocket.
- Foreground service for reliable GPS updates with the screen off / phone in pocket.
- Shows speed, heading, next maneuver, distance-to-next, remaining distance, and connection/GPS status.
- Configurable ESP host (default `192.168.4.1:81`).

### ESP8266 + 1.8" TFT display
- ESP8266 runs as WiFi access point (`BikeNav`) and WebSocket server (`ws://192.168.4.1:81/ws`).
- 128x160 ST7735 TFT UI shows: turn arrow, next instruction, next distance, remaining distance, speed, GPS/fix state, and connection/stale status.
- Partial screen updates (no full-screen clear each frame) to reduce flicker/blink.

## Hardware
- ESP8266 NodeMCU / Wemos D1 mini
- 1.8" TFT ST7735 128x160 (8-pin SPI module)
- 5V bike USB power / buck converter (with fuse), wires, enclosure

### TFT wiring (NodeMCU)
| TFT pin | ESP8266 |
|---|---|
| VCC | 3V3 |
| GND | GND |
| CS | D2 (GPIO4) |
| RST | D3 (GPIO0) |
| A0/DC | D1 (GPIO5) |
| SDA/MOSI | D7 (GPIO13) |
| SCK | D5 (GPIO14) |
| LED/BL | 3V3 |

If the screen is white or colors are wrong, change `TFT_INIT` and `tft.setRotation()` in `bikenav-esp8266/bikenav-esp8266.ino`.

## ESP8266 firmware
1. Install Arduino IDE + ESP8266 board package.
2. Install libraries: Adafruit ST7735 and ST7789, Adafruit GFX, ArduinoJson (v6), WebSockets by Markus Sattler.
3. Open `bikenav-esp8266/bikenav-esp8266.ino`, select NodeMCU/Wemos board, and upload.
4. Default AP: SSID `BikeNav`, password `bikenav123`.

## Android app
1. Open `bikenav-app/` in Android Studio (SDK 34, JDK 17).
2. Build APK: `Build > Build APK(s)` or `gradlew assembleDebug`.
3. Install `release/ZapoBikeNav-debug.apk` on your phone.

### Use
1. Power the ESP8266 display (it creates `BikeNav` WiFi).
2. Connect phone WiFi to `BikeNav`.
3. Open Zapo BikeNav, allow location/notification permissions.
4. Pick destination on the map/search, tap **Start Nav**, keep phone in pocket.

## WebSocket payload (app -> ESP8266)
```json
{"lat":12.97,"lon":77.59,"spdKmh":42,"hdg":180,"distM":1250,"distNextM":200,"arrowDeg":270,"hasDest":1,"fix":1,"turn":"left","instr":"Turn left onto Main Rd","road":"Main Rd","ts":1710000000000}
```

## Offline packs (100% offline after download)
- Open **Maps** in the app, download a region (Kerala/Alappuzha), set it Active.
- Pack contains MBTiles (map), places DB (search), and GraphHopper graph (road routing) built with GraphHopper 9.1.
- After pack is active/downloaded, app forces offline mode for map/search/routing/reroute (no runtime network needed). Pack download/manifest refresh is the only network action.
- Pack build/publish steps: `tools/README_OFFLINE_PACKS.md`.

## Notes
- Without an offline pack, online services (OSM/Nominatim/OSRM) can be used, but phone must have internet.
- This is a navigation aid only. Do not interact with the phone while riding.
