package dev.hearthd.android.kiosk.settings

/**
 * Dashboard (kiosk UI) preferences. The app makes no dashboard requests until a
 * `/state` URL is set. With [enabled] false it still reads its settings from the
 * template, but shows the plain fallback surface.
 */
data class DashboardSettings(
    val enabled: Boolean = false,
    /** The `/state` endpoint; the template endpoint is derived from it. */
    val stateUrl: String = "",
) {
    val configured: Boolean get() = stateUrl.isNotBlank()
}
