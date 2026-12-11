package com.glassmirror

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Open-Meteo: free, no API key. */
object WeatherRepo {
    data class City(val name: String, val admin: String, val country: String, val lat: Double, val lon: Double)

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    suspend fun search(query: String): List<City> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query, "UTF-8")
        val js = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=6&language=en&format=json&name=$q"))
        val arr = js.optJSONArray("results") ?: return@withContext emptyList()
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            City(
                name = o.optString("name"),
                admin = o.optString("admin1"),
                country = o.optString("country"),
                lat = o.getDouble("latitude"),
                lon = o.getDouble("longitude"),
            )
        }
    }

    /** Returns (temperature in Celsius, WMO weather code). */
    suspend fun current(lat: Double, lon: Double): Pair<Double, Int> = withContext(Dispatchers.IO) {
        val js = JSONObject(
            get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code&timezone=auto")
        )
        val cur = js.getJSONObject("current")
        cur.getDouble("temperature_2m") to cur.getInt("weather_code")
    }

    /** Short names so they fit the OLED. */
    fun wmo(code: Int): String = when {
        code == 0 -> "Clear"
        code in 1..2 -> "P.Cloudy"
        code == 3 -> "Cloudy"
        code == 45 || code == 48 -> "Fog"
        code in 51..57 -> "Drizzle"
        code in 61..67 -> "Rain"
        code in 71..77 -> "Snow"
        code in 80..82 -> "Showers"
        code >= 95 -> "Storm"
        else -> ""
    }
}
