package dev.hearthd.android.kiosk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hearthd.android.kiosk.acoustic.*
import dev.hearthd.android.kiosk.settings.SettingsRepository
import dev.hearthd.android.kiosk.wakeword.WakeWordDetector
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun AcousticSettingsPane(repo: SettingsRepository, detector: WakeWordDetector) {
    val settings by repo.acoustic.collectAsStateWithLifecycle(AcousticSettings())
    val status by detector.acousticStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun save(next: AcousticSettings) { scope.launch { repo.setAcoustic(next) } }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Align microphone clocks with hearthd")
        Switch(settings.enabled, { save(settings.copy(enabled = it)) })
    }
    if (!settings.enabled) return
    Text("Use the same hearthd URL and chirp band on participating kiosks. Each kiosk can still answer voice requests.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChirpBand.entries.forEach { band ->
            FilterChip(settings.band == band, { save(settings.copy(band = band)) },
                label = { Text(if (band == ChirpBand.AUDIBLE) "Audible" else "Near-ultrasonic") })
        }
    }
    var volume by remember(settings.volumePercent) { mutableIntStateOf(settings.volumePercent) }
    Text("Chirp volume  $volume%")
    Slider(volume.toFloat(), { volume = it.roundToInt() }, valueRange = 1f..100f,
        onValueChangeFinished = { save(settings.copy(volumePercent = volume)) })
    if (status.isNotBlank()) Text(status)
}
