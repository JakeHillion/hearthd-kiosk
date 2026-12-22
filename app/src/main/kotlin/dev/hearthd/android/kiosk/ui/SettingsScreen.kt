package dev.hearthd.android.kiosk.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.hearthd.android.kiosk.BuildConfig
import dev.hearthd.android.kiosk.R
import dev.hearthd.android.kiosk.dashboard.DashboardController
import dev.hearthd.android.kiosk.dashboard.DashboardStatus
import dev.hearthd.android.kiosk.dashboard.DashboardUiState
import dev.hearthd.android.kiosk.dashboard.fetchKiosks
import dev.hearthd.android.kiosk.screen.DeviceAdmin
import dev.hearthd.android.kiosk.screen.ScreenPowerController
import dev.hearthd.android.kiosk.screen.ScreenPowerUiState
import dev.hearthd.android.kiosk.settings.Channel
import dev.hearthd.android.kiosk.settings.HearthdSettings
import dev.hearthd.android.kiosk.settings.INTERVAL_STOPS
import dev.hearthd.android.kiosk.settings.SettingsRepository
import dev.hearthd.android.kiosk.settings.SnapcastSettings
import dev.hearthd.android.kiosk.snapcast.NowPlayingStatus
import dev.hearthd.android.kiosk.snapcast.SnapcastController
import dev.hearthd.android.kiosk.snapcast.SnapcastNowPlaying
import dev.hearthd.android.kiosk.snapcast.SnapcastNowPlayingUiState
import dev.hearthd.android.kiosk.snapcast.SnapcastStatus
import dev.hearthd.android.kiosk.snapcast.SnapcastUiState
import dev.hearthd.android.kiosk.snapcast.SnapcastVolumeSync
import dev.hearthd.android.kiosk.snapcast.VolumeSyncStatus
import dev.hearthd.android.kiosk.snapcast.VolumeSyncUiState
import dev.hearthd.android.kiosk.settings.UpdateSettings
import dev.hearthd.android.kiosk.settings.VoiceSettings
import dev.hearthd.android.kiosk.settings.WakeWordSettings
import dev.hearthd.android.kiosk.settings.formatInterval
import dev.hearthd.android.kiosk.update.UpdateController
import dev.hearthd.android.kiosk.update.UpdateStatus
import dev.hearthd.android.kiosk.update.UpdateUiState
import dev.hearthd.android.kiosk.wakeword.WakeWordDetector
import dev.hearthd.android.kiosk.wakeword.WakeWordStatus
import dev.hearthd.android.kiosk.wakeword.WakeWordUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlin.math.roundToInt

/** Sections shown in the settings navigation rail. */
private enum class SettingsSection { HEARTHD, DISPLAY, AUDIO, UPDATES, ASSISTANT, DEVICE_INFO, SENSORS }

