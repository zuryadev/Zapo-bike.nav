#include <Arduino.h>
#include <ESP8266WiFi.h>
#include <WebSocketsServer.h>
#include <SPI.h>
#include <Adafruit_GFX.h>
#include <Adafruit_ST7735.h>
#include <ArduinoJson.h>
#include <math.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

// ====== WIFI / WS CONFIG ======
static const char *AP_SSID = "BikeNav";
static const char *AP_PASS = "bikenav123"; // min 8 chars; set "" for open AP
static const uint16_t WS_PORT = 81;          // app default: ws://192.168.4.1:81/ws

// ====== 1.8" TFT (8-pin, ST7735) WIRING (NodeMCU / Wemos D1 mini) ======
// TFT VCC  -> 3V3
// TFT GND  -> GND
// TFT CS   -> D2  (GPIO4)
// TFT RST  -> D3  (GPIO0)
// TFT A0/DC-> D1  (GPIO5)
// TFT SDA  -> D7  (GPIO13, MOSI)
// TFT SCK  -> D5  (GPIO14)
// TFT LED  -> 3V3 (or a GPIO via resistor for brightness control)
#define TFT_CS   D2
#define TFT_DC   D1
#define TFT_RST  D3

// If white/wrong colors/offset: try INITR_GREENTAB / INITR_REDTAB / INITR_BLACKTAB / INITR_18GREENTAB
#define TFT_INIT INITR_GREENTAB

static const unsigned long STALE_MS = 3500;

Adafruit_ST7735 tft = Adafruit_ST7735(TFT_CS, TFT_DC, TFT_RST);
WebSocketsServer webSocket(WS_PORT);

struct NavData {
  double lat = 0;
  double lon = 0;
  int spdKmh = 0;
  int hdg = 0;
  int distM = 0;
  int distNextM = 0;
  int arrowDeg = 0;
  bool hasDest = false;
  bool fix = false;
  unsigned long ts = 0;
  unsigned long lastRxMs = 0;
  bool everRx = false;
  int clientCount = 0;
  String turn = "head";
  String instr = "Set destination";
  String road = "";
};

NavData nav;
bool dirty = true;
unsigned long lastDrawMs = 0;

// Render cache to avoid blinking/full redraws
int lastSpd = -999, lastHdg = -999, lastDist = -999, lastDistNext = -999, lastArrow = -999;
int lastClient = -1, lastFix = -1, lastHasDest = -1, lastStale = -1;
String lastTurn = "", lastInstr = "", lastRoad = "", lastBottom = "";
bool layoutDrawn = false;

uint16_t COL_BG = ST77XX_BLACK;
uint16_t COL_PANEL = 0x0841;
uint16_t COL_ACCENT = 0x07E0;  // green
uint16_t COL_ACCENT2 = 0x5DFD; // cyan
uint16_t COL_WARN = 0xFD20;    // amber
uint16_t COL_DANGER = 0xF800;  // red
uint16_t COL_MUTED = 0x9CD3;
uint16_t COL_WHITE = ST77XX_WHITE;

float normalizeDeg(float d) {
  while (d < 0) d += 360;
  while (d >= 360) d -= 360;
  return d;
}

const char *cardinal(int deg) {
  static const char *dirs[] = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
  int idx = (int)((normalizeDeg((float)deg) + 22.5f) / 45.0f) % 8;
  return dirs[idx];
}

String formatDist(int m) {
  if (m < 0) m = 0;
  if (m < 1000) return String(m) + "m";
  char buf[16];
  dtostrf(m / 1000.0f, 0, 2, buf);
  return String(buf) + "km";
}

String shortInstr(String s) {
  s.trim();
  if (s.length() == 0) return "Follow route";
  if (s.length() > 42) s = s.substring(0, 41) + ".";
  return s;
}

void fillRectText(int x, int y, int w, int h, const String &txt, uint8_t size, uint16_t fg, uint16_t bg, bool center=false) {
  tft.fillRect(x, y, w, h, bg);
  tft.setTextSize(size);
  tft.setTextColor(fg, bg);
  int16_t x1, y1; uint16_t tw, th;
  tft.getTextBounds(txt, 0, 0, &x1, &y1, &tw, &th);
  int cx = x;
  if (center) cx = x + ((int)w - (int)tw) / 2;
  if (cx < x) cx = x;
  tft.setCursor(cx, y + (h - (int)th) / 2);
  tft.print(txt);
}

