package dev.hearthd.android.kiosk.settings

/**
 * Voice-assistant preferences. Off by default. hearthd transcribes each request
 * (see [HearthdSettings] for where it is); these say where the Home Assistant
 * that answers it is, and which of its pipelines to run. Auth uses HA's
 * trusted_networks provider, so there's no token to store here.
 */
data class VoiceSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    /** HA pipeline id; blank runs HA's preferred pipeline. */
    val pipelineId: String = "",
) {
    val configured: Boolean get() = baseUrl.isNotBlank()
}
