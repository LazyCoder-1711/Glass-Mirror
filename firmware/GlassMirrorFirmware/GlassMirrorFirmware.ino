/*
 * Glass Mirror firmware v2  --  ESP32 DevKit V1 + 1.3" OLED (128x64, I2C)
 *
 * The phone app is the gateway: it pushes time, weather, now-playing text, artwork and
 * display settings over BLE. No WiFi is used on the ESP32 (smaller sketch, faster boot).
 *
 * Libraries (Arduino Library Manager): U8g2.   BLE + Preferences come with the ESP32 core.
 * Wiring: OLED VCC->3V3, GND->GND, SDA->GPIO21, SCL->GPIO22
 *
 * BLE service 4fafc201-1fb5-459e-8fcc-c5c9c331914b  (device name "GlassMirror")
 *   ...a8 TEXT      write  "Title|Artist" UTF-8
 *   ...a9 ART       write  [offHi][offLo][data...]  48x48 1-bit XBM (6 bytes/row, 288 total, LSB = left)
 *                          offset 0xFFFF clears the artwork
 *   ...aa TIME      write  uint32 epoch seconds (LE) + int16 timezone offset minutes (LE)
 *   ...ab WEATHER   write  ASCII, e.g. "28C Cloudy"
 *   ...ac SETTINGS  write  12 bytes: mode, clockSize, clockStyle, clockAlign, hour24, showSec,
 *                          brightness, flip, sleepMin, showWeather, showDate, reserved
 */
#include <Arduino.h>
#include <Wire.h>
#include <Preferences.h>
#include <U8g2lib.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <time.h>

#define SERVICE_UUID  "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define TEXT_UUID     "beb5483e-36e1-4688-b7f5-ea07361b26a8"
#define ART_UUID      "beb5483e-36e1-4688-b7f5-ea07361b26a9"
#define TIME_UUID     "beb5483e-36e1-4688-b7f5-ea07361b26aa"
#define WEATHER_UUID  "beb5483e-36e1-4688-b7f5-ea07361b26ab"
#define SETTINGS_UUID "beb5483e-36e1-4688-b7f5-ea07361b26ac"

// Most 1.3" OLEDs are SH1106. If the picture is shifted/garbled use the SSD1306 line instead.
U8G2_SH1106_128X64_NONAME_F_HW_I2C u8g2(U8G2_R0, U8X8_PIN_NONE);
// U8G2_SSD1306_128X64_NONAME_F_HW_I2C u8g2(U8G2_R0, U8X8_PIN_NONE);

// ---------------------------------------------------------------- settings
struct __attribute__((packed)) Settings {
  uint8_t mode;        // 0 dashboard, 1 clock only, 2 media focus
  uint8_t clockSize;   // 0..5 (classic/typewriter) or 0..7 (digital)
  uint8_t clockStyle;  // 0 classic, 1 digital, 2 typewriter
  uint8_t clockAlign;  // 0 left, 1 center, 2 right
  uint8_t hour24;
  uint8_t showSec;
  uint8_t brightness;  // 0..255
  uint8_t flip;        // 180 degrees
  uint8_t sleepMin;    // 0 = never
  uint8_t showWeather;
  uint8_t showDate;
  uint8_t reserved;
};
static_assert(sizeof(Settings) == 12, "Settings must be 12 bytes");

Settings cfg = {0, 2, 0, 0, 1, 0, 200, 0, 0, 1, 1, 0};
Preferences prefs;

const uint8_t* const FONT_CLASSIC[6] = {
  u8g2_font_helvB08_tn, u8g2_font_helvB10_tn, u8g2_font_helvB12_tn,
  u8g2_font_helvB14_tn, u8g2_font_helvB18_tn, u8g2_font_helvB24_tn};
const uint8_t* const FONT_DIGITAL[8] = {
  u8g2_font_logisoso16_tn, u8g2_font_logisoso20_tn, u8g2_font_logisoso24_tn, u8g2_font_logisoso28_tn,
  u8g2_font_logisoso32_tn, u8g2_font_logisoso38_tn, u8g2_font_logisoso42_tn, u8g2_font_logisoso50_tn};
