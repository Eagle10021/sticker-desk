package io.github.eagle10021.stickerlauncher

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Forecast(
    val place: String, val temperature: Int, val high: Int, val low: Int, val humidity: Int, val wind: Int,
    val code: Int, val fahrenheit: Boolean, val fetchedAt: Long, val alert: String = "",
) {
    val condition: String get() = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Showers"
        85, 86 -> "Snow showers"
        in 95..99 -> "Thunderstorm"
        else -> "Weather"
    }
    fun encode(): String = JSONObject().put("place", place).put("temperature", temperature).put("high", high).put("low", low)
        .put("humidity", humidity).put("wind", wind).put("code", code).put("fahrenheit", fahrenheit).put("fetchedAt", fetchedAt).put("alert", alert).toString()
    companion object {
        fun decode(text: String): Forecast? = runCatching {
            val o = JSONObject(text)
            Forecast(o.getString("place"), o.getInt("temperature"), o.getInt("high"), o.getInt("low"), o.getInt("humidity"),
                o.getInt("wind"), o.getInt("code"), o.getBoolean("fahrenheit"), o.getLong("fetchedAt"), o.optString("alert"))
        }.getOrNull()
    }
}

/**
 * Open-Meteo (no account or key). Only the entered city name is sent. A forecast is asked for at
 * most once an hour, and only while the home screen is visible.
 */
object Weather {
    const val MAXIMUM_AGE = 60 * 60 * 1000L

    private fun get(address: String): JSONObject {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        return try {
            check(connection.responseCode == 200)
            JSONObject(connection.inputStream.bufferedReader().readText())
        } finally {
            connection.disconnect()
        }
    }

    /** Blocking; for a background thread. Null when the city is unknown or the network fails. */
    fun fetch(city: String, fahrenheit: Boolean): Forecast? = runCatching {
        val found = get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(city.trim(), "UTF-8"))
            .getJSONArray("results").getJSONObject(0)
        val unit = if (fahrenheit) "&temperature_unit=fahrenheit&wind_speed_unit=mph" else ""
        val data = get("https://api.open-meteo.com/v1/forecast?latitude=${found.getDouble("latitude")}&longitude=${found.getDouble("longitude")}" +
            "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min&hourly=weather_code,wind_gusts_10m,apparent_temperature,precipitation,snowfall&timezone=auto&forecast_days=2&forecast_hours=24$unit")
        val current = data.getJSONObject("current")
        val daily = data.getJSONObject("daily")
        Forecast(found.getString("name"), Math.round(current.getDouble("temperature_2m")).toInt(),
            Math.round(daily.getJSONArray("temperature_2m_max").getDouble(0)).toInt(), Math.round(daily.getJSONArray("temperature_2m_min").getDouble(0)).toInt(),
            current.getInt("relative_humidity_2m"), Math.round(current.getDouble("wind_speed_10m")).toInt(), current.getInt("weather_code"),
            fahrenheit, System.currentTimeMillis(), warning(data.optJSONObject("hourly"), fahrenheit))
    }.getOrNull()

    /**
     * The worst event in the next 24 hours, worked out from the forecast itself, since Open-Meteo carries no official
     * warnings: thunderstorms, freezing rain, heavy snow or rain, strong gusts and extreme heat or cold. Empty when none.
     */
    private fun warning(hourly: JSONObject?, fahrenheit: Boolean): String {
        hourly ?: return ""
        fun numbers(key: String) = hourly.optJSONArray(key)?.let { a -> List(a.length()) { a.optDouble(it, 0.0) } }.orEmpty()
        val codes = numbers("weather_code").map { it.toInt() }
        val gust = numbers("wind_gusts_10m").maxOrNull() ?: 0.0
        val feels = numbers("apparent_temperature")
        val rain = numbers("precipitation").sum()
        val snow = numbers("snowfall").sum()
        // Thresholds in the unit asked for: gusts in km/h or mph, temperatures in degrees C or F, snow in cm, rain in mm.
        val strongWind = if (fahrenheit) 45.0 else 70.0
        val cold = if (fahrenheit) -13.0 else -25.0
        val heat = if (fahrenheit) 95.0 else 35.0
        return when {
            codes.any { it in 95..99 } -> "Thunderstorm expected"
            codes.any { it == 56 || it == 57 || it == 66 || it == 67 } -> "Freezing rain expected"
            snow >= 15.0 || codes.any { it == 75 || it == 86 } && snow >= 8.0 -> "Heavy snow expected"
            rain >= 25.0 || codes.any { it == 65 || it == 82 } && rain >= 15.0 -> "Heavy rain expected"
            gust >= strongWind -> "Strong winds expected"
            (feels.minOrNull() ?: 0.0) <= cold -> "Extreme cold expected"
            (feels.maxOrNull() ?: 0.0) >= heat -> "Extreme heat expected"
            else -> ""
        }
    }
}
