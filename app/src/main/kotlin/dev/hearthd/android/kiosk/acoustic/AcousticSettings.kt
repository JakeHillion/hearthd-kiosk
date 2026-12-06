package dev.hearthd.android.kiosk.acoustic

enum class ChirpBand { AUDIBLE, NEAR_ULTRASOUND }

data class AcousticSettings(
    val enabled: Boolean = false,
    val band: ChirpBand = ChirpBand.NEAR_ULTRASOUND,
    val volumePercent: Int = 35,
)
