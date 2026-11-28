package com.neilturner.aerialviews.services.weather

import com.neilturner.aerialviews.R
import timber.log.Timber

/**
 * Helper class for mapping OpenWeather condition codes to drawable resources
 * OpenWeather condition codes reference: https://openweathermap.org/weather-conditions
 */
object WeatherIcons {
    // Weather condition code groups (first digit of the code)
    private const val GROUP_THUNDERSTORM = 2 // 200-299
    private const val GROUP_DRIZZLE = 3 // 300-399
    private const val GROUP_RAIN = 5 // 500-599
    private const val GROUP_SNOW = 6 // 600-699
    private const val GROUP_ATMOSPHERE = 7 // 700-799
    private const val GROUP_CLEAR = 800 // 800
    private const val GROUP_CLOUDS = 8 // 801-899

    // Time of day indicators from OpenWeather icon codes
    private const val ICON_DAY = 'd'
    private const val ICON_NIGHT = 'n'

    /**
     * Maps OpenWeather condition codes to appropriate drawable resources
     *
     * @param conditionCode The weather condition code from OpenWeather API
     * @param conditionType The main weather type (e.g., "Rain", "Snow", "Clear")
     * @param iconCode The icon code from OpenWeather (e.g., "01d", "02n")
     * @return The resource ID for the appropriate weather icon
     */
    fun getWeatherIcon(
        conditionCode: Int,
        conditionType: String,
        iconCode: String,
    ): Int {
        Timber.d("Weather condition: code=$conditionCode, type=$conditionType, icon=$iconCode")

        // Default fallback icon
        var iconResource = R.drawable.weather_clear
        val isNight = iconCode.lastOrNull() == ICON_NIGHT

        // [frame-patch] Use Google Weather icons with finer day/night and intensity states
        return googleWeatherIcon(conditionCode, isNight)

        // Map the condition code to the appropriate icon
        when {
            // Thunderstorm group (200-299)
            conditionCode / 100 == GROUP_THUNDERSTORM -> {
                iconResource =
                    if (isNight) {
                        R.drawable.weather_thunder
                    } else {
                        R.drawable.weather_thunder
                    }
            }

            // Drizzle group (300-399)
            conditionCode / 100 == GROUP_DRIZZLE -> {
                iconResource =
                    if (isNight) {
                        R.drawable.weather_rain_heavy
                    } else {
                        R.drawable.weather_rain_heavy
                    }
            }

            // Rain group (500-599)
            conditionCode / 100 == GROUP_RAIN -> {
                // Handle different types of rain
                iconResource =
                    when (conditionCode) {
                        in 500..501 -> { // Light
                            if (isNight) R.drawable.weather_rain_light else R.drawable.weather_rain_light
                        }

                        in 502..504 -> { // Heavy rain
                            if (isNight) R.drawable.weather_rain_heavy else R.drawable.weather_rain_heavy
                        }

                        511 -> { // Freezing rain
                            if (isNight) R.drawable.weather_rain_heavy else R.drawable.weather_rain_heavy
                        }

                        521 -> { // Shower rain
                            if (isNight) R.drawable.weather_rain_light else R.drawable.weather_rain_light
                        }

                        else -> { // Shower heavy, etc
                            if (isNight) R.drawable.weather_rain_heavy else R.drawable.weather_rain_heavy
                        }
                    }
            }

            // Snow group (600-699)
            conditionCode / 100 == GROUP_SNOW -> {
                iconResource =
                    if (isNight) {
                        R.drawable.weather_snow
                    } else {
                        R.drawable.weather_snow
                    }
            }

            // Atmosphere group (700-799): fog, mist, etc.
            conditionCode / 100 == GROUP_ATMOSPHERE -> {
                iconResource =
                    if (isNight) {
                        R.drawable.weather_mist
                    } else {
                        R.drawable.weather_mist
                    }
            }

            // Clear sky (800)
            conditionCode == GROUP_CLEAR -> {
                iconResource =
                    if (isNight) {
                        R.drawable.weather_clear_night
                    } else {
                        R.drawable.weather_clear
                    }
            }

            // Clouds group (801-899)
            conditionCode / 100 == GROUP_CLOUDS -> {
                // Different levels of cloudiness
                iconResource =
                    when (conditionCode) {
                        801 -> { // Few clouds
                            if (isNight) R.drawable.weather_cloudy_light else R.drawable.weather_cloudy_light
                        }

                        802 -> { // Scattered clouds
                            if (isNight) R.drawable.weather_cloudy_light else R.drawable.weather_cloudy_light
                        }

                        else -> { // Broken or overcast clouds
                            if (isNight) R.drawable.weather_cloudy_light else R.drawable.weather_cloudy_light
                        }
                    }
            }
        }

        return iconResource
    }

    /**
     * [frame-patch] OpenWeather condition code -> Google Weather icon (set 4, rendered PNGs).
     * https://openweathermap.org/weather-conditions
     */
    private fun googleWeatherIcon(
        code: Int,
        night: Boolean,
    ): Int {
        fun dn(
            day: Int,
            nightIcon: Int,
        ) = if (night) nightIcon else day
        return when (code) {
            210 -> dn(R.drawable.gw_isolated_scattered_thunderstorms_day, R.drawable.gw_isolated_scattered_thunderstorms_night)
            212, 221 -> R.drawable.gw_strong_thunderstorms
            in 200..299 -> R.drawable.gw_thunderstorms
            in 300..399 -> R.drawable.gw_drizzle
            500 -> dn(R.drawable.gw_scattered_showers_day, R.drawable.gw_scattered_showers_night)
            501, 520, 521 -> R.drawable.gw_showers_rain
            511 -> R.drawable.gw_icy
            in 500..599 -> R.drawable.gw_heavy_rain
            600, 620 -> dn(R.drawable.gw_scattered_snow_showers_day, R.drawable.gw_scattered_snow_showers_night)
            601, 621 -> R.drawable.gw_showers_snow
            602, 622 -> R.drawable.gw_heavy_snow
            611, 612, 613 -> R.drawable.gw_sleet_hail
            615, 616 -> R.drawable.gw_mixed_rain_snow
            in 600..699 -> R.drawable.gw_showers_snow
            771 -> R.drawable.gw_windy
            781 -> R.drawable.gw_tornado
            in 700..799 -> R.drawable.gw_haze_fog_dust_smoke
            800 -> dn(R.drawable.gw_clear_day, R.drawable.gw_clear_night)
            801 -> dn(R.drawable.gw_mostly_clear_day, R.drawable.gw_mostly_clear_night)
            802 -> dn(R.drawable.gw_partly_cloudy_day, R.drawable.gw_partly_cloudy_night)
            803 -> dn(R.drawable.gw_mostly_cloudy_day, R.drawable.gw_mostly_cloudy_night)
            else -> R.drawable.gw_cloudy // 804 overcast
        }
    }
}
