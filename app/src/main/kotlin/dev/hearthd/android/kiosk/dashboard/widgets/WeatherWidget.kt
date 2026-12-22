package dev.hearthd.android.kiosk.dashboard.widgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import dev.hearthd.android.kiosk.dashboard.Binding
import dev.hearthd.android.kiosk.dashboard.Widget
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Current-conditions weather. Almost everything is app-controlled: the template
 * only supplies [source], a slot bound to a hearthd weather node. The widget owns
 * how that's drawn. The icon is a placeholder glyph for now — visual polish comes later.
 */
data class WeatherWidget(
    val source: Binding,
) : Widget {
    @Composable
    override fun Render(state: JSONObject, modifier: Modifier) {
        val (tempC, condition) = source.resolveWeather(state)

        Column(
            modifier = modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = conditionGlyph(condition),
                style = MaterialTheme.typography.displayLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                text = tempC?.let { "${it.roundToInt()}°" } ?: "—",
                style = MaterialTheme.typography.displayMedium,
                textAlign = TextAlign.Center,
            )
            if (condition != null) {
                Text(
                    text = condition.replace(WORD_START, " ").lowercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    companion object {
        fun parse(obj: JSONObject) = WeatherWidget(
            source = Binding.of(obj.opt("source")),
        )
    }
}

/** Where a word after the first begins in a name like `PartlyCloudy`. */
private val WORD_START = Regex("(?<=.)(?=[A-Z])")