void drawArrowIcon(int cx, int cy, const String &turn, uint16_t color) {
  // clear area
  tft.fillRect(cx - 34, cy - 34, 68, 68, COL_BG);
  tft.drawCircle(cx, cy, 30, 0x2104);
  if (turn == "arrive") {
    tft.fillCircle(cx, cy, 10, color);
    tft.fillCircle(cx, cy, 4, COL_BG);
    return;
  }
  if (turn == "head") {
    tft.fillCircle(cx, cy, 5, color);
    tft.drawCircle(cx, cy, 12, color);
    return;
  }
  // base arrow points up
  int shaftW = 7;
  auto drawUp = [&](int ox, int oy) {
    tft.fillRect(cx + ox - shaftW/2, cy + oy - 8, shaftW, 26, color);
    tft.fillTriangle(cx + ox - 16, cy + oy - 4, cx + ox + 16, cy + oy - 4, cx + ox, cy + oy - 24, color);
  };
  auto drawRight = [&](int ox, int oy) {
    tft.fillRect(cx + ox - 12, cy + oy - shaftW/2, 22, shaftW, color);
    tft.fillTriangle(cx + ox + 8, cy + oy - 16, cx + ox + 8, cy + oy + 16, cx + ox + 28, cy + oy, color);
  };
  auto drawLeft = [&](int ox, int oy) {
    tft.fillRect(cx + ox - 10, cy + oy - shaftW/2, 22, shaftW, color);
    tft.fillTriangle(cx + ox - 8, cy + oy - 16, cx + ox - 8, cy + oy + 16, cx + ox - 28, cy + oy, color);
  };
  auto drawU = [&]() {
    tft.fillRect(cx + 6, cy - 10, 7, 26, color);
    tft.fillRect(cx - 12, cy - 10, 25, 7, color);
    tft.fillRect(cx - 12, cy - 10, 7, 18, color);
    tft.fillTriangle(cx - 22, cy + 6, cx + 6, cy + 6, cx - 8, cy + 24, color);
  };

  if (turn == "straight") { drawUp(0,2); }
  else if (turn == "right") { drawRight(-4,0); }
  else if (turn == "left") { drawLeft(4,0); }
  else if (turn == "slight_right") { drawUp(-6,6); tft.fillTriangle(cx+4, cy-18, cx+24, cy-18, cx+20, cy-2, color); }
  else if (turn == "slight_left") { drawUp(6,6); tft.fillTriangle(cx-4, cy-18, cx-24, cy-18, cx-20, cy-2, color); }
  else if (turn == "sharp_right") { drawRight(-8,4); }
  else if (turn == "sharp_left") { drawLeft(8,4); }
  else if (turn == "uturn") { drawU(); }
  else { drawUp(0,2); }
}

void drawLayout() {
  tft.fillScreen(COL_BG);
  tft.fillRect(0, 0, 128, 16, COL_PANEL);
  tft.fillRect(0, 112, 128, 16, COL_PANEL);
  tft.drawFastHLine(0, 16, 128, 0x2104);
  tft.drawFastHLine(78, 16, 1, 0x2104);
  tft.drawFastVLine(78, 16, 96, 0x2104);
  tft.setTextSize(1);
  tft.setTextColor(COL_MUTED, COL_BG);
  tft.setCursor(82, 22); tft.print("NEXT");
  tft.setCursor(82, 58); tft.print("LEFT");
  tft.setCursor(82, 90); tft.print("SPD");
  layoutDrawn = true;
  // reset cache
  lastSpd = -999; lastHdg = -999; lastDist = -999; lastDistNext = -999; lastArrow = -999;
  lastClient = -1; lastFix = -1; lastHasDest = -1; lastStale = -1;
  lastTurn = ""; lastInstr = ""; lastRoad = ""; lastBottom = "";
}

void drawBoot(const String &l1, const String &l2 = "", const String &l3 = "", const String &l4 = "") {
  tft.fillScreen(COL_BG);
  tft.setTextWrap(false);
  tft.setTextSize(2);
  tft.setTextColor(COL_ACCENT, COL_BG);
  tft.setCursor(8, 8); tft.print("BikeNav");
  tft.drawFastHLine(8, 28, 112, COL_ACCENT2);
  tft.setTextSize(1);
  tft.setTextColor(COL_WHITE, COL_BG); tft.setCursor(8, 38); tft.print(l1);
  tft.setTextColor(COL_MUTED, COL_BG);
  tft.setCursor(8, 52); tft.print(l2);
  tft.setCursor(8, 64); tft.print(l3);
  tft.setCursor(8, 76); tft.print(l4);
  tft.setCursor(8, 96); tft.print("ws://192.168.4.1:81/ws");
  layoutDrawn = false;
}

