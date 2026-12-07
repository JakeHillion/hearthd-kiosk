package dev.hearthd.android.kiosk.settings

/**
 * The NTP server this device disciplines its own clock against, from user
 * space, so that devices disciplined to the same server agree on the time.
 * Blank leaves the clock undisciplined.
 */
data class ClockSettings(
    val ntpServer: String = "",
) {
    val configured: Boolean get() = ntpServer.isNotBlank()
}