const uint8_t* const FONT_TYPEWRITER[6] = {
  u8g2_font_courB08_tn, u8g2_font_courB10_tn, u8g2_font_courB12_tn,
  u8g2_font_courB14_tn, u8g2_font_courB18_tn, u8g2_font_courB24_tn};

int styleCount(uint8_t style) { return style == 1 ? 8 : 6; }
const uint8_t* fontFor(uint8_t style, int idx) {
  if (style == 1) return FONT_DIGITAL[idx];
  if (style == 2) return FONT_TYPEWRITER[idx];
  return FONT_CLASSIC[idx];
}

void sanitize(Settings& s) {
  if (s.mode > 2) s.mode = 0;
  if (s.clockStyle > 2) s.clockStyle = 0;
  if (s.clockAlign > 2) s.clockAlign = 0;
  int maxIdx = styleCount(s.clockStyle) - 1;
  if (s.clockSize > maxIdx) s.clockSize = maxIdx;
  s.hour24 = s.hour24 ? 1 : 0;
  s.showSec = s.showSec ? 1 : 0;
  s.flip = s.flip ? 1 : 0;
  s.showWeather = s.showWeather ? 1 : 0;
  s.showDate = s.showDate ? 1 : 0;
}

// ---------------------------------------------------------------- shared state
SemaphoreHandle_t mtx;
struct Lock {
  Lock() { xSemaphoreTake(mtx, portMAX_DELAY); }
  ~Lock() { xSemaphoreGive(mtx); }
};

const int ART_W = 48, ART_H = 48, ART_BYTES = (ART_W / 8) * ART_H;  // 288
uint8_t artBuf[ART_BYTES];
bool hasArt = false;
String gTitle = "No media", gArtist = "", gWeather = "";

bool timeSynced = false;
uint32_t epochBase = 0, msBase = 0;
int16_t tzMin = 0;

volatile bool bleConnected = false;
volatile bool settingsDirty = false;
volatile bool wakeFlag = false;
bool screenOff = false;
unsigned long lastActivity = 0, dirtyAt = 0;
bool savePending = false;

// ---------------------------------------------------------------- BLE callbacks
class ServerCB : public BLEServerCallbacks {
  void onConnect(BLEServer*) override { bleConnected = true; wakeFlag = true; }
  void onDisconnect(BLEServer* s) override {
    bleConnected = false;
    wakeFlag = true;
    s->getAdvertising()->start();
  }
};

class TextCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    auto v = c->getValue();
    String s = String(v.c_str());
    String t = s, a = "";
    int bar = s.indexOf('|');
    if (bar >= 0) { t = s.substring(0, bar); a = s.substring(bar + 1); }
    if (t.length() == 0) t = "No media";
    Lock l;
    gTitle = t;
    gArtist = a;
    wakeFlag = true;
  }
};

class ArtCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    auto v = c->getValue();
    size_t len = v.length();
    if (len < 2) return;
    const uint8_t* d = (const uint8_t*)v.c_str();
    uint16_t off = ((uint16_t)d[0] << 8) | d[1];
    Lock l;
    wakeFlag = true;
    if (off == 0xFFFF) { hasArt = false; return; }
    if (off >= ART_BYTES) return;
    if (off == 0) hasArt = false;  // new image starting: hide until complete
    size_t n = len - 2;
    if (off + n > (size_t)ART_BYTES) n = ART_BYTES - off;
    memcpy(artBuf + off, d + 2, n);
    if (off + n >= (size_t)ART_BYTES) hasArt = true;
  }
};

class TimeCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    auto v = c->getValue();
    if (v.length() < 6) return;
    const uint8_t* d = (const uint8_t*)v.c_str();
    uint32_t e;
    int16_t tz;
    memcpy(&e, d, 4);
    memcpy(&tz, d + 4, 2);
    Lock l;
    epochBase = e;
    msBase = millis();
    tzMin = tz;
    timeSynced = true;
  }
};

class WeatherCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    auto v = c->getValue();
    String w = String(v.c_str());
    Lock l;
    gWeather = w;
  }
};

class SettingsCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    auto v = c->getValue();
    if (v.length() < sizeof(Settings)) return;
    Settings n;
    memcpy(&n, v.c_str(), sizeof(n));
    sanitize(n);
    Lock l;
    cfg = n;
    settingsDirty = true;
    wakeFlag = true;
  }
};

