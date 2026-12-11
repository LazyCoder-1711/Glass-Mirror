package com.glassmirror

import android.graphics.Bitmap
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow

object Proto {
    val SERVICE: UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b")
    val TEXT: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8")
    val ART: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a9")
    val TIME: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26aa")
    val WEATHER: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26ab")
    val SETTINGS: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26ac")

    const val ART_W = 48
    const val ART_H = 48
    const val ART_BYTES = 288
}

/** The OLED font is Latin-only: fold accents (e.g. e-acute -> e) and drop anything else. */
fun asciiFold(s: String): String {
    val folded = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
    val sb = StringBuilder()
    for (ch in folded) if (ch.code in 0x20..0x7E && ch != '|') sb.append(ch)
    return sb.toString().trim()
}

/** Number of clock sizes available for a style: 0 Classic, 1 Digital, 2 Typewriter. */
fun sizeCount(style: Int): Int = if (style == 1) 8 else 6

data class DeviceSettings(
    val mode: Int = 0,          // 0 dashboard, 1 clock only, 2 media focus
    val clockSize: Int = 2,
    val clockStyle: Int = 0,
    val clockAlign: Int = 0,    // 0 left, 1 center, 2 right
    val hour24: Boolean = true,
    val showSeconds: Boolean = false,
    val brightness: Int = 200,
    val flip: Boolean = false,
    val sleepMinutes: Int = 0,
    val showWeather: Boolean = true,
    val showDate: Boolean = true,
) {
    fun toBytes(): ByteArray = byteArrayOf(
        mode.toByte(),
        clockSize.coerceIn(0, sizeCount(clockStyle) - 1).toByte(),
        clockStyle.toByte(),
        clockAlign.toByte(),
        (if (hour24) 1 else 0).toByte(),
        (if (showSeconds) 1 else 0).toByte(),
        brightness.coerceIn(0, 255).toByte(),
        (if (flip) 1 else 0).toByte(),
        sleepMinutes.coerceIn(0, 255).toByte(),
        (if (showWeather) 1 else 0).toByte(),
        (if (showDate) 1 else 0).toByte(),
        0,
    )
}

sealed class ConnState {
    data class Idle(val note: String? = null) : ConnState()
    data object Scanning : ConnState()
    data object Connecting : ConnState()
    data object Reconnecting : ConnState()
    data class Connected(val name: String) : ConnState()
}

data class MediaInfo(
    val title: String = "",
    val artist: String = "",
    val app: String = "",
    val playing: Boolean = false,
)

/** 1-bit artwork ready for the OLED plus a preview bitmap for the phone UI. */
class ArtResult(val bits: ByteArray, val preview: Bitmap) {
    override fun equals(other: Any?): Boolean = other is ArtResult && bits.contentEquals(other.bits)
    override fun hashCode(): Int = bits.contentHashCode()
}

data class WeatherInfo(
    val text: String = "",
    val updatedAt: Long = 0L,
    val error: Boolean = false,
)

data class WeatherCfg(
    val city: String = "Dhaka",
    val lat: Double = 23.8103,
    val lon: Double = 90.4125,
    val fahrenheit: Boolean = false,
    val refreshMin: Int = 30,
)

data class ArtCfg(
    val dither: Boolean = true,
    val invert: Boolean = false,
)

object Hub {
    val settings = MutableStateFlow(DeviceSettings())
    val weatherCfg = MutableStateFlow(WeatherCfg())
    val artCfg = MutableStateFlow(ArtCfg())

    val conn = MutableStateFlow<ConnState>(ConnState.Idle())
    val media = MutableStateFlow(MediaInfo())
    val rawArt = MutableStateFlow<Bitmap?>(null)
    val art = MutableStateFlow<ArtResult?>(null)
    val weather = MutableStateFlow(WeatherInfo())
    val notifAccess = MutableStateFlow(false)
}
