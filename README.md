# Glass Mirror

ESP32 DevKit V1 + 1.3" OLED (128x64) mirroring your Android phone: clock, weather, now-playing and artwork.
The phone is the gateway (BLE), so the ESP32 needs no WiFi.

NOTE: neither part was compiled in the environment that wrote it (no access to the Android or ESP32
toolchains). Expect to fix a typo or two on first build, and tell me the error text if you hit one.

## 1. Firmware
1. Arduino IDE -> install the "esp32" board package and the **U8g2** library.
2. Open `firmware/GlassMirrorFirmware/GlassMirrorFirmware.ino`, board "ESP32 Dev Module", upload.
3. Wiring: OLED VCC->3V3, GND->GND, SDA->GPIO21, SCL->GPIO22.
4. If the picture is shifted or garbled, swap to the SSD1306 line near the top of the sketch.

## 2. Android app
1. Open the `android/` folder in Android Studio (Ladybug or newer). Let Gradle sync.
2. Run on your phone (Android 8+).
3. In the app: tap **Connect** (allow Bluetooth), then **Open notification access** and enable Glass Mirror.
   Notification access is what lets the app read the playing track and artwork.

## Getting an APK without installing anything
Option A (GitHub builds it for you): create a free GitHub repo, upload the contents of this folder
(so `android/` and `.github/` sit at the repo root), open the **Actions** tab -> **Build APK** -> **Run workflow**.
When it finishes (about 5-10 min), download `GlassMirror-apk` from the run page, unzip it and you get `app-debug.apk`.

Option B (Android Studio): open `android/`, then Build -> Build APK(s). The file is at
`android/app/build/outputs/apk/debug/app-debug.apk`.

Install: copy the APK to your phone, tap it, and allow "Install unknown apps" for your file manager or browser.
(The workflow has not been run yet; if it fails, paste me the error from the Actions log.)

## What you can change from the phone
- Clock: 6-8 sizes, 3 styles (Classic / Digital / Typewriter), left/center/right, 12/24h, seconds, date
- Layout: Dashboard / Clock only / Media focus
- Display: brightness, flip 180, auto-sleep (settings are saved on the ESP32)
- Weather: city search, C/F, refresh interval (Open-Meteo, no key)
- Artwork: dither on/off, invert
- Live OLED preview in the app (an approximation, it uses system fonts)

## Limits
- OLED font is Latin-only: accents are folded, other scripts show as "(non-Latin title)".
- Some players give only an artwork link instead of an image; those show text without art.
- Android may stop background Bluetooth on aggressive battery savers: set the app to "Unrestricted" battery.
