# Zapo BikeNav

Zapo BikeNav is a bike navigation display project:
- **Android app** (`bikenav-app/`): real OSM map (no coordinates), tap/search destination, OSRM routing (free), and 1 Hz nav payload over WiFi WebSocket.
- **ESP8266 display firmware** (`bikenav-esp8266/`): receives nav data and shows turn arrow, next instruction, next distance, remaining distance, speed/GPS on a 1.8" ST7735 TFT.

## Android app
- Open `bikenav-app/` in Android Studio (SDK 34, JDK 17).
- Build APK: `Build > Build APK(s)` or `gradlew assembleDebug`.
- APK (debug): `release/ZapoBikeNav-debug.apk` (when built).

## ESP8266 (1.8" TFT 8-pin ST7735)
Wiring (NodeMCU): `VCC->3V3, GND->GND, LED->3V3, CS->D2, RST->D3, A0/DC->D1, SDA/MOSI->D7, SCK->D5`.
- WiFi AP: `BikeNav` / `bikenav123`
- WebSocket: `ws://192.168.4.1:81/ws`

Libraries: Adafruit ST7735 and ST7789, Adafruit GFX, ArduinoJson v6, WebSockets (Links2004).

## Notes
- Map/search/routing use free services (OSM/Nominatim/OSRM). Route fetch needs internet; if phone is on BikeNav WiFi, fetch route before connecting or keep mobile data on. Fallback is bearing-to-destination.
- If TFT is white/wrong, change `TFT_INIT` / `tft.setRotation()` in `bikenav-esp8266/bikenav-esp8266.ino`.