// ---------------------------------------------------------------- helpers
bool localTime(struct tm* out) {
  Lock l;
  if (!timeSynced) return false;
  uint32_t el = (millis() - msBase) / 1000;
  time_t t = (time_t)epochBase + (time_t)el + (time_t)tzMin * 60;
  gmtime_r(&t, out);
  return true;
}

struct Frame {
  Settings c;
  String title, artist, weather;
  bool art, haveTime, connected;
  struct tm t;
};

int scrollPos = 0;

void drawScrolling(const String& s, int x, int y, int w) {
  if (!s.length()) return;
  int tw = u8g2.getUTF8Width(s.c_str());
  u8g2.setClipWindow(x, 0, x + w, 64);
  if (tw <= w) {
    u8g2.drawUTF8(x, y, s.c_str());
  } else {
    int period = tw + 24;
    int phase = scrollPos % (period + 30);
    int off = phase < 30 ? 0 : phase - 30;
    u8g2.drawUTF8(x - off, y, s.c_str());
    u8g2.drawUTF8(x - off + period, y, s.c_str());
  }
  u8g2.setMaxClipWindow();
}

void formatTime(char* b, size_t n, const Frame& f, bool sec) {
  int h = f.t.tm_hour;
  if (!f.c.hour24) {
    h = h % 12;
    if (h == 0) h = 12;
  }
  if (f.c.hour24) {
    if (sec) snprintf(b, n, "%02d:%02d:%02d", h, f.t.tm_min, f.t.tm_sec);
    else snprintf(b, n, "%02d:%02d", h, f.t.tm_min);
  } else {
    if (sec) snprintf(b, n, "%d:%02d:%02d", h, f.t.tm_min, f.t.tm_sec);
    else snprintf(b, n, "%d:%02d", h, f.t.tm_min);
  }
}

// Picks the largest font <= requested size that fits maxH x maxW. Leaves that font set; returns ascent.
// If seconds are on but do not fit, falls back to HH:MM first, then shrinks the font.
int fitClock(char* buf, size_t n, const Frame& f, int maxH, int maxW) {
  int idx = f.c.clockSize;
  int top = styleCount(f.c.clockStyle) - 1;
  if (idx > top) idx = top;
  bool sec = f.c.showSec;
  formatTime(buf, n, f, sec);
  while (true) {
    u8g2.setFont(fontFor(f.c.clockStyle, idx));
    int asc = (int)u8g2.getAscent();
    int w = u8g2.getStrWidth(buf);
    if (asc <= maxH && w <= maxW) return asc;
    if (sec) {  // drop seconds before shrinking
      sec = false;
      formatTime(buf, n, f, false);
      continue;
    }
    if (idx == 0) return asc;
    idx--;
  }
}

void drawAmPm(const Frame& f, int x, int y) {
  u8g2.setFont(u8g2_font_5x7_tf);
  u8g2.drawStr(x, y, f.t.tm_hour >= 12 ? "PM" : "AM");
}

void centerText(const char* s, int y) {
  u8g2.setFont(u8g2_font_6x10_tf);
  u8g2.drawStr((128 - u8g2.getStrWidth(s)) / 2, y, s);
}

