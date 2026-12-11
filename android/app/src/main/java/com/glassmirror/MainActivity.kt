package com.glassmirror

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppFont.load(this)
        setContent { GlassTheme { Root() } }
    }

    override fun onResume() {
        super.onResume()
        Hub.notifAccess.value = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
    }
}

private fun update(f: (DeviceSettings) -> DeviceSettings) {
    Hub.settings.value = f(Hub.settings.value)
}

@Composable
private fun Root() {
    GlassScreen {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Header()
            ConnectionCard()
            PreviewCard()
            NowPlayingCard()
            ClockCard()
            LayoutCard()
            DisplayCard()
            WeatherCard()
            ArtworkCard()
            FontCard()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Header() {
    Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
        Text("Glass Mirror", color = GC.textHi, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("Your phone, on a 1.3\" OLED", color = GC.textLo, fontSize = 14.sp)
    }
}

// ------------------------------------------------------------------ connection
@Composable
private fun ConnectionCard() {
    val ctx = LocalContext.current
    val conn by Hub.conn.collectAsState()
    val access by Hub.notifAccess.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) startMirror(ctx)
    }

    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (dot, label) = when (val c = conn) {
                is ConnState.Connected -> GC.good to "Connected to ${c.name}"
                ConnState.Scanning -> GC.warn to "Searching for your ESP32..."
                ConnState.Connecting -> GC.warn to "Connecting..."
                ConnState.Reconnecting -> GC.warn to "Reconnecting..."
                is ConnState.Idle -> GC.bad to (c.note ?: "Not connected")
            }
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.size(10.dp))
            Text(label, color = GC.textHi, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            val active = conn !is ConnState.Idle
            GlassButton(if (active) "Disconnect" else "Connect", primary = !active) {
                if (active) {
                    Engine.ble.stop()
                    ctx.stopService(Intent(ctx, MirrorService::class.java))
                } else if (hasBlePermissions(ctx)) {
                    startMirror(ctx)
                } else {
                    launcher.launch(blePermissions())
                }
            }
        }
        if (!access) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Allow notification access so the app can read what is playing and its artwork.",
                color = GC.textLo,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            GlassButton("Open notification access") {
                ctx.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            }
        }
    }
}

private fun startMirror(ctx: android.content.Context) {
    ContextCompat.startForegroundService(ctx, Intent(ctx, MirrorService::class.java))
    Engine.ble.start()
}

