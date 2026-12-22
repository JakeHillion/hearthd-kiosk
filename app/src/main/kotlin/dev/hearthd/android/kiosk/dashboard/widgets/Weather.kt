package dev.hearthd.android.kiosk.dashboard.widgets

import dev.hearthd.android.kiosk.dashboard.Binding
import dev.hearthd.android.kiosk.dashboard.clusters
import dev.hearthd.android.kiosk.dashboard.number
import dev.hearthd.android.kiosk.dashboard.resolveObject
import org.json.JSONObject

/** Current conditions, as the widgets that show them need them. */
internal data class Weather(
    val tempC: Double?,
    /** A hearthd `WeatherCondition`, such as `PartlyCloudy`. */
    val condition: String?,
)

/** Read the conditions from a binding to a hearthd weather node. */
internal fun Binding.resolveWeather(state: JSONObject): Weather {
    val clusters = resolveObject(state)?.clusters(1)
    return Weather(
        tempC = clusters?.optJSONObject("TemperatureMeasurement")
            ?.number("measured_value")?.let { it / 100 },
        condition = clusters?.optJSONObject("WeatherCondition")?.opt("condition") as? String,
    )
}

/** Placeholder icon: map a condition to an emoji until real icons land. */
internal fun conditionGlyph(condition: String?): String = when (condition) {
    "ClearSky", "ClearNight" -> "☀️"
    "PartlyCloudy" -> "⛅"
    "Cloudy" -> "☁️"
    "Rainy", "Pouring" -> "🌧️"
    "Snowy", "SnowyRainy" -> "❄️"
    "Fog" -> "🌫️"
    "LightningRainy" -> "⛈️"
    else -> "🌡️"
}
