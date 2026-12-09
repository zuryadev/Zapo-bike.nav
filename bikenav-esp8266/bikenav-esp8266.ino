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

static const char *AP_SSID = "BikeNav";
static const char *AP_PASS = "bikenav123";
static const uint16_t WS_PORT = 81;

#define TFT_CS   D2
#define TFT_DC   D1
#define TFT_RST  D3
#define BTN_PIN  D6  // momentary button to GND (optional). toggles direction/map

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
  String instr = "Ready";
  String road = "";
};

NavData nav;
bool dirty = true;
unsigned long lastDrawMs = 0;
bool splashMode = true;
uint8_t viewMode = 1; // 0 = direction, 1 = map (default)
bool lastBtn = HIGH;
unsigned long lastBtnMs = 0;

static const uint8_t MAX_PTS = 24;
int8_t mapX[MAX_PTS];
int8_t mapY[MAX_PTS];
uint8_t mapCount = 0;

int lastSpd = -999, lastDist = -999, lastDistNext = -999;
int lastClient = -1, lastFix = -1, lastHasDest = -1, lastStale = -1;
int lastView = -1;
String lastTurn = "", lastInstr = "", lastBottom = "";
bool layoutDrawn = false;
unsigned long lastMapDrawMs = 0;

uint16_t COL_BG = ST77XX_BLACK;
uint16_t COL_PANEL = 0x0841;
uint16_t COL_ACCENT = 0x07E0;
uint16_t COL_ACCENT2 = 0x5DFD;
uint16_t COL_WARN = 0xFD20;
uint16_t COL_DANGER = 0xF800;
uint16_t COL_MUTED = 0x9CD3;
uint16_t COL_WHITE = ST77XX_WHITE;
uint16_t COL_ROAD = 0x2945;

float normalizeDeg(float d) {
  while (d < 0) d += 360;
  while (d >= 360) d -= 360;
  return d;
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
  tft.setCursor(cx, y + ((int)h - (int)th) / 2);
  tft.print(txt);
}

void drawZapoLogo(int x, int y) {
  // simple Z mark
  tft.drawRoundRect(x, y, 22, 22, 4, COL_ACCENT);
  tft.drawLine(x+5, y+6, x+16, y+6, COL_ACCENT);
  tft.drawLine(x+16, y+6, x+5, y+15, COL_ACCENT2);
  tft.drawLine(x+5, y+15, x+16, y+15, COL_ACCENT);
  tft.setTextSize(2);
  tft.setTextColor(COL_ACCENT, COL_BG);
  tft.setCursor(x+28, y+2);
  tft.print("ZAPO");
  tft.setTextSize(1);
  tft.setTextColor(COL_MUTED, COL_BG);
  tft.setCursor(x+28, y+20);
  tft.print("BIKENAV");
}

void drawSplash() {
  tft.fillScreen(COL_BG);
  tft.fillRoundRect(6, 8, 116, 144, 8, COL_BG);
  tft.drawRoundRect(6, 8, 116, 144, 8, COL_ACCENT);
  drawZapoLogo(14, 20);
  tft.drawFastHLine(14, 48, 100, 0x2104);

  tft.setTextSize(1);
  tft.setTextColor(COL_MUTED, COL_BG);
  tft.setCursor(14, 58); tft.print("Connect phone WiFi");
  tft.setTextColor(COL_WHITE, COL_BG);
  tft.setCursor(14, 70); tft.print(AP_SSID);
  tft.setTextColor(COL_MUTED, COL_BG);
  tft.setCursor(14, 84); tft.print("Password");
  tft.setTextColor(COL_WHITE, COL_BG);
  tft.setCursor(14, 96); tft.print(AP_PASS);

  tft.setTextColor(COL_MUTED, COL_BG);
  tft.setCursor(14, 112); tft.print("Display IP");
  tft.setTextColor(COL_ACCENT2, COL_BG);
  tft.setCursor(14, 124); tft.print(WiFi.softAPIP().toString());

  tft.setTextColor(COL_ACCENT, COL_BG);
  tft.setCursor(14, 140); tft.print("Waiting for phone...");
  layoutDrawn = false;
}

