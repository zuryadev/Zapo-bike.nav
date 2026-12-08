# BikeNav ESP8266 (1.8" TFT receiver)

Receives GPS/navigation JSON from the BikeNav Android app over WiFi WebSocket and shows it on a 1.8" ST7735 TFT (128x160, 8-pin SPI).

## Hardware
- ESP8266 (NodeMCU / Wemos D1 mini)
- 1.8" TFT ST7735 128x160, 8-pin SPI module

## Wiring (NodeMCU / ESP8266)
| TFT pin | ESP8266 pin | Note |
|---|---|---|
| VCC | 3V3 | power (do NOT use 5V unless module has regulator) |
| GND | GND | |
| CS  | D2 (GPIO4) | chip select |
| RST/RESET | D3 (GPIO0) | reset |
| A0/DC/RS | D1 (GPIO5) | data/command |
| SDA/MOSI | D7 (GPIO13) | SPI MOSI (hardware) |
| SCK/SCL/CLK | D5 (GPIO14) | SPI clock (hardware) |
| LED/BL | 3V3 | backlight (or GPIO via 100 ohm for control) |

> 8-pin label mapping (common): `LED SCK SDA A0 RST CS GND VCC`. If yours differs, match by function not position.

## Arduino IDE setup
1. Install ESP8266 board package: `http://arduino.esp8266.com/stable/package_esp8266com_index.json`
2. Install libraries:
   - Adafruit ST7735 and ST7789 Library
   - Adafruit GFX Library
   - ArduinoJson (v6)
   - WebSockets by Markus Sattler (Links2004)
3. Board: NodeMCU 1.0 / Wemos D1 mini, baud 115200.

## Config (in `bikenav-esp8266.ino`)
- `AP_SSID` / `AP_PASS` (default `BikeNav` / `bikenav123`)
- WebSocket: `ws://192.168.4.1:81/ws`
- If display colors/layout are wrong, change:
  - `#define TFT_INIT INITR_BLACKTAB` -> try `INITR_GREENTAB`, `INITR_REDTAB`, or `INITR_GREENTAB2`
  - `tft.setRotation(0)` -> try `0..3`

## Phone/app pairing
1. Flash ESP8266; TFT shows SSID/pass/IP.
2. Phone WiFi: connect to `BikeNav`.
3. In BikeNav app set host to `192.168.4.1:81`, select destination, tap **Start**.
4. Keep phone in pocket.

## JSON payload (from app)
```json
{"lat":12.97,"lon":77.59,"spdKmh":42,"hdg":180,"distM":1250,"arrowDeg":315,"hasDest":1,"fix":1,"ts":1710000000000}
```

## Display states
- `NO PHONE` / `PHONE OK` / `LIVE` / `STALE`
- GPS fix status, speed, heading, distance, direction arrow
- "Signal lost" when no data for >3.5s

## Notes
- Mount in a shaded case for daylight visibility.
- Power ESP8266 from a stable 5V (bike buck converter + fuse); add 470-1000uF capacitor if it resets on engine crank.
