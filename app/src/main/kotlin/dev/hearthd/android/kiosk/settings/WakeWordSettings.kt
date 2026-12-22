package dev.hearthd.android.kiosk.settings

import dev.hearthd.android.kiosk.wakeword.WakeWordModel

/**
 * Wake-word preferences. Off by default: with [enabled] false
 * the app never opens the microphone, matching the opt-in stance of updates.
 */
data class WakeWordSettings(
    val enabled: Boolean = false,
    val model: WakeWordModel = WakeWordModel.DEFAULT,
    val threshold: Float = WakeWordModel.DEFAULT.defaultThreshold,
)