// ------------------------------------------------------------------ live OLED preview
@Composable
private fun PreviewCard() {
    val s by Hub.settings.collectAsState()
    val media by Hub.media.collectAsState()
    val art by Hub.art.collectAsState()
    val wx by Hub.weather.collectAsState()
    val conn by Hub.conn.collectAsState()
    GlassCard {
        SectionTitle("Live preview")
        OledPreview(s, media, art, if (s.showWeather) wx.text else "", conn is ConnState.Connected, Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Text("Approximation. The real screen uses its own bitmap fonts.", color = GC.textLo, fontSize = 11.sp)
    }
}

// ------------------------------------------------------------------ now playing
@Composable
private fun NowPlayingCard() {
    val m by Hub.media.collectAsState()
    val raw by Hub.rawArt.collectAsState()
    GlassCard {
        SectionTitle("Now playing")
        Row(verticalAlignment = Alignment.CenterVertically) {
            val shape = ContinuousShape(16.dp)
            Box(Modifier.size(72.dp).clip(shape).background(Color.White.copy(alpha = 0.1f))) {
                val bmp = raw
                if (bmp != null) {
                    val img = remember(bmp) {
                        runCatching {
                            (if (bmp.config == android.graphics.Bitmap.Config.HARDWARE)
                                bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else bmp).asImageBitmap()
                        }.getOrNull()
                    }
                    if (img != null) {
                        Image(img, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    }
                } else {
                    Text("♪", color = GC.textLo, fontSize = 28.sp, modifier = Modifier.align(Alignment.Center))
                }
            }
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    m.title.ifBlank { "Nothing playing" },
                    color = GC.textHi, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    m.artist.ifBlank { "Start a song in any music app" },
                    color = GC.textLo, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (m.app.isNotBlank()) {
                    Text(
                        m.app + if (m.playing) "  ·  playing" else "  ·  paused",
                        color = GC.accent, fontSize = 12.sp, maxLines = 1,
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ clock
@Composable
private fun ClockCard() {
    val s by Hub.settings.collectAsState()
    val maxIdx = sizeCount(s.clockStyle) - 1
    val sizeNames = if (s.clockStyle == 1)
        listOf("XS", "S", "M", "L", "XL", "2XL", "3XL", "Huge") else listOf("XS", "S", "M", "L", "XL", "2XL")
    GlassCard {
        SectionTitle("Clock")
        Labeled("Size", sizeNames[s.clockSize.coerceIn(0, maxIdx)]) {
            GlassSlider(s.clockSize.toFloat(), 0f..maxIdx.toFloat(), steps = maxIdx - 1) { v ->
                update { it.copy(clockSize = v.toInt()) }
            }
        }
        Text(
            "Seconds are dropped automatically if they would not fit at this size.",
            color = GC.textLo, fontSize = 11.sp,
        )
        Spacer(Modifier.height(10.dp))
        Labeled("Style") {
            GlassSegment(listOf("Classic", "Digital", "Typewriter"), s.clockStyle) { i ->
                update { it.copy(clockStyle = i, clockSize = it.clockSize.coerceAtMost(sizeCount(i) - 1)) }
            }
        }
        Labeled("Position") {
            GlassSegment(listOf("Left", "Center", "Right"), s.clockAlign) { i -> update { it.copy(clockAlign = i) } }
        }
        SettingRow("24-hour time") { GlassToggle(s.hour24) { v -> update { it.copy(hour24 = v) } } }
        SettingRow("Show seconds") { GlassToggle(s.showSeconds) { v -> update { it.copy(showSeconds = v) } } }
        SettingRow("Show date", "Clock-only mode") { GlassToggle(s.showDate) { v -> update { it.copy(showDate = v) } } }
    }
}

// ------------------------------------------------------------------ layout
@Composable
private fun LayoutCard() {
    val s by Hub.settings.collectAsState()
    GlassCard {
        SectionTitle("Screen layout")
        GlassSegment(listOf("Dashboard", "Clock only", "Media focus"), s.mode) { i -> update { it.copy(mode = i) } }
        Spacer(Modifier.height(6.dp))
        Text(
            when (s.mode) {
                1 -> "Big clock, centred, with date and weather underneath."
                2 -> "Large artwork and track info with a small clock in the corner."
                else -> "Clock and weather on top, now playing below."
            },
            color = GC.textLo, fontSize = 12.sp,
        )
    }
}

// ------------------------------------------------------------------ display
@Composable
private fun DisplayCard() {
    val s by Hub.settings.collectAsState()
    GlassCard {
        SectionTitle("Display")
        Labeled("Brightness", "${(s.brightness * 100 / 255)}%") {
            GlassSlider(s.brightness.toFloat(), 0f..255f) { v -> update { it.copy(brightness = v.toInt()) } }
        }
        SettingRow("Flip 180°", "For upside-down mounting") { GlassToggle(s.flip) { v -> update { it.copy(flip = v) } } }
        Labeled("Auto sleep", if (s.sleepMinutes == 0) "Never" else "${s.sleepMinutes} min") {
            GlassSlider(s.sleepMinutes.toFloat(), 0f..30f, steps = 29) { v -> update { it.copy(sleepMinutes = v.toInt()) } }
        }
        Text("Wakes when a track changes or the phone reconnects.", color = GC.textLo, fontSize = 11.sp)
    }
}

// ------------------------------------------------------------------ weather
@Composable
private fun WeatherCard() {
    val cfg by Hub.weatherCfg.collectAsState()
    val wx by Hub.weather.collectAsState()
    val s by Hub.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val results = remember { mutableStateListOf<WeatherRepo.City>() }

    fun search() {
        val q = query.trim()
        if (q.length < 2) return
        scope.launch {
            busy = true
            err = null
            try {
                val r = WeatherRepo.search(q)
                results.clear()
                results.addAll(r)
                if (r.isEmpty()) err = "No matches"
            } catch (_: Exception) {
                err = "Could not search. Check your connection."
            }
            busy = false
        }
    }

    GlassCard {
        SectionTitle("Weather")
        SettingRow("Show on OLED") { GlassToggle(s.showWeather) { v -> update { it.copy(showWeather = v) } } }
        Text(
            if (wx.text.isBlank()) (if (wx.error) "Weather unavailable" else "Loading...") else "${cfg.city}: ${wx.text}",
            color = GC.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        Labeled("Units") {
            GlassSegment(listOf("°C", "°F"), if (cfg.fahrenheit) 1 else 0) { i ->
                Hub.weatherCfg.value = cfg.copy(fahrenheit = i == 1)
            }
        }
        Labeled("Refresh every", "${cfg.refreshMin} min") {
            GlassSlider(cfg.refreshMin.toFloat(), 10f..120f, steps = 10) { v ->
                Hub.weatherCfg.value = cfg.copy(refreshMin = ((v / 10f).toInt() * 10).coerceAtLeast(10))
            }
        }
        Spacer(Modifier.height(6.dp))
        val shape = RoundedCornerShape(50)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Color.White.copy(alpha = 0.1f))
                .padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search city", color = GC.textLo, fontSize = 15.sp)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(color = GC.textHi, fontSize = 15.sp),
                    cursorBrush = SolidColor(GC.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            GlassButton(if (busy) "..." else "Search", primary = true) { search() }
        }
        err?.let { Text(it, color = GC.warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        results.forEach { c ->
            val label = listOf(c.name, c.admin, c.country).filter { it.isNotBlank() }.joinToString(", ")
            Text(
                label,
                color = GC.textHi, fontSize = 14.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ContinuousShape(14.dp))
                    .clickable {
                        Hub.weatherCfg.value = cfg.copy(city = c.name, lat = c.lat, lon = c.lon)
                        results.clear()
                        query = ""
                    }
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ artwork
@Composable
private fun ArtworkCard() {
    val cfg by Hub.artCfg.collectAsState()
    val art by Hub.art.collectAsState()
    GlassCard {
        SectionTitle("Artwork")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(96.dp).clip(ContinuousShape(12.dp)).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val p = art?.preview
                if (p != null) {
                    Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
                } else {
                    Text("No art", color = GC.textLo, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                SettingRow("Dither", "Smoother shading") {
                    GlassToggle(cfg.dither) { v -> Hub.artCfg.value = cfg.copy(dither = v) }
                }
                SettingRow("Invert") { GlassToggle(cfg.invert) { v -> Hub.artCfg.value = cfg.copy(invert = v) } }
            }
        }
    }
}

// ------------------------------------------------------------------ font
@Composable
private fun FontCard() {
    val ctx = LocalContext.current
    var err by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            err = if (AppFont.install(ctx, uri)) null else "Could not load that file. Pick a .ttf font."
        }
    }
    GlassCard {
        SectionTitle("App font")
        Text(AppFont.name, color = GC.accent, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("The quick brown fox jumps over the lazy dog 0123456789", color = GC.textHi, fontSize = 16.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // "*/*" because file managers report different MIME types for .ttf
            GlassButton("Choose TTF", primary = true) { picker.launch(arrayOf("*/*")) }
            GlassButton("Use default") {
                AppFont.reset(ctx)
                err = null
            }
        }
        err?.let { Text(it, color = GC.warn, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
    }
}