void drawArrowIcon(int cx, int cy, const String &turn, uint16_t color) {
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
    tft.drawLine(cx, cy-20, cx, cy-6, color);
    return;
  }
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

void resetRenderState() {
  layoutDrawn = false;
  lastSpd = -999; lastDist = -999; lastDistNext = -999;
  lastClient = -1; lastFix = -1; lastHasDest = -1; lastStale = -1;
  lastView = -1; lastTurn = ""; lastInstr = ""; lastBottom = "";
}

void drawDirectionLayout() {
  tft.fillScreen(COL_BG);
  tft.fillRect(0, 0, 128, 18, COL_PANEL);
  tft.fillRect(0, 138, 128, 22, COL_PANEL);
  tft.drawFastHLine(0, 18, 128, 0x2104);
  tft.drawFastHLine(0, 138, 128, 0x2104);
  layoutDrawn = true;
  resetRenderState();
  layoutDrawn = true;
}

void drawMapLayout() {
  tft.fillScreen(COL_BG);
  tft.fillRect(0, 0, 128, 18, COL_PANEL);
  tft.fillRect(0, 138, 128, 22, COL_PANEL);
  tft.drawFastHLine(0, 18, 128, 0x2104);
  tft.drawFastHLine(0, 138, 128, 0x2104);
  layoutDrawn = true;
  resetRenderState();
  layoutDrawn = true;
}

void drawMapCanvas() {
  // heading-up mini route view in main area
  tft.fillRect(0, 19, 128, 118, COL_BG);
  tft.drawRoundRect(4, 24, 120, 94, 6, 0x2104);
  // subtle grid
  for (int y = 34; y < 114; y += 14) tft.drawFastHLine(8, y, 112, 0x1082);
  for (int x = 16; x < 120; x += 20) tft.drawFastVLine(x, 28, 86, 0x1082);
  // N marker (heading-up)
  tft.setTextSize(1); tft.setTextColor(COL_MUTED, COL_BG); tft.setCursor(8, 28); tft.print("N");

  // route polyline
  if (mapCount >= 2) {
    for (uint8_t i = 0; i < mapCount - 1; i++) {
      int x1 = 64 + (int)mapX[i] * 2;
      int y1 = 100 - (int)mapY[i] * 2;
      int x2 = 64 + (int)mapX[i+1] * 2;
      int y2 = 100 - (int)mapY[i+1] * 2;
      x1 = constrain(x1, 8, 120); x2 = constrain(x2, 8, 120);
      y1 = constrain(y1, 28, 114); y2 = constrain(y2, 28, 114);
      tft.drawLine(x1, y1, x2, y2, COL_ACCENT2);
      tft.drawLine(x1, y1+1, x2, y2+1, COL_ACCENT2);
    }
    int dx = constrain(64 + (int)mapX[mapCount-1] * 2, 8, 120);
    int dy = constrain(100 - (int)mapY[mapCount-1] * 2, 28, 114);
    tft.fillCircle(dx, dy, 4, COL_WARN);
    tft.drawCircle(dx, dy, 5, COL_WHITE);
  } else if (nav.hasDest) {
    float a = (nav.arrowDeg - 90.0f) * (float)M_PI / 180.0f;
    int x2 = 64 + (int)(cos(a) * 34);
    int y2 = 82 + (int)(sin(a) * 34);
    tft.drawLine(64, 82, x2, y2, COL_ACCENT2);
    tft.drawLine(64, 83, x2, y2+1, COL_ACCENT2);
    tft.fillCircle(x2, y2, 4, COL_WARN);
  } else {
    tft.setTextColor(COL_MUTED, COL_BG); tft.setTextSize(1);
    tft.setCursor(28, 66); tft.print("No route");
  }

  // current position marker (bottom-center, heading up)
  tft.fillTriangle(64, 90, 56, 108, 72, 108, COL_ACCENT);
  tft.fillCircle(64, 102, 2, COL_BG);
}

