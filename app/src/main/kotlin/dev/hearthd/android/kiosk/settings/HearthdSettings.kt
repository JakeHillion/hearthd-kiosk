package dev.hearthd.android.kiosk.settings

/**
 * The hearthd this device belongs to, and which of its kiosks the device is.
 * Everything else, the dashboard and the other settings alike, comes from there.
 */
data class HearthdSettings(
    /** As typed: a host name, or a whole URL. */
    val address: String = "",
    val kiosk: String = "",
) {
    val configured: Boolean get() = address.isNotBlank() && kiosk.isNotBlank()

    val baseUrl: String get() = baseUrlOf(address)

    /** The kiosk's `/state` endpoint; the template endpoint is derived from it. */
    val stateUrl: String get() = "$baseUrl/v1/kiosks/$kiosk/state"

    companion object {
        /** The base URL for a typed [address], over HTTPS unless it says otherwise. */
        fun baseUrlOf(address: String): String {
            val trimmed = address.trim().trimEnd('/')
            return if ("://" in trimmed) trimmed else "https://$trimmed"
        }
    }
}