void drawUI(bool force) {
  unsigned long now = millis();
  bool stale = !nav.everRx || (now - nav.lastRxMs > STALE_MS);
  if (force || !layoutDrawn) drawLayout();

  // Header (only redraw changed parts)
  if (force || nav.clientCount != lastClient || stale != lastStale || nav.everRx != (lastClient >= 0 && true)) {
    String left = "NO PHONE";
    uint16_t lc = COL_DANGER;
    if (nav.clientCount <= 0) { left = "NO PHONE"; lc = COL_DANGER; }
    else if (!nav.everRx) { left = "PHONE OK"; lc = COL_WARN; }
    else if (stale) { left = "STALE"; lc = COL_WARN; }
    else { left = "LIVE"; lc = COL_ACCENT; }
    fillRectText(0, 0, 60, 16, left, 1, lc, COL_PANEL, false);
  }
  if (force || nav.fix != lastFix) {
    fillRectText(60, 0, 36, 16, nav.fix ? "GPS" : "NOFIX", 1, nav.fix ? COL_ACCENT : COL_WARN, COL_PANEL, false);
  }
  if (force || nav.spdKmh != lastSpd) {
    char spdBuf[10]; snprintf(spdBuf, sizeof(spdBuf), "%2dk", nav.spdKmh);
    fillRectText(96, 0, 32, 16, String(spdBuf), 1, COL_WHITE, COL_PANEL, false);
  }

  // Arrow / direction
  bool showArrow = nav.hasDest && nav.fix && !stale;
  String turnShow = showArrow ? nav.turn : (nav.hasDest ? "head" : "head");
  if (force || turnShow != lastTurn || showArrow != (lastHasDest == 1 && lastFix == 1 && lastStale == 0)) {
    drawArrowIcon(39, 52, showArrow ? nav.turn : "head", showArrow ? COL_ACCENT : COL_MUTED);
  }

  // NEXT distance
  if (force || nav.distNextM != lastDistNext || nav.hasDest != lastHasDest) {
    String nd = nav.hasDest ? formatDist(nav.distNextM > 0 ? nav.distNextM : nav.distM) : "--";
    fillRectText(80, 32, 46, 20, nd, 1, nav.hasDest ? COL_WHITE : COL_MUTED, COL_BG, false);
  }
  // Remaining distance
  if (force || nav.distM != lastDist || nav.hasDest != lastHasDest) {
    String td = nav.hasDest ? formatDist(nav.distM) : "--";
    fillRectText(80, 68, 46, 18, td, 1, COL_ACCENT2, COL_BG, false);
  }
  // Speed
  if (force || nav.spdKmh != lastSpd) {
    char s2[10]; snprintf(s2, sizeof(s2), "%d", nav.spdKmh);
    fillRectText(80, 100, 46, 10, String(s2) + "kmh", 1, COL_ACCENT, COL_BG, false);
  }

  // Instruction (2 lines max)
  String instr = nav.hasDest ? shortInstr(nav.instr.length() ? nav.instr : "Follow route") : "Select destination in app";
  if (force || instr != lastInstr || nav.hasDest != lastHasDest) {
    tft.fillRect(0, 86, 78, 26, COL_BG);
    tft.setTextSize(1);
    tft.setTextColor(nav.hasDest ? COL_WHITE : COL_MUTED, COL_BG);
    String l1 = instr.substring(0, min(13, (int)instr.length()));
    String l2 = instr.length() > 13 ? instr.substring(13, min(26, (int)instr.length())) : "";
    tft.setCursor(2, 88); tft.print(l1);
    tft.setCursor(2, 98); tft.print(l2);
  }

  // Bottom status
  String bottom;
  uint16_t bc = COL_MUTED;
  if (nav.clientCount <= 0) { bottom = "WiFi: " + String(AP_SSID); bc = COL_ACCENT2; }
  else if (!nav.fix) { bottom = "Waiting for GPS..."; bc = COL_WARN; }
  else if (!nav.hasDest) { bottom = "No destination set"; bc = COL_MUTED; }
  else if (stale) { bottom = "Signal lost"; bc = COL_DANGER; }
  else { bottom = nav.road.length() ? nav.road.substring(0, min(20, (int)nav.road.length())) : "Following route"; bc = COL_ACCENT; }
  if (force || bottom != lastBottom) {
    fillRectText(0, 112, 128, 16, bottom, 1, bc, COL_PANEL, false);
  }

  lastSpd = nav.spdKmh; lastHdg = nav.hdg; lastDist = nav.distM; lastDistNext = nav.distNextM; lastArrow = nav.arrowDeg;
  lastClient = nav.clientCount; lastFix = nav.fix ? 1 : 0; lastHasDest = nav.hasDest ? 1 : 0; lastStale = stale ? 1 : 0;
  lastTurn = turnShow; lastInstr = instr; lastRoad = nav.road; lastBottom = bottom;
}