void drawDirectionView(bool force) {
  const bool stale = nav.everRx && (millis() - nav.lastRxMs > STALE_MS);
  const String turn = nav.turn.length() ? nav.turn : "head";
  const String instr = shortInstr(nav.instr);
  bool showArrow = nav.hasDest && nav.fix && !stale;
  String turnShow = showArrow ? turn : "head";
  uint16_t color = showArrow ? COL_ACCENT : COL_MUTED;

  tft.fillRect(0, 0, 128, 18, COL_PANEL);
  tft.setTextSize(1);
  tft.setTextColor(COL_ACCENT, COL_PANEL); tft.setCursor(3, 5); tft.print("ZAPO");
  tft.setTextColor(COL_WHITE, COL_PANEL); tft.setCursor(30, 5); tft.print("NAV");
  uint16_t dot = stale ? COL_DANGER : (nav.clientCount > 0 ? COL_ACCENT : COL_WARN);
  tft.fillCircle(98, 9, 3, dot);
  tft.setTextColor(dot, COL_PANEL); tft.setCursor(104, 5);
  tft.print(stale ? "OLD" : (nav.clientCount > 0 ? "LIVE" : "WAIT"));

  String d = nav.hasDest ? formatDist(nav.distNextM) : "---";
  if (force || lastDistNext != nav.distNextM || lastHasDest != (int)nav.hasDest) {
    fillRectText(0, 20, 128, 26, d, 3, nav.hasDest ? COL_ACCENT2 : COL_MUTED, COL_BG, true);
  }

  if (force || lastTurn != turnShow || lastHasDest != (int)nav.hasDest) {
    tft.fillRect(10, 48, 108, 66, COL_BG);
    int cx = 64, cy = 82;
    auto up=[&](int ox,int oy,int s){ tft.fillRect(cx+ox-s, cy+oy-6, s*2, 30, color); tft.fillTriangle(cx+ox-s*3, cy+oy-2, cx+ox+s*3, cy+oy-2, cx+ox, cy+oy-30, color); };
    auto right=[&](){ tft.fillRect(cx-18, cy-5, 28, 10, color); tft.fillTriangle(cx+8, cy-24, cx+8, cy+24, cx+38, cy, color); };
    auto left=[&](){ tft.fillRect(cx-10, cy-5, 28, 10, color); tft.fillTriangle(cx-8, cy-24, cx-8, cy+24, cx-38, cy, color); };
    if (turnShow=="right"||turnShow=="sharp_right") right();
    else if (turnShow=="left"||turnShow=="sharp_left") left();
    else if (turnShow=="slight_right"){ up(0,8,5); tft.fillTriangle(cx+10,cy-28,cx+38,cy-20,cx+30,cy+2,color); }
    else if (turnShow=="slight_left"){ up(0,8,5); tft.fillTriangle(cx-10,cy-28,cx-38,cy-20,cx-30,cy+2,color); }
    else if (turnShow=="uturn"){ tft.fillRect(cx+8,cy-16,8,30,color); tft.fillRect(cx-18,cy-16,34,8,color); tft.fillRect(cx-18,cy-16,8,20,color); tft.fillTriangle(cx-30,cy+4,cx+2,cy+4,cx-14,cy+30,color); }
    else if (turnShow=="roundabout"){ tft.drawCircle(cx,cy,20,color); tft.drawCircle(cx,cy,19,color); tft.fillTriangle(cx-10,cy-18,cx+10,cy-18,cx,cy-34,color); tft.fillRect(cx-3,cy-20,6,10,COL_BG); }
    else if (turnShow=="arrive"){ tft.drawCircle(cx,cy,26,color); tft.drawCircle(cx,cy,25,color); tft.fillCircle(cx,cy,10,color); }
    else { up(0,8,6); }
    lastTurn = turnShow;
  }

  if (force || lastInstr != instr) {
    tft.fillRect(0, 116, 128, 22, COL_BG);
    tft.setTextSize(1); tft.setTextColor(COL_WHITE, COL_BG);
    String line1 = instr, line2 = "";
    if (line1.length() > 21) { int cut=line1.lastIndexOf(' ',21); if(cut<8) cut=21; line2=line1.substring(cut); line2.trim(); line1=line1.substring(0,cut); }
    tft.setCursor(2,118); tft.print(line1);
    if(line2.length()){ tft.setCursor(2,128); tft.print(line2.substring(0,min(21,(int)line2.length()))); }
    lastInstr = instr;
  }

  String bottom = String(nav.hasDest ? formatDist(nav.distM) : "---") + "  " + String(nav.spdKmh) + "km/h";
  if (force || lastBottom != bottom || lastFix != (int)nav.fix) {
    tft.fillRect(0, 138, 128, 22, COL_PANEL);
    tft.setTextSize(1); tft.setTextColor(nav.fix ? COL_ACCENT2 : COL_WARN, COL_PANEL);
    tft.setCursor(3,145); tft.print(bottom);
    tft.setTextColor(COL_MUTED, COL_PANEL); tft.setCursor(104,145); tft.print(nav.fix?"GPS":"...");
    lastBottom = bottom;
  }
  lastDistNext = nav.distNextM; lastHasDest = nav.hasDest?1:0; lastFix = nav.fix?1:0;
}

