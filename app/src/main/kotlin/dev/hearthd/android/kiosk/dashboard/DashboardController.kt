package dev.hearthd.android.kiosk.dashboard

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

enum class DashboardStatus { IDLE, LOADING, LIVE, ERROR }

/**
 * What the kiosk needs to draw the dashboard, plus enough status for the Display
 * settings pane. On error the last-good [template]/[state] are kept so the screen
 * stays populated (stale) rather than blanking.
 */
data class DashboardUiState(
    val status: DashboardStatus = DashboardStatus.IDLE,
    val templateHash: String? = null,
    val template: Template? = null,
    val state: JSONObject = JSONObject(),
    val lastUpdatedEpochMs: Long? = null,
    val message: String? = null,
)

/**
 * Polls `/state`, and fetches a template body by hash only when the hash changes
 * — one template is held at a time (the current one). hearthd holds each poll
 * until there is something new, so the next follows at once. Progress is exposed
 * as a [StateFlow].
 *
 * Content addressing gives integrity for free: the fetched template body is
 * verified against the requested sha256 before it's parsed.
 *
 * This is the kiosk's only reader of `/state`. The template body carries both
 * the widget tree and the `settings` blob the device is configured from, so a
 * second poller for the settings would be fetching bytes this one already has,
 * on a lifetime of its own — [onTemplate] hands the verified body to that
 * consumer instead. Hash-gating the body fetch is safe for it too: the document
 * is content-addressed, so an unchanged hash means unchanged settings.
 */
class DashboardController(
    private val onTemplate: suspend (json: String) -> Unit = {},
) {
    private val templates = TemplateClient()
    private val refreshes = Channel<Unit>(Channel.CONFLATED)

    private val _state = MutableStateFlow(DashboardUiState())
    val state: StateFlow<DashboardUiState> = _state.asStateFlow()

    // Grows on consecutive failures, resets on success. Drives the caller's wait
    // when a poll throws, so a dead server is retried gently, not hammered.
    private var backoffSeconds = MIN_BACKOFF_SECONDS

    // Identifies the state on show, for hearthd to hold a poll until it differs.
    // Null asks for an answer straight away.
    private var etag: String? = null

    // The verified body behind the held template, kept so a consumer can be
    // handed it on every poll rather than only when the hash moves. Tracked
    // separately from the published state, which a template that can't be drawn
    // leaves untouched.
    private var templateJson: String? = null
    private var lastHash: String? = null

    /** Poll [stateUrl] until cancelled, starting again whenever [refreshNow] is called. */
    suspend fun run(stateUrl: String) {
        refreshes.receiveAsFlow().onStart { emit(Unit) }.collectLatest {
            etag = null
            while (true) {
                delay(poll(stateUrl) * 1_000L)
            }
        }
    }

    /**
     * Run one poll cycle against [stateUrl]. Returns the number of seconds to
     * wait before the next call: on success none if the server holds requests
     * and otherwise its clamped `refresh_interval`, or a growing backoff on
     * failure.
     */
    private suspend fun poll(stateUrl: String): Int {
        if (_state.value.template == null) {
            _state.update { it.copy(status = DashboardStatus.LOADING) }
        }
        return try {
            val response = templates.fetchState(stateUrl, etag)
            if (response == null) {
                _state.update { it.copy(lastUpdatedEpochMs = System.currentTimeMillis()) }
                return 0
            }
            // Reuse the held body while its hash is unchanged; otherwise fetch
            // and verify the new one and swap the single slot.
            val json = templateJson.takeIf { it != null && response.templateHash == lastHash }
                ?: templates.fetchTemplateJson(stateUrl, response.templateHash)
            templateJson = json
            lastHash = response.templateHash
            val interval = response.refreshIntervalSeconds
                .coerceIn(MIN_REFRESH_SECONDS, MAX_REFRESH_SECONDS)
            // Settings come from the verified body alone, so a template the
            // dashboard can't draw still applies them.
            onTemplate(json)
            val current = _state.value
            val template =
                if (response.templateHash == current.templateHash && current.template != null) {
                    current.template
                } else {
                    Template.fromJson(json)
                }
            _state.update {
                it.copy(
                    status = DashboardStatus.LIVE,
                    templateHash = response.templateHash,
                    template = template,
                    state = response.state,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    message = null,
                )
            }
            backoffSeconds = MIN_BACKOFF_SECONDS
            etag = response.etag
            if (etag == null) interval else 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            etag = null
            _state.update { it.copy(status = DashboardStatus.ERROR, message = e.message) }
            val wait = backoffSeconds
            backoffSeconds = (backoffSeconds * 2).coerceAtMost(MAX_BACKOFF_SECONDS)
            wait
        }
    }

    /** Drop the current template and state, e.g. when a different kiosk is chosen. */
    fun clear() {
        backoffSeconds = MIN_BACKOFF_SECONDS
        templateJson = null
        lastHash = null
        _state.value = DashboardUiState()
    }

    /** Ask for the state again now, giving up on any poll that is waiting. */
    fun refreshNow() {
        refreshes.trySend(Unit)
    }

    companion object {
        // Honour the server's cadence, but never poll absurdly fast or effectively never.
        private const val MIN_REFRESH_SECONDS = 2
        private const val MAX_REFRESH_SECONDS = 3600
        private const val MIN_BACKOFF_SECONDS = 5
        private const val MAX_BACKOFF_SECONDS = 60
    }
}