/** Root settings screen: a navigation rail with sections. */
@Composable
fun SettingsScreen(
    settingsRepo: SettingsRepository,
    controller: UpdateController,
    wakeWord: WakeWordDetector,
    dashboard: DashboardController,
    snapcast: SnapcastController,
    volumeSync: SnapcastVolumeSync,
    nowPlaying: SnapcastNowPlaying,
    screenPower: ScreenPowerController,
    onRequestMicPermission: () -> Unit,
    onTestVoice: suspend (VoiceSettings) -> String,
    onClose: () -> Unit,
) {
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(initialValue = UpdateSettings())
    val ui by controller.state.collectAsStateWithLifecycle()
    val wakeSettings by settingsRepo.wakeWord.collectAsStateWithLifecycle(initialValue = WakeWordSettings())
    val wakeUi by wakeWord.state.collectAsStateWithLifecycle()
    val voiceSettings by settingsRepo.voice.collectAsStateWithLifecycle(initialValue = VoiceSettings())
    val dashboardUi by dashboard.state.collectAsStateWithLifecycle()
    // Null until loaded: the address field keeps whatever it is first given.
    val hearthdSettings by settingsRepo.hearthd.collectAsStateWithLifecycle(initialValue = null)
    val snapcastSettings by settingsRepo.snapcast.collectAsStateWithLifecycle(initialValue = SnapcastSettings())
    val snapcastUi by snapcast.state.collectAsStateWithLifecycle()
    val volumeSyncUi by volumeSync.state.collectAsStateWithLifecycle()
    // Watching this is itself what brings the metadata link up — it runs for
    // whoever is looking, and while this pane is open that's us.
    val nowPlayingUi by nowPlaying.state.collectAsStateWithLifecycle()
    val screenPowerUi by screenPower.state.collectAsStateWithLifecycle()
    val screenPowerAdmin = screenPower.admin
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableStateOf(SettingsSection.HEARTHD) }

    Row(modifier = Modifier.fillMaxSize()) {
        NavigationRail {
            // Back to the kiosk surface. With the system bars hidden in kiosk
            // mode this is the way out of settings.
            NavigationRailItem(
                selected = false,
                onClick = onClose,
                icon = { Text("←") },
                label = { Text(stringResource(R.string.settings_close)) },
            )
            NavigationRailItem(
                selected = section == SettingsSection.HEARTHD,
                onClick = { section = SettingsSection.HEARTHD },
                icon = { Text("⌂") },
                label = { Text(stringResource(R.string.settings_hearthd)) },
            )
            NavigationRailItem(
                selected = section == SettingsSection.DISPLAY,
                onClick = { section = SettingsSection.DISPLAY },
                icon = { Text("▦") },
                label = { Text(stringResource(R.string.settings_display)) },
            )
            NavigationRailItem(
                selected = section == SettingsSection.AUDIO,
                onClick = { section = SettingsSection.AUDIO },
                icon = { Text("🔊") },
                label = { Text(stringResource(R.string.settings_audio)) },
            )
            NavigationRailItem(
                selected = section == SettingsSection.UPDATES,
                onClick = { section = SettingsSection.UPDATES },
                icon = { Text("↻") },
                label = { Text(stringResource(R.string.settings_updates)) },
            )
            NavigationRailItem(
                selected = section == SettingsSection.ASSISTANT,
                onClick = { section = SettingsSection.ASSISTANT },
                icon = { Text("🎙") },
                label = { Text(stringResource(R.string.settings_assistant)) },
            )
            NavigationRailItem(
                selected = section == SettingsSection.DEVICE_INFO,
                onClick = { section = SettingsSection.DEVICE_INFO },
                icon = { Text("ⓘ") },
                label = { Text(stringResource(R.string.settings_device_info)) },
            )
            // Debug-only: sensor probe. Not user-facing polish — kept for
            // capturing what this hardware exposes (esp. proximity, which we
            // want to drive display-off in an empty room).
            NavigationRailItem(
                selected = section == SettingsSection.SENSORS,
                onClick = { section = SettingsSection.SENSORS },
                icon = { Text("◎") },
                label = { Text("Sensors") },
            )
        }
        when (section) {
            SettingsSection.HEARTHD -> hearthdSettings?.let { loaded ->
                HearthdPane(
                    settings = loaded,
                    ui = dashboardUi,
                    onSettingsChange = { scope.launch { settingsRepo.setHearthd(it) } },
                    onRefreshNow = { scope.launch { dashboard.refreshNow() } },
                )
            }
            SettingsSection.DISPLAY -> DisplayPane(
                screenPower = screenPowerUi,
                admin = screenPowerAdmin,
            )
            SettingsSection.AUDIO -> AudioPane(
                settings = snapcastSettings,
                ui = snapcastUi,
                sync = volumeSyncUi,
                nowPlaying = nowPlayingUi,
            )
            SettingsSection.UPDATES -> UpdatesPane(
                settings = settings,
                ui = ui,
                onEnabledChange = { scope.launch { settingsRepo.setEnabled(it) } },
                onChannelChange = { scope.launch { settingsRepo.setChannel(it) } },
                onIntervalChange = { scope.launch { settingsRepo.setIntervalMinutes(it) } },
                onCheckNow = { scope.launch { controller.check(settings.channel) } },
            )
            SettingsSection.ASSISTANT -> AssistantPane(
                wakeSettings = wakeSettings,
                wakeUi = wakeUi,
                voiceSettings = voiceSettings,
                onRequestPermission = onRequestMicPermission,
                onTest = onTestVoice,
            )
            SettingsSection.DEVICE_INFO -> DeviceInfoPane(
                admin = screenPowerAdmin,
                deviceOwner = ui.deviceOwner,
            )
            SettingsSection.SENSORS -> SensorsPane()
        }
    }
}

/** Shown atop the panes whose settings come from the template. */
@Composable
private fun TemplateNotice() {
    Text(
        stringResource(R.string.settings_from_template),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
    )
    Spacer(Modifier.height(20.dp))
}

@Composable
private fun onOff(on: Boolean): String =
    stringResource(if (on) R.string.settings_on else R.string.settings_off)

