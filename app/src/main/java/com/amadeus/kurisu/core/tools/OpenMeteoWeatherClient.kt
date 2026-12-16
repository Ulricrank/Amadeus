package com.amadeus.kurisu.core.tools

import android.net.Uri
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.llm.AiEngineMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Free, zero-API-key, zero-GPS Open-Meteo geocoding & daily forecast client.
 * - Resolves a user-configured city name once to lat/lon via Open-Meteo Geocoding API.
 * - Respects [AiEngineMode]: automatically skips network calls in `LOCAL_GGUF` offline mode.
 */
@Singleton
class OpenMeteoWeatherClient @Inject constructor(
    private val audioSettingsRepository: AudioSettingsRepository
) {
    internal var httpGet: (String) -> String = { urlString ->
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                throw IllegalStateException("Open-Meteo HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    data class GeocodedCity(
        val displayName: String,
        val latitude: Double,
        val longitude: Double
    )

    data class WeatherReport(
        val cityName: String,
        val currentTempC: Double,
        val minTempC: Double,
        val maxTempC: Double,
        val rainProbabilityPct: Int,
        val wmoCode: Int,
        val descriptionIt: String,
        val umbrellaRecommended: Boolean
    ) {
        fun formattedItalian(): String {
            val umbrellaHint = if (umbrellaRecommended) {
                "ombrello consigliato"
            } else {
                "ombrello non necessario"
            }
            return "$cityName: ${currentTempC.roundToInt()}°C " +
                "(min ${minTempC.roundToInt()}° / max ${maxTempC.roundToInt()}°), " +
                "$descriptionIt, prob. pioggia ${rainProbabilityPct}% — $umbrellaHint."
        }
    }

    sealed class LookupResult {
        data class Success(val report: WeatherReport) : LookupResult()
        data class SkippedOffline(val reason: String) : LookupResult()
        data class NotConfigured(val reason: String) : LookupResult()
        data class Error(val reason: String) : LookupResult()
    }

    suspend fun geocodeAndSaveCity(rawCity: String): Result<GeocodedCity> = withContext(Dispatchers.IO) {
        val clean = rawCity.trim()
        if (clean.isEmpty()) {
            audioSettingsRepository.setWeatherLocation("", null, null)
            return@withContext Result.failure(IllegalArgumentException("Inserisci il nome di una città."))
        }
        return@withContext runCatching {
            val url = "https://geocoding-api.open-meteo.com/v1/search?name=${Uri.encode(clean)}&count=1&language=it&format=json"
            val json = httpGet(url)
            val geocoded = parseGeocodingResponse(json)
                ?: throw IllegalStateException("Località '$clean' non trovata su Open-Meteo.")
            audioSettingsRepository.setWeatherLocation(
                city = geocoded.displayName,
                latitude = geocoded.latitude,
                longitude = geocoded.longitude
            )
            geocoded
        }
    }

    suspend fun fetchForecast(
        requestedCity: String = "",
        mode: AiEngineMode = AiEngineMode.CLOUD_API,
        settingsOverride: AudioSettingsState? = null
    ): LookupResult = withContext(Dispatchers.IO) {
        if (mode == AiEngineMode.LOCAL_GGUF) {
            return@withContext LookupResult.SkippedOffline(
                "Meteo saltato in modalità Offline (LOCAL_GGUF)."
            )
        }

        val settings = settingsOverride ?: audioSettingsRepository.getSnapshot()
        val queryCity = requestedCity.trim().ifBlank { settings.weatherCity.trim() }
        if (queryCity.isEmpty()) {
            return@withContext LookupResult.NotConfigured(
                "Nessuna città configurata per il meteo nelle Impostazioni."
            )
        }

        return@withContext try {
            val (displayName, lat, lon) = if (
                requestedCity.isBlank() &&
                settings.weatherLatitude != null &&
                settings.weatherLongitude != null
            ) {
                Triple(queryCity, settings.weatherLatitude, settings.weatherLongitude)
            } else if (
                queryCity.equals(settings.weatherCity.trim(), ignoreCase = true) &&
                settings.weatherLatitude != null &&
                settings.weatherLongitude != null
            ) {
                Triple(settings.weatherCity.trim(), settings.weatherLatitude, settings.weatherLongitude)
            } else {
                val url = "https://geocoding-api.open-meteo.com/v1/search?name=${Uri.encode(queryCity)}&count=1&language=it&format=json"
                val geo = parseGeocodingResponse(httpGet(url))
                    ?: return@withContext LookupResult.Error("Città '$queryCity' non trovata su Open-Meteo.")
                if (requestedCity.isBlank() || settings.weatherCity.isBlank()) {
                    audioSettingsRepository.setWeatherLocation(geo.displayName, geo.latitude, geo.longitude)
                }
                Triple(geo.displayName, geo.latitude, geo.longitude)
            }

            val forecastUrl = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.5f&longitude=%.5f&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=1",
                lat,
                lon
            )
            val report = parseForecastResponse(displayName, httpGet(forecastUrl))
            LookupResult.Success(report)
        } catch (e: Exception) {
            LookupResult.Error("Meteo non raggiungibile: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TIMEOUT_MS = 5_000
        const val UMBRELLA_RAIN_PROB_THRESHOLD = 45

        private val RAIN_OR_STORM_CODES = setOf(
            51, 53, 55, 56, 57, // Drizzle / freezing drizzle
            61, 63, 65, 66, 67, // Rain / freezing rain
            71, 73, 75, 77,     // Snow
            80, 81, 82, 85, 86, // Rain/snow showers
            95, 96, 99          // Thunderstorm
        )

        fun parseGeocodingResponse(rawJson: String): GeocodedCity? {
            if (rawJson.isBlank()) return null
            val root = JSONObject(rawJson)
            val results = root.optJSONArray("results") ?: return null
            if (results.length() == 0) return null
            val first = results.optJSONObject(0) ?: return null
            val name = first.optString("name").trim()
            if (name.isEmpty() || !first.has("latitude") || !first.has("longitude")) return null
            val country = first.optString("country_code").trim()
            val display = if (country.isNotEmpty()) "$name ($country)" else name
            return GeocodedCity(
                displayName = display,
                latitude = first.getDouble("latitude"),
                longitude = first.getDouble("longitude")
            )
        }

        fun parseForecastResponse(cityName: String, rawJson: String): WeatherReport {
            val root = JSONObject(rawJson)
            val current = root.optJSONObject("current")
            val daily = root.optJSONObject("daily")

            val currentTemp = current?.optDouble("temperature_2m", 0.0) ?: 0.0
            val currentCode = current?.optInt("weather_code", 0) ?: 0

            val dailyCodes = daily?.optJSONArray("weather_code")
            val maxArr = daily?.optJSONArray("temperature_2m_max")
            val minArr = daily?.optJSONArray("temperature_2m_min")
            val rainArr = daily?.optJSONArray("precipitation_probability_max")

            val dailyCode = if (dailyCodes != null && dailyCodes.length() > 0) dailyCodes.optInt(0, currentCode) else currentCode
            val effectiveCode = if (dailyCode in RAIN_OR_STORM_CODES) dailyCode else currentCode
            val maxTemp = if (maxArr != null && maxArr.length() > 0) maxArr.optDouble(0, currentTemp) else currentTemp
            val minTemp = if (minArr != null && minArr.length() > 0) minArr.optDouble(0, currentTemp) else currentTemp
            val rainProb = if (rainArr != null && rainArr.length() > 0) rainArr.optInt(0, 0).coerceIn(0, 100) else 0

            val umbrella = rainProb >= UMBRELLA_RAIN_PROB_THRESHOLD ||
                currentCode in RAIN_OR_STORM_CODES ||
                dailyCode in RAIN_OR_STORM_CODES

            return WeatherReport(
                cityName = cityName,
                currentTempC = currentTemp,
                minTempC = minTemp,
                maxTempC = maxTemp,
                rainProbabilityPct = rainProb,
                wmoCode = effectiveCode,
                descriptionIt = describeWmoCode(effectiveCode),
                umbrellaRecommended = umbrella
            )
        }

        fun describeWmoCode(code: Int): String = when (code) {
            0 -> "Cielo sereno"
            1, 2 -> "Parzialmente nuvoloso"
            3 -> "Coperto"
            45, 48 -> "Nebbia"
            51, 53, 55 -> "Pioviggine"
            56, 57 -> "Pioviggine gelata"
            61, 63, 65 -> "Pioggia"
            66, 67 -> "Pioggia gelata"
            71, 73, 75, 77 -> "Neve"
            80, 81, 82 -> "Rovesci di pioggia"
            85, 86 -> "Rovesci di neve"
            95, 96, 99 -> "Temporale"
            else -> "Variabile"
        }
    }
}
