package com.glassmirror

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private lateinit var sp: SharedPreferences

    fun load(ctx: Context) {
        sp = ctx.getSharedPreferences("glass", Context.MODE_PRIVATE)
        val d = DeviceSettings()
        Hub.settings.value = DeviceSettings(
            mode = sp.getInt("mode", d.mode),
            clockSize = sp.getInt("clockSize", d.clockSize),
            clockStyle = sp.getInt("clockStyle", d.clockStyle),
            clockAlign = sp.getInt("clockAlign", d.clockAlign),
            hour24 = sp.getBoolean("hour24", d.hour24),
            showSeconds = sp.getBoolean("showSeconds", d.showSeconds),
            brightness = sp.getInt("brightness", d.brightness),
            flip = sp.getBoolean("flip", d.flip),
            sleepMinutes = sp.getInt("sleepMinutes", d.sleepMinutes),
            showWeather = sp.getBoolean("showWeather", d.showWeather),
            showDate = sp.getBoolean("showDate", d.showDate),
        )
        val w = WeatherCfg()
        Hub.weatherCfg.value = WeatherCfg(
            city = sp.getString("city", w.city) ?: w.city,
            lat = sp.getFloat("lat", w.lat.toFloat()).toDouble(),
            lon = sp.getFloat("lon", w.lon.toFloat()).toDouble(),
            fahrenheit = sp.getBoolean("fahrenheit", w.fahrenheit),
            refreshMin = sp.getInt("refreshMin", w.refreshMin),
        )
        Hub.artCfg.value = ArtCfg(
            dither = sp.getBoolean("dither", true),
            invert = sp.getBoolean("invert", false),
        )
    }

    fun saveSettings(s: DeviceSettings) {
        sp.edit()
            .putInt("mode", s.mode)
            .putInt("clockSize", s.clockSize)
            .putInt("clockStyle", s.clockStyle)
            .putInt("clockAlign", s.clockAlign)
            .putBoolean("hour24", s.hour24)
            .putBoolean("showSeconds", s.showSeconds)
            .putInt("brightness", s.brightness)
            .putBoolean("flip", s.flip)
            .putInt("sleepMinutes", s.sleepMinutes)
            .putBoolean("showWeather", s.showWeather)
            .putBoolean("showDate", s.showDate)
            .apply()
    }

    fun saveWeather(c: WeatherCfg) {
        sp.edit()
            .putString("city", c.city)
            .putFloat("lat", c.lat.toFloat())
            .putFloat("lon", c.lon.toFloat())
            .putBoolean("fahrenheit", c.fahrenheit)
            .putInt("refreshMin", c.refreshMin)
            .apply()
    }

    fun saveArt(c: ArtCfg) {
        sp.edit().putBoolean("dither", c.dither).putBoolean("invert", c.invert).apply()
    }

    fun lastAddress(): String? = sp.getString("address", null)
    fun saveAddress(a: String) { sp.edit().putString("address", a).apply() }
    fun autoConnect(): Boolean = sp.getBoolean("auto", false)
    fun setAutoConnect(v: Boolean) { sp.edit().putBoolean("auto", v).apply() }
}
