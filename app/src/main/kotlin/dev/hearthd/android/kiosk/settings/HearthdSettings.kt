package dev.hearthd.android.kiosk.settings

/**
 * Where to reach hearthd, and whether to control lights through it. The
 * dashboard's `/state` feeds light *state* into the UI (read path); [enabled]
 * switches on the separate *write* path that sends commands (toggle,
 * brightness): with it false, or no URL, taps on light widgets do nothing.
 * Voice requests go to the same [baseUrl] whatever [enabled] says.
 */
data class HearthdSettings(
    val enabled: Boolean = false,
    /** hearthd base URL, e.g. `https://hearthd.iot.home.jakehillion.me`. */
    val baseUrl: String = "",
) {
    val configured: Boolean get() = baseUrl.isNotBlank()
}
