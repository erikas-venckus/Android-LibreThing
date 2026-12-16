package io.github.seky443.librething.service

import io.github.seky443.librething.service.model.BrowseItem
import io.github.seky443.librething.service.model.BrowseKind
import io.github.seky443.librething.service.model.ConnectDevices
import io.github.seky443.librething.service.model.ConnectionState
import io.github.seky443.librething.service.model.PlayQueue
import io.github.seky443.librething.service.model.SearchOutcome
import io.github.seky443.librething.service.model.DeviceAuthPrompt
import io.github.seky443.librething.service.model.LogEntry
import io.github.seky443.librething.service.model.LogLevel
import io.github.seky443.librething.service.model.TrackInfo
import io.github.seky443.librething.ui.dashboard.takeOverTargetId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide, service-owned state that the UI observes and issues playback commands
 * through. [SpotifyConnectService] is the sole writer; everything else (ViewModels) only
 * reads the flows and calls the control functions, which are no-ops while the service
 * isn't running. This single-process singleton is simpler than binding to the service for
 * an app with exactly one UI process and one service.
 */
object SpotifyConnectServiceState {
    private const val MAX_LOG_LINES = 1000

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _nowPlaying = MutableStateFlow<TrackInfo?>(null)
    val nowPlaying: StateFlow<TrackInfo?> = _nowPlaying.asStateFlow()

    // The daemon's step count is always the one this app writes into its config; the daemon clamps
    // volume writes to it, so a larger placeholder max here would pin Spotify to 100%.
    private val _volume = MutableStateFlow(0 to GoLibrespotConfigWriter.VOLUME_STEPS)
    val volume: StateFlow<Pair<Int, Int>> = _volume.asStateFlow()

    /**
     * A hardware/Bluetooth volume-key press's immediate effect on `STREAM_MUSIC`, as a
     * 0f..1f fraction -- set by [DeviceVolumeBridge] the instant the key press's broadcast
     * arrives, well before its debounced push to the daemon (and that push's own network
     * round trip) completes. The UI prefers this over [volume] whenever it's non-null, so a
     * key press feels instant instead of waiting on the daemon to confirm; null once the
     * daemon's own reported [volume] has caught up (or after a timeout), reverting display to
     * the normal (animated) daemon-driven value -- see [DeviceVolumeBridge].
     */
    private val _localDeviceVolumeFraction = MutableStateFlow<Float?>(null)
    val localDeviceVolumeFraction: StateFlow<Float?> = _localDeviceVolumeFraction.asStateFlow()

    internal fun setLocalDeviceVolumeFraction(fraction: Float?) {
        _localDeviceVolumeFraction.value = fraction
    }

    private val _queue = MutableStateFlow<PlayQueue?>(null)

    /** The play order, kept current only while something is watching it (see [queueObserved]);
     * null until first fetched, and again whenever the daemon goes away. */
    val queue: StateFlow<PlayQueue?> = _queue.asStateFlow()

    /** True while the queue sheet is open: the daemon raises a `queue` event on every change to
     * the play order, and re-fetching it when nobody's looking would be wasted work. */
    @Volatile internal var queueObserved = false

    internal fun setQueue(queue: PlayQueue?) {
        _queue.value = queue
    }

    private val _connectDevices = MutableStateFlow<ConnectDevices?>(null)

    /** The account's Connect cluster as last reported by the daemon, null while unknown. */
    val connectDevices: StateFlow<ConnectDevices?> = _connectDevices.asStateFlow()

    internal fun setConnectDevices(devices: ConnectDevices?) {
        _connectDevices.value = devices
    }

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    /** Non-null while a "device_auth" login is waiting on the user to approve elsewhere -- see
     * [DeviceAuthPrompt]. Cleared once the daemon reports real status (login succeeded), on a
     * daemon exit/restart (a fresh attempt gets a fresh code), and when the service stops. */
    private val _deviceAuthPrompt = MutableStateFlow<DeviceAuthPrompt?>(null)
    val deviceAuthPrompt: StateFlow<DeviceAuthPrompt?> = _deviceAuthPrompt.asStateFlow()

    internal fun setDeviceAuthPrompt(prompt: DeviceAuthPrompt?) {
        _deviceAuthPrompt.value = prompt
    }

    private val _controllerOnly = MutableStateFlow(false)

    /** The running (or starting) server is only a controller: hidden from other apps' device
     * lists and without a visible notification, started for the screensaver. */
    val controllerOnly: StateFlow<Boolean> = _controllerOnly.asStateFlow()

    internal fun setControllerOnly(value: Boolean) {
        _controllerOnly.value = value
    }

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    @Volatile private var controls: PlaybackControls? = null

    /** Search, the queue and other devices need go-librespot; null while Soloist is playing. */
    private val apiClient get() = controls as? GoLibrespotApiClient

