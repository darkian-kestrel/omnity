// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// Standby weather (v1.11.2): Open-Meteo (no API key) for a city the user
// picks by name in Settings — no location permission is read for weather.
// The URL builders and WMO mapping are pure so they are unit-tested; the
// activity does the HTTP.
package com.darkian.omnity.dynamicisland.core

object StandbyWeather {

    /** Open-Meteo geocoding search for a place name (first hit wins). */
    fun geocodeUrl(city: String): String =
        "https://geocoding-api.open-meteo.com/v1/search?name=" +
            java.net.URLEncoder.encode(city.trim(), "UTF-8") + "&count=1&language=en&format=json"

    /** Current temperature + condition code for a coordinate. */
    fun forecastUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code&timezone=auto"

    /** WMO weather interpretation codes (Open-Meteo's current-variable set). */
    fun label(code: Int): String = when (code) {
        0 -> "Clear"
        1, 2, 3 -> "Partly cloudy"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75 -> "Snow"
        77 -> "Snow grains"
        80, 81, 82 -> "Showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "—"
    }
}