// ---------------------------------------------------------------- layouts
void drawDashboard(const Frame& f) {
  const Settings& c = f.c;
  char tb[16];
  int asc = 9;
  u8g2.setFont(u8g2_font_6x10_tf);
  String wx = c.showWeather ? f.weather : String("");
  int wW = wx.length() ? u8g2.getUTF8Width(wx.c_str()) : 0;

  if (f.haveTime) {
    int apW = c.hour24 ? 0 : 13;
    int maxW;
    if (!wW) maxW = 128 - apW;
    else if (c.clockAlign == 1) maxW = 128 - 2 * (wW + 2) - apW;
    else maxW = 128 - wW - 4 - apW;
    asc = fitClock(tb, sizeof(tb), f, 30, maxW);
    int cw = u8g2.getStrWidth(tb) + apW;
    int x = c.clockAlign == 0 ? 0 : (c.clockAlign == 1 ? (128 - cw) / 2 : 128 - cw);
    u8g2.drawStr(x, asc, tb);
    if (apW) drawAmPm(f, x + cw - apW + 1, 7);
  } else {
    u8g2.setFont(u8g2_font_6x10_tf);
    u8g2.drawStr(0, 9, "Waiting for phone");
  }
  if (wW && f.haveTime) {
    u8g2.setFont(u8g2_font_6x10_tf);
    u8g2.drawUTF8(c.clockAlign == 2 ? 0 : 128 - wW, 9, wx.c_str());
  }

  int hdrH = asc + 1;
  if (asc <= 16) u8g2.drawHLine(0, hdrH + 1, 128);
  int y0 = hdrH + 3;
  int bodyH = 64 - y0;

  u8g2.setFont(u8g2_font_6x10_tf);
  if (f.art && bodyH >= 48) {
    u8g2.drawXBM(0, y0, ART_W, ART_H, artBuf);
    drawScrolling(f.title, 52, y0 + 16, 76);
    drawScrolling(f.artist, 52, y0 + 30, 76);
    u8g2.setFont(u8g2_font_5x7_tf);
    u8g2.drawStr(52, y0 + 46, f.connected ? "BT linked" : "BT waiting");
  } else if (bodyH >= 24) {
    drawScrolling(f.title, 2, y0 + 10, 124);
    drawScrolling(f.artist, 2, y0 + 23, 124);
  } else if (bodyH >= 11) {
    String line = f.artist.length() ? f.title + " - " + f.artist : f.title;
    drawScrolling(line, 2, y0 + 9, 124);
  }
}

void drawClockMode(const Frame& f) {
  const Settings& c = f.c;
  if (!f.haveTime) {
    centerText("Waiting for phone", 36);
    return;
  }
  char tb[16];
  int apW = c.hour24 ? 0 : 13;
  int asc = fitClock(tb, sizeof(tb), f, 64, 128 - apW);
  int cw = u8g2.getStrWidth(tb) + apW;
  bool wantInfo = c.showDate || (c.showWeather && f.weather.length());
  bool showInfo = wantInfo && (asc + 15 <= 64);
  int block = asc + (showInfo ? 14 : 0);
  int top = (64 - block) / 2;
  int x = c.clockAlign == 0 ? 0 : (c.clockAlign == 1 ? (128 - cw) / 2 : 128 - cw);
  u8g2.drawStr(x, top + asc, tb);
  if (apW) drawAmPm(f, x + cw - apW + 1, top + 7);

  if (showInfo) {
    char ds[16];
    strftime(ds, sizeof(ds), "%a %d %b", &f.t);
    u8g2.setFont(u8g2_font_6x10_tf);
    int y = top + asc + 14;
    String wx = c.showWeather ? f.weather : String("");
    int wW = wx.length() ? u8g2.getUTF8Width(wx.c_str()) : 0;
    int dW = c.showDate ? u8g2.getStrWidth(ds) : 0;
    if (dW && wW) {
      if (dW + wW + 8 <= 128) {
        u8g2.drawStr(0, y, ds);
        u8g2.drawUTF8(128 - wW, y, wx.c_str());
      } else {
        u8g2.drawUTF8((128 - wW) / 2, y, wx.c_str());
      }
    } else if (dW) {
      u8g2.drawStr((128 - dW) / 2, y, ds);
    } else if (wW) {
      u8g2.drawUTF8((128 - wW) / 2, y, wx.c_str());
    }
  }
}

void drawMediaMode(const Frame& f) {
  const Settings& c = f.c;
  int rightLimit = 128;
  if (f.haveTime) {
    char tb[16];
    int apW = c.hour24 ? 0 : 13;
    int asc = fitClock(tb, sizeof(tb), f, 11, 56 - apW);
    int cw = u8g2.getStrWidth(tb) + apW;
    u8g2.drawStr(128 - cw, asc, tb);
    if (apW) drawAmPm(f, 128 - apW + 1, 7);
    rightLimit = 128 - cw - 4;
  }
  if (c.showWeather && f.weather.length() && rightLimit > 20) {
    u8g2.setFont(u8g2_font_5x7_tf);
    u8g2.setClipWindow(0, 0, rightLimit, 12);
    u8g2.drawUTF8(0, 7, f.weather.c_str());
    u8g2.setMaxClipWindow();
  }
  u8g2.drawHLine(0, 12, 128);

  u8g2.setFont(u8g2_font_6x10_tf);
  if (f.art) {
    u8g2.drawXBM(0, 15, ART_W, ART_H, artBuf);
    drawScrolling(f.title, 52, 30, 76);
    drawScrolling(f.artist, 52, 44, 76);
    u8g2.setFont(u8g2_font_5x7_tf);
    u8g2.drawStr(52, 62, f.connected ? "BT linked" : "BT waiting");
  } else {
    drawScrolling(f.title, 2, 34, 124);
    drawScrolling(f.artist, 2, 48, 124);
  }
}

