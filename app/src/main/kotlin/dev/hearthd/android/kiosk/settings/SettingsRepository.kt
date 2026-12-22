package dev.hearthd.android.kiosk.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * Persists the settings made on the device, and the last ones its template gave
 * it, via a Preferences DataStore.
 */
class SettingsRepository(private val context: Context) {
    private object Keys {
        val enabled = booleanPreferencesKey("auto_update_enabled")
        val channel = stringPreferencesKey("channel")
        val interval = intPreferencesKey("interval_minutes")
        val hearthdAddress = stringPreferencesKey("hearthd_address")
        val kiosk = stringPreferencesKey("kiosk")
        val managedCache = stringPreferencesKey("managed_cache")
    }

    /**
     * The settings from the template's last-good `settings` blob, or the built-in
     * defaults when nothing has been fetched or the blob won't parse.
     */
    private val managed: Flow<ManagedConfig> = context.dataStore.data.map { prefs ->
        val cached = prefs[Keys.managedCache] ?: return@map ManagedConfig()
        runCatching { ManagedConfig.fromJson(JSONObject(cached)) }
            .getOrDefault(ManagedConfig())
    }

    val settings: Flow<UpdateSettings> = context.dataStore.data.map { prefs ->
        UpdateSettings(
            enabled = prefs[Keys.enabled] ?: false,
            channel = Channel.fromId(prefs[Keys.channel]),
            intervalMinutes = prefs[Keys.interval] ?: 360,
        )
    }

    val wakeWord: Flow<WakeWordSettings> = managed.map { it.wakeWord }

    suspend fun setEnabled(value: Boolean) = context.dataStore.edit { it[Keys.enabled] = value }

    suspend fun setChannel(channel: Channel) =
        context.dataStore.edit { it[Keys.channel] = channel.id }

    suspend fun setIntervalMinutes(minutes: Int) =
        context.dataStore.edit { it[Keys.interval] = minutes }

    val voice: Flow<VoiceSettings> = managed.map { it.voice }

    val hearthd: Flow<HearthdSettings> = context.dataStore.data.map { prefs ->
        HearthdSettings(
            address = prefs[Keys.hearthdAddress] ?: "",
            kiosk = prefs[Keys.kiosk] ?: "",
        )
    }

    suspend fun setHearthd(settings: HearthdSettings) = context.dataStore.edit {
        it[Keys.hearthdAddress] = settings.address.trim()
        it[Keys.kiosk] = settings.kiosk
    }

    val snapcast: Flow<SnapcastSettings> = managed.map { it.snapcast }

    /** Persist the last-good template `settings` blob (raw JSON). */
    suspend fun setManagedCache(json: String) =
        context.dataStore.edit { it[Keys.managedCache] = json }
}
