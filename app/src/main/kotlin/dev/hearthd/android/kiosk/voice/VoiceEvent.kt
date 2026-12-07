package dev.hearthd.android.kiosk.voice

/** A single voice turn's worth of feedback. The UI renders whatever arrives. */
sealed interface VoiceEvent {
    /** Capturing and streaming speech; show the live waveform. */
    data object Listening : VoiceEvent

    /** The recognised speech so far; each one replaces the last. */
    data class Transcript(val text: String) : VoiceEvent

    /** The speaker has finished and the microphone is no longer being streamed. */
    data object Heard : VoiceEvent

    /**
     * There is nothing for this kiosk to answer: another kiosk has the request,
     * or nobody spoke after the wake word. The popup goes away at once.
     */
    data object Dismissed : VoiceEvent

    /** The request is being processed (intent recognition / conversation agent). */
    data object Thinking : VoiceEvent

    /** The assistant's textual reply. */
    data class Response(val text: String) : VoiceEvent

    /** The reply is being spoken aloud. */
    data object Speaking : VoiceEvent

    /** The turn finished cleanly. */
    data object Done : VoiceEvent

    /** The turn failed; [message] is safe to surface. */
    data class Failed(val message: String) : VoiceEvent
}