void draw() {
  Frame f;
  {
    Lock l;
    f.c = cfg;
    f.title = gTitle;
    f.artist = gArtist;
    f.weather = gWeather;
    f.art = hasArt;
  }
  f.connected = bleConnected;
  f.haveTime = localTime(&f.t);

  u8g2.clearBuffer();
  if (f.c.mode == 1) drawClockMode(f);
  else if (f.c.mode == 2) drawMediaMode(f);
  else drawDashboard(f);
  u8g2.sendBuffer();
}

// ---------------------------------------------------------------- setup / loop
void applyHardware() {
  Settings c;
  {
    Lock l;
    c = cfg;
  }
  u8g2.setContrast(c.brightness);
  u8g2.setFlipMode(c.flip);
}

void setup() {
  Serial.begin(115200);
  mtx = xSemaphoreCreateMutex();

  prefs.begin("glass", false);
  if (prefs.getBytesLength("cfg") == sizeof(cfg)) {
    prefs.getBytes("cfg", &cfg, sizeof(cfg));
    sanitize(cfg);
  }

  u8g2.setBusClock(400000);
  u8g2.begin();
  applyHardware();
  u8g2.clearBuffer();
  u8g2.setFont(u8g2_font_6x10_tf);
  u8g2.drawStr(0, 12, "Glass Mirror");
  u8g2.drawStr(0, 26, "Open the app to link");
  u8g2.sendBuffer();

  BLEDevice::init("GlassMirror");
  BLEDevice::setMTU(247);
  BLEServer* server = BLEDevice::createServer();
  server->setCallbacks(new ServerCB());
  BLEService* svc = server->createService(SERVICE_UUID);

  const uint32_t W = BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR;
  svc->createCharacteristic(TEXT_UUID, W)->setCallbacks(new TextCB());
  svc->createCharacteristic(ART_UUID, W)->setCallbacks(new ArtCB());
  svc->createCharacteristic(TIME_UUID, W)->setCallbacks(new TimeCB());
  svc->createCharacteristic(WEATHER_UUID, W)->setCallbacks(new WeatherCB());
  svc->createCharacteristic(SETTINGS_UUID, W)->setCallbacks(new SettingsCB());

  svc->start();
  BLEAdvertising* adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SERVICE_UUID);
  adv->setScanResponse(true);
  adv->start();

  lastActivity = millis();
}

unsigned long lastFrame = 0, lastScroll = 0;

void loop() {
  unsigned long now = millis();

  if (wakeFlag) {
    wakeFlag = false;
    lastActivity = now;
    if (screenOff) {
      u8g2.setPowerSave(0);
      screenOff = false;
    }
  }

  if (settingsDirty) {
    settingsDirty = false;
    applyHardware();
    dirtyAt = now;
    savePending = true;
  }
  if (savePending && now - dirtyAt > 1500) {  // debounce flash writes while a slider is dragged
    savePending = false;
    Settings c;
    {
      Lock l;
      c = cfg;
    }
    prefs.putBytes("cfg", &c, sizeof(c));
  }

  uint8_t sleepMin;
  {
    Lock l;
    sleepMin = cfg.sleepMin;
  }
  if (sleepMin && !screenOff && now - lastActivity > (unsigned long)sleepMin * 60000UL) {
    u8g2.setPowerSave(1);
    screenOff = true;
  }

  if (now - lastScroll > 45) {
    scrollPos++;
    lastScroll = now;
  }
  if (!screenOff && now - lastFrame > 40) {
    lastFrame = now;
    draw();
  }
  delay(5);
}
