package dev.hearthd.android.kiosk.settings

/**
 * How loudly this kiosk plays the sync signal hearthd uses to tell which kiosk
 * is closest to the speaker.
 */
data class SyncSignalSettings(
    /** Relative to the device's full output, in decibels. */
    val levelDb: Int = DEFAULT_LEVEL_DB,
) {
    companion object {
        const val DEFAULT_LEVEL_DB = -40
        val LEVEL_RANGE = -80..0
    }
}