/**
 * Which hearthd this device belongs to, and which of its kiosks it is. The two
 * are stored together once a kiosk is picked, so the device is never pointed at
 * one hearthd by the name another gave it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HearthdPane(
    settings: HearthdSettings,
    ui: DashboardUiState,
    onSettingsChange: (HearthdSettings) -> Unit,
    onRefreshNow: () -> Unit,
) {
    var address by rememberSaveable { mutableStateOf(settings.address) }
    // The address being asked for its kiosks: null once the field is edited.
    var asked by rememberSaveable { mutableStateOf(settings.address.ifBlank { null }) }
    var attempt by remember { mutableIntStateOf(0) }
    var kiosks by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(asked, attempt) {
        kiosks = null
        error = null
        val from = asked ?: return@LaunchedEffect
        try {
            kiosks = fetchKiosks(HearthdSettings.baseUrlOf(from))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.toString()
        }
    }
    val connect = {
        if (address.isNotBlank()) {
            asked = address
            attempt++
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text(stringResource(R.string.settings_hearthd), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = address,
            onValueChange = { address = it; asked = null },
            label = { Text(stringResource(R.string.hearthd_address)) },
            placeholder = { Text("hearthd.example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { connect() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedButton(onClick = connect, enabled = address.isNotBlank()) {
                Text(stringResource(R.string.hearthd_connect))
            }
            val found = kiosks
            val failure = error
            when {
                asked == null -> {}
                failure != null -> Text(
                    stringResource(R.string.hearthd_unreachable, failure),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                found == null -> Text(
                    stringResource(R.string.hearthd_connecting),
                    style = MaterialTheme.typography.bodyMedium,
                )
                found.isEmpty() -> Text(
                    stringResource(R.string.hearthd_no_kiosks),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Spacer(Modifier.height(24.dp))

        KioskPicker(
            kiosks = kiosks.orEmpty(),
            selected = settings.kiosk,
            onSelect = { kiosk ->
                asked?.let { onSettingsChange(HearthdSettings(address = it, kiosk = kiosk)) }
            },
        )

        if (settings.configured) {
            Spacer(Modifier.height(24.dp))
            Text(dashboardStatusLine(ui), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onRefreshNow) {
                Text(stringResource(R.string.dashboard_refresh_now))
            }
        }
    }
}

/** A drop-down of [kiosks], which can't be opened until there are some. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KioskPicker(kiosks: List<String>, selected: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val enabled = kiosks.isNotEmpty()
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { expanded = it && enabled },
    ) {
        OutlinedTextField(
            value = selected,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(stringResource(R.string.hearthd_kiosk)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && enabled) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            kiosks.forEach { kiosk ->
                DropdownMenuItem(
                    text = { Text(kiosk) },
                    onClick = {
                        expanded = false
                        onSelect(kiosk)
                    },
                )
            }
        }
    }
}

@Composable
private fun DisplayPane(
    screenPower: ScreenPowerUiState,
    admin: DeviceAdmin,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        SectionHeading(stringResource(R.string.settings_screen_control))
        ScreenControlSettings(ui = screenPower, admin = admin)
    }
}

/**
 * Remote control of the display. A template can only put the panel out once the
 * system has granted device administration — the permission that makes a
 * screen-off legal at all, and one only a person standing at the device can give.
 *
 * The revoke button matters as much as the grant. An active device admin can't
 * be uninstalled, and some devices bury the admin list where it can't easily be
 * found, so the app has to be able to hand the grant back itself.
 */
