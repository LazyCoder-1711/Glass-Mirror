package com.glassmirror

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

fun blePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

fun hasBlePermissions(ctx: Context): Boolean =
    blePermissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

/** Wires phone-side state (media, weather, settings) to the BLE link. Lives as long as the process. */
@OptIn(FlowPreview::class)
object Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false
    lateinit var ble: BleController
        private set

    fun init(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        Prefs.load(app)
        ble = BleController(app)

        val ready = Hub.conn.map { it is ConnState.Connected }.distinctUntilChanged()

        // persistence
        scope.launch { Hub.settings.collect { Prefs.saveSettings(it) } }
        scope.launch { Hub.weatherCfg.collect { Prefs.saveWeather(it) } }
        scope.launch { Hub.artCfg.collect { Prefs.saveArt(it) } }

        // artwork -> 1-bit (runs even when disconnected so the preview works)
        scope.launch {
            combine(Hub.rawArt, Hub.artCfg) { bmp, cfg -> bmp to cfg }.collectLatest { (bmp, cfg) ->
                Hub.art.value = bmp?.let { runCatching { Dither.process(it, cfg.dither, cfg.invert) }.getOrNull() }
            }
        }

        // phone -> ESP32
        scope.launch {
            combine(ready, Hub.settings.debounce(120)) { r, s -> r to s }.collect { (r, s) ->
                if (r) ble.sendSettings(s)
            }
        }
        scope.launch {
            combine(ready, Hub.media.map { it.title to it.artist }.distinctUntilChanged()) { r, m -> r to m }
                .collect { (r, m) -> if (r) ble.sendText(m.first, m.second) }
        }
        scope.launch {
            combine(ready, Hub.art) { r, a -> r to a }.collect { (r, a) -> if (r) ble.sendArt(a?.bits) }
        }
        scope.launch {
            combine(ready, Hub.weather.map { it.text }.distinctUntilChanged()) { r, t -> r to t }
                .collect { (r, t) -> if (r && t.isNotBlank()) ble.sendWeather(t) }
        }
        scope.launch { ready.collect { if (it) ble.sendTime() } }
        scope.launch {
            while (isActive) {
                delay(10 * 60_000L)
                if (Hub.conn.value is ConnState.Connected) ble.sendTime()
            }
        }

        // weather polling (restarts whenever city / unit / interval change)
        scope.launch {
            Hub.weatherCfg.collectLatest { cfg ->
                while (true) {
                    try {
                        val (c, code) = WeatherRepo.current(cfg.lat, cfg.lon)
                        val t = if (cfg.fahrenheit) (c * 9 / 5 + 32).roundToInt() else c.roundToInt()
                        val unit = if (cfg.fahrenheit) "F" else "C"
                        Hub.weather.value =
                            WeatherInfo("$t$unit ${WeatherRepo.wmo(code)}".trim(), System.currentTimeMillis(), false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        Hub.weather.value = Hub.weather.value.copy(error = true)
                    }
                    delay(cfg.refreshMin * 60_000L)
                }
            }
        }

        if (Prefs.autoConnect() && hasBlePermissions(app)) ble.start()
    }
}
