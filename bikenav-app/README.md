# BikeNav Android App

Android companion app for an ESP8266 + 0.98" OLED bike navigation display. The phone stays in your pocket and sends GPS/nav data to the ESP8266 over WiFi.

## What it does
- Connects to ESP8266 WebSocket: `ws://192.168.4.1:81/ws` (configurable)
- Reads phone GPS (1 Hz) and computes speed, heading, distance, and arrow angle
- Lets you save/select destinations (name + lat/lon) for arrow-to-destination navigation
- Runs as a foreground service (works with screen off / phone in pocket)
- Dark, glanceable UI with connection/GPS status

## Build / Run
1. Open `bikenav-app/` in **Android Studio** (Giraffe+).
2. Let Android Studio sync Gradle (SDK 34, JDK 17). If wrapper jar is missing, use Android Studio's Gradle or run `gradle wrapper`.
3. Install on an Android phone (min SDK 26).
4. Grant location (Allow all the time recommended) and notification permissions.

## Use
1. Power the ESP8266 display; it should create WiFi AP (e.g. `BikeNav`).
2. Connect phone WiFi to `BikeNav`.
3. Open app, confirm host is `192.168.4.1:81`, set/select destination (or use "Use current"), tap **START**.
4. Keep phone in pocket; display receives updates every second.

## ESP8266 data contract (JSON over WebSocket `/ws`)
```json
{"lat":12.9716,"lon":77.5946,"spdKmh":42,"hdg":180,"distM":1250,"arrowDeg":315,"hasDest":1,"fix":1,"ts":1710000000000}
```
- `spdKmh`: speed km/h
- `hdg`: heading degrees (0-360)
- `distM`: meters to destination
- `arrowDeg`: relative arrow angle to show on OLED (0=straight, 90=right)
- `hasDest`/`fix`: 0 or 1

## Notes
- MVP navigation is arrow + distance (no turn-by-turn). Turn-by-turn can be added by sending `turn`/`distNext`.
- For best background reliability, disable battery optimization for BikeNav.
- Use only as a riding aid; do not interact with the phone while riding.