void drawMapViewScreen(bool force) {
  const bool stale = nav.everRx && (millis() - nav.lastRxMs > STALE_MS);
  const String instr = shortInstr(nav.instr);
  tft.fillRect(0, 0, 128, 18, COL_PANEL);
  tft.setTextSize(1);
  tft.setTextColor(COL_ACCENT, COL_PANEL); tft.setCursor(3, 5); tft.print("ZAPO");
  tft.setTextColor(COL_WHITE, COL_PANEL); tft.setCursor(30, 5); tft.print("MAP");
  uint16_t dot = stale ? COL_DANGER : (nav.clientCount > 0 ? COL_ACCENT : COL_WARN);
  tft.fillCircle(98, 9, 3, dot);
  tft.setTextColor(dot, COL_PANEL); tft.setCursor(104, 5);
  tft.print(stale ? "OLD" : (nav.clientCount > 0 ? "LIVE" : "WAIT"));

  if (force || lastDistNext != nav.distNextM || lastTurn != nav.turn || lastHasDest != (int)nav.hasDest || millis() - lastMapDrawMs > 1500) {
    drawMapCanvas();
    lastMapDrawMs = millis();
  }
  tft.fillRect(6, 26, 116, 18, COL_PANEL);
  tft.drawRect(6, 26, 116, 18, 0x2104);
  tft.setTextSize(1); tft.setTextColor(COL_ACCENT2, COL_PANEL);
  tft.setCursor(10, 31); tft.print(nav.hasDest ? formatDist(nav.distNextM) : "---");
  tft.setTextColor(COL_WHITE, COL_PANEL);
  String ss = instr; if (ss.length() > 13) ss = ss.substring(0,12) + ".";
  tft.setCursor(48, 31); tft.print(ss);

  String bottom = String(nav.hasDest ? formatDist(nav.distM) : "---") + " left " + String(nav.spdKmh) + "km/h";
  if (force || lastBottom != bottom || lastFix != (int)nav.fix) {
    tft.fillRect(0, 138, 128, 22, COL_PANEL);
    tft.setTextSize(1); tft.setTextColor(nav.fix ? COL_ACCENT2 : COL_WARN, COL_PANEL);
    tft.setCursor(3,145); tft.print(bottom);
    tft.setTextColor(COL_MUTED, COL_PANEL); tft.setCursor(104,145); tft.print(nav.fix?"GPS":"...");
    lastBottom = bottom;
  }
  lastDistNext = nav.distNextM; lastTurn = nav.turn; lastInstr = instr; lastHasDest = nav.hasDest?1:0; lastFix = nav.fix?1:0;
}