    internal fun attach(client: PlaybackControls?) {
        controls = client
        _isServiceRunning.value = client != null
        if (client == null) {
            _controllerOnly.value = false
            _connectionState.value = ConnectionState.Idle
            _nowPlaying.value = null
            _deviceAuthPrompt.value = null
            _queue.value = null
            _connectDevices.value = null
        }
    }

    internal fun setConnectionState(state: ConnectionState) {
        _connectionState.value = state
    }

    internal fun setNowPlaying(track: TrackInfo?) {
        _nowPlaying.value = track
    }

    /** Updates the current track's position/duration in place, e.g. from a "seek" event that
     * (unlike "metadata") doesn't carry the rest of the track's fields. No-ops if nothing is
     * loaded, which can't happen in practice (seek events imply an active track) but is cheap
     * to make impossible to crash on regardless. */
    internal fun updatePosition(positionMs: Long, durationMs: Long) {
        _nowPlaying.update { it?.copy(positionMs = positionMs, durationMs = durationMs) }
    }

    internal fun setVolume(value: Int, max: Int) {
        _volume.value = value to max
    }

    internal fun appendLog(entry: LogEntry) {
        _logs.update { current ->
            val next = current + entry
            if (next.size > MAX_LOG_LINES) next.subList(next.size - MAX_LOG_LINES, next.size) else next
        }
    }

    internal fun clearLogs() {
        _logs.value = emptyList()
    }

    private inline fun <T> MutableStateFlow<T>.update(transform: (T) -> T) {
        value = transform(value)
    }

    fun playPause() = controls?.playPause()
    fun resume() = controls?.resume()

    /** Play from outside the app (a speaker's or headset's button): when the session sits on another
     * device the daemon has nothing to resume, so move it here and start playing; else resume. */
    fun resumeOrTakeOver() {
        val client = controls ?: return
        if (client !is GoLibrespotApiClient || !takeOver(client)) {
            appendLog(LogEntry(LogLevel.INFO, "Play button: this device holds the session, resuming"))
            client.resume()
        }
    }

    /** A pause key reaches a silent device when the speaker's toggle thinks it is playing; if the
     * session is elsewhere that press still means "play here". Does nothing otherwise. */
    fun takeOverIfElsewhere() {
        takeOver(apiClient ?: return)
    }

    /** Moves the session here when it is elsewhere; false when it isn't or Spotify refused. */
    private fun takeOver(client: GoLibrespotApiClient): Boolean {
        val self = takeOverTargetId(client.getConnectDevices(), connectionState.value) ?: return false
        val moved = client.connectTransfer(self)
        appendLog(LogEntry(LogLevel.INFO, "Play button: moving the session here ${if (moved) "worked" else "failed"}"))
        return moved
    }
    fun pause() = controls?.pause()
    fun next() = controls?.next()
    fun skipTo(uri: String) = apiClient?.skipTo(uri)
    /** Whether Previous may rewind a track that's played for a few seconds instead of always going
     * back a track; kept in sync with the "Previous always skips back" setting by the service. */
    @Volatile internal var previousAllowsSeeking = true

    fun previous() = controls?.previous(allowSeeking = previousAllowsSeeking)
    /** Sets the daemon's volume (0..[VolumeMath.REMOTE_STEPS]); true when it was accepted. */
    fun setVolumeCommand(value: Int): Boolean = controls?.setVolume(value) ?: false

    fun seek(positionMs: Long) = controls?.seek(positionMs)

    // Blocking like the rest of these -- call off the main thread.
    fun search(kind: BrowseKind, query: String): SearchOutcome = apiClient?.search(kind, query) ?: SearchOutcome.Failed
    fun libraryPlaylists(): List<BrowseItem>? = apiClient?.getLibraryPlaylists()
    fun createPlaylist(name: String): String? = apiClient?.createPlaylist(name)
    fun removePlaylist(uri: String): Boolean = apiClient?.removePlaylist(uri) ?: false
    fun playUri(uri: String): Boolean = apiClient?.play(uri) ?: false
    fun addToQueue(uri: String): Boolean = apiClient?.addToQueue(uri) ?: false
    fun fetchQueue(): PlayQueue? = apiClient?.getQueue()
    fun fetchConnectDevices(): ConnectDevices? = apiClient?.getConnectDevices()
    fun transferTo(deviceId: String, paused: Boolean = false): Boolean = apiClient?.connectTransfer(deviceId, paused) ?: false
    fun commandDevice(deviceId: String, endpoint: String): Boolean = apiClient?.connectCommand(deviceId, endpoint) ?: false
    fun seekDevice(deviceId: String, positionMs: Long): Boolean = apiClient?.connectSeek(deviceId, positionMs) ?: false
    fun setDeviceVolume(deviceId: String, volume: Int): Boolean = apiClient?.connectSetVolume(deviceId, volume) ?: false
}