void handleMessage(uint8_t *payload, size_t len) {
  StaticJsonDocument<512> doc;
  DeserializationError err = deserializeJson(doc, payload, len);
  if (err) return;

  if (doc.containsKey("lat")) nav.lat = doc["lat"].as<double>();
  if (doc.containsKey("lon")) nav.lon = doc["lon"].as<double>();
  if (doc.containsKey("spdKmh")) nav.spdKmh = doc["spdKmh"].as<int>();
  if (doc.containsKey("hdg")) nav.hdg = (int)normalizeDeg(doc["hdg"].as<float>());
  if (doc.containsKey("distM")) nav.distM = doc["distM"].as<int>();
  if (doc.containsKey("distNextM")) nav.distNextM = doc["distNextM"].as<int>();
  if (doc.containsKey("arrowDeg")) nav.arrowDeg = (int)normalizeDeg(doc["arrowDeg"].as<float>());
  if (doc.containsKey("hasDest")) nav.hasDest = doc["hasDest"].as<int>() == 1;
  if (doc.containsKey("fix")) nav.fix = doc["fix"].as<int>() == 1;
  if (doc.containsKey("ts")) nav.ts = doc["ts"].as<unsigned long>();
  if (doc.containsKey("turn")) nav.turn = String((const char*)doc["turn"]);
  if (doc.containsKey("instr")) nav.instr = String((const char*)doc["instr"]);
  if (doc.containsKey("road")) nav.road = String((const char*)doc["road"]);

  nav.lastRxMs = millis();
  nav.everRx = true;
  dirty = true;
}

void onWebSocketEvent(uint8_t num, WStype_t type, uint8_t *payload, size_t length) {
  switch (type) {
    case WStype_DISCONNECTED:
      if (nav.clientCount > 0) nav.clientCount--;
      dirty = true;
      break;
    case WStype_CONNECTED:
      nav.clientCount++;
      dirty = true;
      webSocket.sendTXT(num, "{\"type\":\"hello\",\"device\":\"bikenav-esp8266\"}");
      break;
    case WStype_TEXT:
      handleMessage(payload, length);
      break;
    default:
      break;
  }
}

void setup() {
  Serial.begin(115200);
  delay(100);

  tft.initR(TFT_INIT);
  tft.setRotation(0); // 0=portrait 128x160; try 1/2/3 if needed
  tft.fillScreen(COL_BG);
  tft.setTextWrap(false);
  drawBoot("Starting WiFi AP...");

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);
  IPAddress ip = WiFi.softAPIP();
  Serial.print("AP IP: "); Serial.println(ip);

  webSocket.begin();
  webSocket.onEvent(onWebSocketEvent);

  drawBoot(String("SSID: ") + AP_SSID, String("PASS: ") + AP_PASS, String("IP: ") + ip.toString(), "Port: 81 /ws");
  delay(1200);
  drawLayout();
  drawUI(true);
  dirty = false;
}

void loop() {
  webSocket.loop();

  unsigned long now = millis();
  static bool wasStale = true;
  bool stale = !nav.everRx || (millis() - nav.lastRxMs > STALE_MS);
  if (stale != wasStale) { dirty = true; wasStale = stale; }

  if (dirty || (now - lastDrawMs > 800)) {
    drawUI(false);
    dirty = false;
    lastDrawMs = now;
  }

  delay(5);
}