void drawUI(bool force) {
  unsigned long now = millis();
  bool stale = !nav.everRx || (now - nav.lastRxMs > STALE_MS);
  (void)stale;
  if (splashMode) {
    if (nav.clientCount > 0 || nav.everRx) { splashMode = false; layoutDrawn = false; force = true; }
    else return;
  }
  bool layoutForce = force || !layoutDrawn || (int)viewMode != lastView;
  if (layoutForce) {
    if (viewMode == 1) drawMapLayout(); else drawDirectionLayout();
    lastView = (int)viewMode;
    layoutForce = true;
  }
  if (viewMode == 1) drawMapViewScreen(layoutForce);
  else drawDirectionView(layoutForce);
  layoutDrawn = true;
}

void handleMessage(uint8_t *payload, size_t len) {
  StaticJsonDocument<768> doc;
  DeserializationError err = deserializeJson(doc, payload, len);
  if (err) return;

  // view command
  if (doc.containsKey("view")) {
    const char* v = doc["view"];
    if (v) {
      viewMode = (String(v) == "map") ? 1 : 0;
      dirty = true;
      if (!splashMode) { layoutDrawn = false; }
    }
  }

  // map points (heading-up, phone-projected): {"type":"map","pts":[x,y,x,y,...]}
  if (doc.containsKey("pts")) {
    JsonArray arr = doc["pts"].as<JsonArray>();
    mapCount = 0;
    for (size_t i = 0; i + 1 < arr.size() && mapCount < MAX_PTS; i += 2) {
      mapX[mapCount] = (int8_t)constrain((int)arr[i].as<int>(), -40, 40);
      mapY[mapCount] = (int8_t)constrain((int)arr[i+1].as<int>(), -10, 70);
      mapCount++;
    }
    dirty = true;
  }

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
      webSocket.sendTXT(num, "{\"type\":\"hello\",\"device\":\"zapo-bikenav\"}");
      break;
    case WStype_TEXT:
      handleMessage(payload, length);
      break;
    default:
      break;
  }
}

void handleButton() {
  bool b = digitalRead(BTN_PIN);
  if (lastBtn == HIGH && b == LOW && (millis() - lastBtnMs) > 250) {
    viewMode = (viewMode == 0) ? 1 : 0;
    dirty = true;
    layoutDrawn = false;
    lastBtnMs = millis();
  }
  lastBtn = b;
}

void setup() {
  Serial.begin(115200);
  delay(100);
  pinMode(BTN_PIN, INPUT_PULLUP);

  tft.initR(TFT_INIT);
  tft.setRotation(0);
  tft.fillScreen(COL_BG);
  tft.setTextWrap(false);

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);
  IPAddress ip = WiFi.softAPIP();
  Serial.print("AP IP: "); Serial.println(ip);

  webSocket.begin();
  webSocket.onEvent(onWebSocketEvent);

  splashMode = true;
  drawSplash();
}

void loop() {
  webSocket.loop();
  handleButton();

  unsigned long now = millis();
  static bool wasStale = true;
  bool stale = !nav.everRx || (millis() - nav.lastRxMs > STALE_MS);
  if (stale != wasStale) { dirty = true; wasStale = stale; }

  if (splashMode) {
    if (nav.clientCount > 0 || nav.everRx) {
      splashMode = false;
      layoutDrawn = false;
      dirty = true;
    } else {
      delay(10);
      return;
    }
  }

  if (dirty || (now - lastDrawMs > 800)) {
    drawUI(false);
    dirty = false;
    lastDrawMs = now;
  }

  delay(5);
}