@Composable
private fun ScreenControlSettings(
    ui: ScreenPowerUiState,
    admin: DeviceAdmin,
) {
    val context = LocalContext.current
    val explanation = stringResource(R.string.screen_control_admin_explanation)
    // isAdminActive is a live system fact, not part of our own state, so it is
    // re-read whenever the operator comes back from the consent dialog.
    var active by remember { mutableStateOf(admin.active) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) active = admin.active
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Text(
        text = when {
            !admin.supported -> stringResource(R.string.screen_control_unsupported)
            !active -> stringResource(R.string.screen_control_admin_inactive)
            !admin.canLock -> stringResource(R.string.screen_control_policy_missing)
            ui.desiredOn == null -> stringResource(R.string.screen_control_idle)
            ui.desiredOn == true -> stringResource(R.string.screen_control_driving_on)
            else -> stringResource(R.string.screen_control_driving_off)
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(16.dp))

    if (active) {
        OutlinedButton(onClick = { admin.revoke(); active = admin.active }) {
            Text(stringResource(R.string.screen_control_revoke))
        }
    } else {
        OutlinedButton(
            enabled = admin.supported,
            onClick = { context.startActivity(admin.activationIntent(explanation)) },
        ) {
            Text(stringResource(R.string.screen_control_grant))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.screen_control_restricted_hint),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun AudioPane(
    settings: SnapcastSettings,
    ui: SnapcastUiState,
    sync: VolumeSyncUiState,
    nowPlaying: SnapcastNowPlayingUiState,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text(stringResource(R.string.settings_audio), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        TemplateNotice()
        InfoRow(stringResource(R.string.snapcast_enable), onOff(settings.enabled))
        InfoRow(stringResource(R.string.snapcast_host), settings.host)
        InfoRow(stringResource(R.string.snapcast_port), settings.port.toString())
        Spacer(Modifier.height(20.dp))

        // Live status of the client subprocess.
        Text(snapcastStatusLine(ui), style = MaterialTheme.typography.bodyMedium)
        ui.lastLine?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(24.dp))

        InfoRow(stringResource(R.string.snapcast_volume_sync), onOff(settings.volumeSync))
        InfoRow(stringResource(R.string.snapcast_control_port), settings.controlPort.toString())
        Spacer(Modifier.height(20.dp))

        // Live status of the volume link: what the server holds, what the device
        // is at, and the last transfer between them — so a change made at either
        // end can be watched landing at the other.
        Text(volumeSyncStatusLine(sync), style = MaterialTheme.typography.bodyMedium)
        sync.lastEvent?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(24.dp))

        // What the server says is playing on this device's stream. It runs
        // whenever something is looking at it.
        Text(stringResource(R.string.snapcast_now_playing), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(nowPlayingStatusLine(nowPlaying), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.snapcast_note),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdatesPane(
    settings: UpdateSettings,
    ui: UpdateUiState,
    onEnabledChange: (Boolean) -> Unit,
    onChannelChange: (Channel) -> Unit,
    onIntervalChange: (Int) -> Unit,
    onCheckNow: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text(stringResource(R.string.settings_updates), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        // Opt-in toggle.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.update_auto), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.update_auto_summary),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = settings.enabled, onCheckedChange = onEnabledChange)
        }
        Spacer(Modifier.height(24.dp))

        // Channel.
        Text(stringResource(R.string.update_channel), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Channel.entries.forEach { channel ->
                FilterChip(
                    selected = settings.channel == channel,
                    onClick = { onChannelChange(channel) },
                    label = { Text(channel.label) },
                )
            }
        }
        Spacer(Modifier.height(24.dp))

        // Interval slider over the discrete stops.
        Text(
            "${stringResource(R.string.update_interval)} ${formatInterval(settings.intervalMinutes)}",
            style = MaterialTheme.typography.titleMedium,
        )
        val index = INTERVAL_STOPS.indexOf(settings.intervalMinutes).coerceAtLeast(0)
        Slider(
            value = index.toFloat(),
            onValueChange = {
                onIntervalChange(INTERVAL_STOPS[it.roundToInt().coerceIn(0, INTERVAL_STOPS.lastIndex)])
            },
            valueRange = 0f..INTERVAL_STOPS.lastIndex.toFloat(),
            steps = (INTERVAL_STOPS.size - 2).coerceAtLeast(0),
        )
        Spacer(Modifier.height(24.dp))

        // Current build + last check + status.
        Text(
            stringResource(R.string.version_label, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(statusLine(ui), style = MaterialTheme.typography.bodySmall)
        if (!ui.deviceOwner) {
            Text(
                "Installs need on-screen confirmation. Set device owner via ADB for silent updates.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(16.dp))

        OutlinedButton(onClick = onCheckNow) {
            Text(stringResource(R.string.update_check_now))
        }
    }
}

/**
 * The Assistant section: one scrolling pane with the wake word on top, then
 * voice, then the Home Assistant that answers voice requests. They're grouped
 * because the wake word is what triggers a voice request.
 */
@Composable
private fun AssistantPane(
    wakeSettings: WakeWordSettings,
    wakeUi: WakeWordUiState,
    voiceSettings: VoiceSettings,
    onRequestPermission: () -> Unit,
    onTest: suspend (VoiceSettings) -> String,
) {
    val scope = rememberCoroutineScope()
    var testStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var testing by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        TemplateNotice()

        // ── Wake word (here to stay) ──────────────────────────────────────
        SectionHeading("🎤  ${stringResource(R.string.settings_wake_word)}")

        InfoRow(stringResource(R.string.wake_enable), onOff(wakeSettings.enabled))
        InfoRow(stringResource(R.string.wake_model), wakeSettings.model.label)
        InfoRow(stringResource(R.string.wake_threshold), "%.2f".format(wakeSettings.threshold))
        Spacer(Modifier.height(24.dp))

        // Permission prompt, shown only when enabled but the mic isn't granted.
        if (wakeUi.status == WakeWordStatus.NO_PERMISSION) {
            Text(
                stringResource(R.string.wake_permission_needed),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRequestPermission) {
                Text(stringResource(R.string.wake_grant_permission))
            }
            Spacer(Modifier.height(24.dp))
        }

        // Live status: what the detector is doing plus the current score.
        Text(wakeStatusLine(wakeUi), style = MaterialTheme.typography.bodyMedium)
        if (wakeUi.status == WakeWordStatus.LISTENING) {
            Text(
                "Score: ${"%.2f".format(wakeUi.lastScore)}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        wakeUi.lastDetectionEpochMs?.let {
            Text(
                "Last detected ${DateUtils.getRelativeTimeSpanString(it)}",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        // ── Voice ─────────────────────────────────────────────────────────
        Spacer(Modifier.height(40.dp))
        SectionHeading("💬  Voice")

        InfoRow("Voice assistant", onOff(voiceSettings.enabled))
        if (voiceSettings.enabled && !wakeSettings.enabled) {
            Spacer(Modifier.height(8.dp))
            Text(
                "The template turns voice on without the wake word that starts a request.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        // ── Home Assistant ────────────────────────────────────────────────
        Spacer(Modifier.height(40.dp))
        SectionHeading("🏠  Home Assistant")
        Text(
            "Acts on each transcribed request and speaks the reply.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(20.dp))

        InfoRow("Home Assistant URL", voiceSettings.baseUrl)
        InfoRow("Pipeline", voiceSettings.pipelineId.ifBlank { "Home Assistant's preferred" })
        Spacer(Modifier.height(20.dp))

        OutlinedButton(
            onClick = {
                scope.launch {
                    testing = true
                    testStatus = null
                    testStatus = onTest(voiceSettings)
                    testing = false
                }
            },
            enabled = !testing && voiceSettings.configured,
        ) {
            Text(if (testing) "Testing…" else "Test connection")
        }
        testStatus?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "Sign-in uses Home Assistant's trusted_networks provider — no token to " +
                "enter; the kiosk is trusted by its network address.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** A body heading that separates the scrolling subsections of a settings pane. */
@Composable
private fun SectionHeading(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun DeviceInfoPane(admin: DeviceAdmin, deviceOwner: Boolean) {
    // The licenses page lives under Device (the "About" section), the way most
    // apps nest their open-source notices. A local flag swaps it in and back.
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    if (showLicenses) {
        LicensesPane(onBack = { showLicenses = false })
        return
    }

    val context = LocalContext.current
    // Screen geometry, straight off the display the app is running on. In the
    // kiosk we're always full-screen, so these pixels are the panel's pixels.
    val metrics = context.resources.displayMetrics
    // Physical dots-per-inch reported by the panel, not the density bucket.
    // x and y are near-identical on real hardware; average and round to one.
    val physicalDpi = ((metrics.xdpi + metrics.ydpi) / 2f).roundToInt()
    val displayValue = stringResource(
        R.string.device_display_value,
        metrics.widthPixels,
        metrics.heightPixels,
        physicalDpi,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text(stringResource(R.string.settings_device_info), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        InfoRow(stringResource(R.string.device_model), "${Build.MANUFACTURER} ${Build.MODEL}")
        InfoRow(stringResource(R.string.device_android), "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        InfoRow(stringResource(R.string.device_display), displayValue)
        InfoRow(
            stringResource(R.string.device_app_version),
            stringResource(R.string.version_label, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
        )
        Spacer(Modifier.height(24.dp))

        // Open-source notices.
        Text(
            stringResource(R.string.licenses_summary),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { showLicenses = true }) {
            Text(stringResource(R.string.settings_licenses))
        }
        Spacer(Modifier.height(24.dp))

        // Escape hatch out of the kiosk into the native Settings app — the only
        // way to reach Developer options and re-enable ADB on a fresh machine.
        Text(
            stringResource(R.string.device_settings_summary),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }) {
            Text(stringResource(R.string.device_open_settings))
        }
        Spacer(Modifier.height(24.dp))

        ResetSettings(admin = admin, deviceOwner = deviceOwner)
    }
}

/**
 * Puts the app back to how it was when first installed. Device administration
 * outlives an app's data, and some devices only grant it over ADB, so it is kept
 * unless asked for.
 */
@Composable
private fun ResetSettings(admin: DeviceAdmin, deviceOwner: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirming by rememberSaveable { mutableStateOf(false) }

    Text(
        stringResource(if (deviceOwner) R.string.reset_device_owner else R.string.reset_summary),
        style = MaterialTheme.typography.bodySmall,
    )
    Spacer(Modifier.height(8.dp))
    // Android refuses to clear a device owner's data.
    OutlinedButton(onClick = { confirming = true }, enabled = !deviceOwner) {
        Text(stringResource(R.string.reset_kiosk))
    }

    if (!confirming) return
    val adminActive = remember { admin.active }
    var revokeAdmin by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(R.string.reset_confirm_title)) },
        text = {
            Column {
                Text(stringResource(R.string.reset_confirm_text))
                if (adminActive) {
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = revokeAdmin, onCheckedChange = { revokeAdmin = it })
                        Text(stringResource(R.string.reset_revoke_admin))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        if (revokeAdmin) {
                            // Revoking finishes in the background, and clearing
                            // the data kills the app.
                            admin.revoke()
                            while (admin.active) delay(50)
                        }
                        context.getSystemService(ActivityManager::class.java).clearApplicationUserData()
                    }
                },
            ) {
                Text(stringResource(R.string.reset_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { confirming = false }) {
                Text(stringResource(R.string.reset_cancel))
            }
        },
    )
}

/**
 * Open-source licenses / attribution — the "third-party software" page every
 * app tucks under About. One block per component, showing its copyright and
 * license; the notices are legal text so they stay verbatim in code, not in
 * translatable resources.
 */
@Composable
private fun LicensesPane(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) {
            Text("←  ${stringResource(R.string.licenses_back)}")
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.settings_licenses), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.licenses_intro), style = MaterialTheme.typography.bodyMedium)

        val resources = LocalContext.current.resources
        THIRD_PARTY_LICENSES.forEach { entry ->
            Spacer(Modifier.height(24.dp))
            Text(entry.name, style = MaterialTheme.typography.titleMedium)
            Text(entry.copyright, style = MaterialTheme.typography.bodySmall)
            Text(
                entry.license,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
            Text(entry.notice, style = MaterialTheme.typography.bodySmall)
            entry.fullTextRes?.let { res ->
                val fullText = remember(res) {
                    resources.openRawResource(res).bufferedReader().use { it.readText() }
                }
                Spacer(Modifier.height(8.dp))
                Text(fullText, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/**
 * Debug sensor probe. Lists every sensor the platform exposes and shows live
 * readings for proximity and ambient light. The proximity listener is the same
 * plumbing we'd use to switch the display off in an empty room — this pane is
 * where we confirm the sensor exists and see what it actually reports.
 */
@Composable
private fun SensorsPane() {
    val context = LocalContext.current
    val sm = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val all = remember { sm.getSensorList(Sensor.TYPE_ALL) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text("Sensors (debug)", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        Text("Live readings", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        LiveSensorRow(sm, Sensor.TYPE_PROXIMITY, "Proximity")
        LiveSensorRow(sm, Sensor.TYPE_LIGHT, "Ambient light")
        Spacer(Modifier.height(24.dp))

        Text("All sensors (${all.size})", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (all.isEmpty()) {
            Text("No sensors reported by this device.", style = MaterialTheme.typography.bodySmall)
        }
        all.forEach { s ->
            Text(
                "${s.name}\n  type=${s.type} vendor=${s.vendor} max=${s.maximumRange} res=${s.resolution}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}

/**
 * Registers a listener on [type]'s default sensor while composed and renders its
 * latest value. Unregisters on dispose so we don't hold the sensor open once the
 * pane leaves the screen.
 */
@Composable
private fun LiveSensorRow(sm: SensorManager, type: Int, label: String) {
    val sensor = remember(type) { sm.getDefaultSensor(type) }
    var values by remember(type) { mutableStateOf<FloatArray?>(null) }

    DisposableEffect(sensor) {
        if (sensor == null) return@DisposableEffect onDispose { }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                values = event.values.copyOf()
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }

    val text = when {
        sensor == null -> "not present"
        values == null -> "waiting…"
        else -> {
            val v = values!!
            val raw = v.joinToString(", ") { it.toString() }
            // Proximity is typically binary: values[0] < maxRange means "near".
            if (type == Sensor.TYPE_PROXIMITY && v.isNotEmpty()) {
                val near = v[0] < sensor.maximumRange
                "$raw  (${if (near) "NEAR" else "FAR"}, max ${sensor.maximumRange})"
            } else {
                "$raw  (max ${sensor.maximumRange})"
            }
        }
    }
    InfoRow(label, text)
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun statusLine(ui: UpdateUiState): String {
    val status = when (ui.status) {
        UpdateStatus.IDLE -> "Idle"
        UpdateStatus.CHECKING -> "Checking…"
        UpdateStatus.DOWNLOADING -> "Downloading…"
        UpdateStatus.INSTALLING -> "Installing…"
        UpdateStatus.UP_TO_DATE -> "Up to date"
        UpdateStatus.FAILED -> "Failed: ${ui.message ?: "unknown error"}"
    }
    val checked = ui.lastCheckedEpochMs?.let {
        " · checked ${DateUtils.getRelativeTimeSpanString(it)}"
    } ?: ""
    return status + checked
}

private fun dashboardStatusLine(ui: DashboardUiState): String {
    val status = when (ui.status) {
        DashboardStatus.IDLE -> "Idle"
        DashboardStatus.LOADING -> "Loading…"
        DashboardStatus.LIVE -> "Live · every ${ui.refreshIntervalSeconds}s"
        DashboardStatus.ERROR -> "Error: ${ui.message ?: "unknown error"}"
    }
    val updated = ui.lastUpdatedEpochMs?.let {
        " · updated ${DateUtils.getRelativeTimeSpanString(it)}"
    } ?: ""
    return status + updated
}

private fun snapcastStatusLine(ui: SnapcastUiState): String = when (ui.status) {
    SnapcastStatus.DISABLED -> "Disabled"
    SnapcastStatus.STARTING -> "Starting… (${ui.server})"
    SnapcastStatus.RUNNING -> "Playing from ${ui.server}"
    SnapcastStatus.ERROR -> "Error: ${ui.message ?: "unknown error"}"
}

private fun nowPlayingStatusLine(ui: SnapcastNowPlayingUiState): String = when (ui.status) {
    NowPlayingStatus.IDLE -> "Not running"
    NowPlayingStatus.CONNECTING -> "Connecting… (${ui.server})"
    NowPlayingStatus.ERROR -> "Error: ${ui.message ?: "unknown error"}"
    NowPlayingStatus.LIVE -> {
        val stream = ui.streamId?.let { "stream \"$it\"" } ?: "no stream"
        val track = ui.nowPlaying?.let { np ->
            listOfNotNull(np.title, np.artist, np.album).joinToString(" — ")
                .ifBlank { "an untitled track" }
        }
        if (track != null) "Playing on $stream: $track" else "Nothing playing on $stream"
    }
}

private fun volumeSyncStatusLine(ui: VolumeSyncUiState): String = when (ui.status) {
    VolumeSyncStatus.DISABLED -> "Volume sync off"
    VolumeSyncStatus.CONNECTING -> "Connecting to ${ui.server}…" + (ui.message?.let { " ($it)" } ?: "")
    VolumeSyncStatus.SYNCED -> {
        val server = ui.serverPercent?.let { "$it%" + if (ui.serverMuted) " (muted)" else "" } ?: "unknown"
        "Synced with ${ui.server} · server $server · device ${ui.deviceIndex}/${ui.deviceMax}"
    }
    VolumeSyncStatus.ERROR -> "Volume sync error: ${ui.message ?: "unknown error"}"
}

private fun wakeStatusLine(ui: WakeWordUiState): String = when (ui.status) {
    WakeWordStatus.DISABLED -> "Disabled"
    WakeWordStatus.NO_PERMISSION -> "Microphone permission needed"
    WakeWordStatus.STARTING -> "Starting…"
    WakeWordStatus.LISTENING -> "Listening for \"${ui.model?.label ?: ""}\""
    WakeWordStatus.ERROR -> "Error: ${ui.message ?: "unknown error"}"
}

/** One third-party component shown on the licenses page. */
private data class LicenseEntry(
    val name: String,
    val copyright: String,
    val license: String,
    val notice: String,
    // Raw resource holding the component's full license text, rendered verbatim
    // below the notice. Used for copyleft licenses (GPL) that require a complete
    // copy to travel with the binary, not just a summary.
    val fullTextRes: Int? = null,
)

/**
 * Third-party components bundled into the app. Two are not permissive: the
 * openWakeWord models (CC BY-NC-SA 4.0, used unmodified and non-commercially) and
 * the Snapcast client (GPL-3.0-or-later). The Snapcast binary runs as a separate
 * subprocess and ships with its full license text and Corresponding Source, so
 * the copyleft stays contained to that binary and doesn't reach the app.
 */
private val THIRD_PARTY_LICENSES = listOf(
    LicenseEntry(
        name = "openWakeWord — wake-word models",
        copyright = "© David Scripka and the openWakeWord contributors",
        license = "CC BY-NC-SA 4.0",
        notice = "The bundled melspectrogram, embedding, and wake-word models are " +
            "distributed under the Creative Commons Attribution-NonCommercial-" +
            "ShareAlike 4.0 International license, used unmodified for non-commercial, " +
            "on-device detection. The shared speech-embedding backbone derives from " +
            "Google's speech_embedding model (Apache-2.0). openWakeWord's own source " +
            "code is Apache-2.0; the detection pipeline here is an independent " +
            "reimplementation.\n\n" +
            "License: https://creativecommons.org/licenses/by-nc-sa/4.0/\n" +
            "Project: https://github.com/dscripka/openWakeWord",
    ),
    LicenseEntry(
        name = "ONNX Runtime",
        copyright = "© Microsoft Corporation",
        license = "MIT License",
        notice = "Permission is hereby granted, free of charge, to any person obtaining " +
            "a copy of this software and associated documentation files (the " +
            "\"Software\"), to deal in the Software without restriction, including " +
            "without limitation the rights to use, copy, modify, merge, publish, " +
            "distribute, sublicense, and/or sell copies of the Software, and to permit " +
            "persons to whom the Software is furnished to do so, subject to the " +
            "following conditions:\n\n" +
            "The above copyright notice and this permission notice shall be included in " +
            "all copies or substantial portions of the Software.\n\n" +
            "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR " +
            "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, " +
            "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE " +
            "AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER " +
            "LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING " +
            "FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER " +
            "DEALINGS IN THE SOFTWARE.",
    ),
    LicenseEntry(
        name = "Snapcast (snapclient)",
        copyright = "© 2014–2025 Johannes Pohl and the Snapcast contributors",
        license = "GPL-3.0-or-later",
        notice = "The Snapcast client is bundled as a native binary and run as a " +
            "separate subprocess for multi-room audio. It is free software: you may " +
            "redistribute it and/or modify it under the terms of the GNU General " +
            "Public License, version 3, or (at your option) any later version, with " +
            "NO WARRANTY.\n\n" +
            "It is cross-built unmodified from the upstream source pinned in this " +
            "app's Nix build (see snapclient-android.nix and flake.nix); that pinned " +
            "source together with those build scripts is its Corresponding Source, " +
            "and this app's build is publicly reproducible from it.\n\n" +
            "Upstream project: https://github.com/snapcast/snapcast\n\n" +
            "The complete license text follows.",
        fullTextRes = R.raw.gpl_3_0,
    ),
    LicenseEntry(
        name = "Snapcast client — bundled libraries",
        copyright = "© the Xiph.Org Foundation, Google LLC, the libsoxr authors, " +
            "and the Boost authors",
        license = "BSD-3-Clause · Apache-2.0 · LGPL-2.1-or-later · BSL-1.0",
        notice = "The snapclient binary statically links several open-source " +
            "libraries:\n\n" +
            "• FLAC, libogg, libvorbis, and Opus — BSD-3-Clause " +
            "(© the Xiph.Org Foundation)\n" +
            "• oboe — Apache License 2.0 (© Google LLC)\n" +
            "• libsoxr (SoX Resampler) — LGPL-2.1-or-later\n" +
            "• Boost (Asio, header-only) — Boost Software License 1.0\n\n" +
            "Each library's own source and license travels in the reproducible " +
            "Corresponding Source described above. Because that complete source is " +
            "available, the LGPL relink requirement for libsoxr is satisfied even " +
            "though it is statically linked.",
    ),
    LicenseEntry(
        name = "Jetpack Compose & AndroidX",
        copyright = "© The Android Open Source Project",
        license = "Apache License 2.0",
        notice = "Licensed under the Apache License, Version 2.0.\n" +
            "License: https://www.apache.org/licenses/LICENSE-2.0",
    ),
    LicenseEntry(
        name = "Kotlin & kotlinx.coroutines",
        copyright = "© JetBrains s.r.o. and the Kotlin contributors",
        license = "Apache License 2.0",
        notice = "Licensed under the Apache License, Version 2.0.\n" +
            "License: https://www.apache.org/licenses/LICENSE-2.0",
    ),
)
