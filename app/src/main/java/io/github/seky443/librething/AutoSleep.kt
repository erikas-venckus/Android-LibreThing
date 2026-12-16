package io.github.seky443.librething

import io.github.seky443.librething.data.AppPreferences
import io.github.seky443.librething.service.SpotifyConnectServiceState
import io.github.seky443.librething.service.model.ConnectionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The settings auto sleep, and whatever it blanks the screen with, depend on. */
internal data class AutoSleepSettings(
    val enabled: Boolean,
    val delaySeconds: Int,
    val napModeEnabled: Boolean,
    val singleTapWakeEnabled: Boolean,
    val gestureControlsEnabled: Boolean,
    val gestureHapticIntensity: Float,
)

private fun AppPreferences.autoSleepSettings() = AutoSleepSettings(
    autoSleepOnIdleEnabled,
    autoSleepIdleDelaySeconds,
    autoSleepNapModeEnabled,
    fakeSleepSingleTapWakeEnabled,
    gestureControlsEnabled,
    gestureHapticIntensity,
)

/**
 * "Auto sleep when idle", for whatever can blank its screen: the app (a black cover) and the
 * screensaver. Watches actual playback state until cancelled, in one of two modes:
 * - Normal (nap mode off): stays awake continuously the whole time something's playing, sleeping
 *   only once genuinely idle (not Playing) for the delay. Any resume wakes it, and so does pausing
 *   (pressing pause is a deliberate action, never the ambiguous "was this just an automatic
 *   resume" case worth gating).
 * - Nap mode: never exempts Playing from the countdown -- it always re-sleeps after the delay,
 *   even mid-playback, and only wakes again on an actual event (connect, track change, play,
 *   pause).
 *
 * Each of [interactions] (the user touching what's on screen) restarts the countdown.
 */
internal suspend fun runAutoSleep(
    preferences: Flow<AppPreferences>,
    interactions: Flow<Long>,
    isAsleep: () -> Boolean,
    sleep: (AutoSleepSettings) -> Unit,
    wake: () -> Unit,
) {
    // Tracked across collectLatest invocations so each mode can tell a genuinely fresh event from
    // this same signal just getting redelivered by an unrelated re-emission (a touch, a settings
    // change) by comparing against what was last seen.
    var lastNonPlayingState: ConnectionState? = null
    var lastNapState: ConnectionState? = null
    var lastNapTrackUri: String? = null
    val signals = combine(
        preferences.map { it.autoSleepSettings() }.distinctUntilChanged(),
        SpotifyConnectServiceState.connectionState,
        SpotifyConnectServiceState.nowPlaying,
    ) { settings, state, track -> Triple(settings, state, track?.uri) }
    // Interactions aren't part of the signal itself -- they only need to restart the countdown
    // below (collectLatest cancels the pending delay on any new emission), not change what the
    // signal says.
    combine(signals, interactions) { signal, _ -> signal }.collectLatest { (settings, state, trackUri) ->
        if (!settings.enabled) return@collectLatest
        if (settings.napModeEnabled) {
            val isFreshEvent = state != lastNapState || (trackUri != null && trackUri != lastNapTrackUri)
            if (isFreshEvent && isAsleep()) wake()
            lastNapState = state
            lastNapTrackUri = trackUri
        } else {
            if (state == ConnectionState.Playing) {
                if (isAsleep()) wake()
                return@collectLatest
            }
            if (state == ConnectionState.Paused && lastNonPlayingState != ConnectionState.Paused && isAsleep()) wake()
            lastNonPlayingState = state
        }
        delay(settings.delaySeconds * 1000L)
        if (!isAsleep()) sleep(settings)
    }
}
