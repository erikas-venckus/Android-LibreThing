package io.github.seky443.librething.ui.dashboard

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.seky443.librething.GoLibrespotApplication
import io.github.seky443.librething.R
import io.github.seky443.librething.data.DashboardBackgroundStyle
import io.github.seky443.librething.data.PanelSection
import io.github.seky443.librething.data.SymmetricDisplayMode
import io.github.seky443.librething.service.ClockSoloist
import io.github.seky443.librething.service.SpotifyConnectService
import io.github.seky443.librething.service.SpotifyConnectServiceState
import io.github.seky443.librething.service.model.BrowseItem
import io.github.seky443.librething.service.model.BrowseKind
import io.github.seky443.librething.service.model.ConnectDevices
import io.github.seky443.librething.service.model.ConnectionState
import io.github.seky443.librething.service.model.PlayQueue
import io.github.seky443.librething.service.model.SearchOutcome
import io.github.seky443.librething.service.model.DeviceAuthPrompt
import io.github.seky443.librething.service.model.LogEntry
import io.github.seky443.librething.service.model.TrackInfo
import io.github.seky443.librething.util.AmbientDarkness
import io.github.seky443.librething.util.UpdateChecker
import io.github.seky443.librething.util.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DashboardViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = (application as GoLibrespotApplication).settingsRepository

    /** Whether search, the queue, playlists and other devices work: Soloist offers none of them. */
    val panelsAvailable = !ClockSoloist.isInstalled(application)

    // On a natural end-of-track auto-advance, the daemon emits a "not_playing" event for the
    // finished track *before* it has anything loaded for the next one, which the app maps to
    // ConnectionState.Discoverable + nowPlaying = null -- briefly showing the idle screen until
    // the next track's own events arrive a moment later. A manual skip never emits that
    // intermediate event, going straight from the old track to the new one, so it never shows
    // this. Some people like the flash (it is honestly kind of neat); maskTrackTransitionFlashEnabled
    // lets the rest hide it instead of the daemon behavior being changed outright: while enabled,
    // a transition through Discoverable is held un-emitted for a grace window in case it's just
    // this gap, so the dashboard keeps showing the previous track until either the next one's
    // events arrive (no flash at all) or the window elapses, meaning it's a real stop.
    private val maskedConnectionAndTrack: StateFlow<Pair<ConnectionState, TrackInfo?>> = combine(
        SpotifyConnectServiceState.connectionState,
        SpotifyConnectServiceState.nowPlaying,
        settingsRepository.appPreferences.map { it.maskTrackTransitionFlashEnabled },
    ) { state, track, maskEnabled -> Triple(state, track, maskEnabled) }
        .transformLatest { (state, track, maskEnabled) ->
            if (maskEnabled && state == ConnectionState.Discoverable) {
                delay(TRACK_TRANSITION_MASK_WINDOW_MS)
            }
            emit(state to track)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ConnectionState.Idle to null)

    val deviceAuthPrompt: StateFlow<DeviceAuthPrompt?> = SpotifyConnectServiceState.deviceAuthPrompt
    val connectionState: StateFlow<ConnectionState> = maskedConnectionAndTrack
        .map { it.first }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ConnectionState.Idle)
    val nowPlaying: StateFlow<TrackInfo?> = maskedConnectionAndTrack
        .map { it.second }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val volume: StateFlow<Pair<Int, Int>> = SpotifyConnectServiceState.volume
    val localDeviceVolumeFraction: StateFlow<Float?> = SpotifyConnectServiceState.localDeviceVolumeFraction
    val isServiceRunning: StateFlow<Boolean> = SpotifyConnectServiceState.isServiceRunning
    val queue: StateFlow<PlayQueue?> = SpotifyConnectServiceState.queue
    val connectDevices: StateFlow<ConnectDevices?> = SpotifyConnectServiceState.connectDevices
    val logs: StateFlow<List<LogEntry>> = SpotifyConnectServiceState.logs
    val volumeSliderEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.volumeSliderEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val volumeSliderLandscapeOnly: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.volumeSliderLandscapeOnly }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val landscapeLeftAlignTrackInfoEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.landscapeLeftAlignTrackInfoEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val lastSessionEndAtMillis: StateFlow<Long?> = settingsRepository.lastSessionEndAtMillis
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val nerdModeEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.nerdModeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val dashboardBackgroundStyle: StateFlow<DashboardBackgroundStyle> = settingsRepository.appPreferences
        .map { it.dashboardBackgroundStyle }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardBackgroundStyle.TINTED)
    val fullscreenModeEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.fullscreenModeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val mergedPanelSections: StateFlow<Set<PanelSection>> = settingsRepository.appPreferences
        .map { it.mergedPanelSections }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    // A controller-only server (the screensaver's) has nothing but the other devices to show.
    val remoteNowPlayingEnabled: StateFlow<Boolean> = combine(
        settingsRepository.appPreferences.map { it.remoteNowPlayingEnabled },
        SpotifyConnectServiceState.controllerOnly,
    ) { enabled, controllerOnly -> enabled || controllerOnly }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    /** Non-null while the simple dashboard stands in as the remote of another device. */
    val remotePlayback: StateFlow<RemotePlayback?> = combine(
        SpotifyConnectServiceState.connectDevices,
        SpotifyConnectServiceState.connectionState,
        settingsRepository.appPreferences,
        SpotifyConnectServiceState.controllerOnly,
    ) { cluster, state, prefs, controllerOnly ->
        // A controller-only server has nothing of its own to show.
        if ((prefs.remoteNowPlayingEnabled || controllerOnly) && !prefs.nerdModeEnabled) remotePlaybackOf(cluster, state) else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val symmetricDisplayMode: StateFlow<SymmetricDisplayMode?> = settingsRepository.appPreferences
        .map { it.activeSymmetricDisplayMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val hideConsoleButtonEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideConsoleButtonEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hideFakeSleepButtonEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideFakeSleepButtonEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hideDisconnectButtonEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideDisconnectButtonEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hideQueueButtonEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideQueueButtonEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hideDevicesButtonEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideDevicesButtonEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hideSearchButtonEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideSearchButtonEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hideIconRowInLandscapeEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideIconRowInLandscapeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val hideLastSessionLabelInLandscapeEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.hideLastSessionLabelInLandscapeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val landscapeStretchTransportRowEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.landscapeStretchTransportRowEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    // Eagerly, not WhileSubscribed: unlike the other settings-derived StateFlows in this
    // ViewModel, these two are only ever read via .value from fakeSleep() below, never
    // collected by a composable -- WhileSubscribed would never see an active collector, so
    // .value would stay stuck at its seed default (see fakeSleep()'s outdated behavior before
    // this) instead of ever picking up the real DataStore value.
    val fakeSleepSingleTapWakeEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.fakeSleepSingleTapWakeEnabled }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val gestureControlsEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.gestureControlsEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val gestureHapticIntensity: StateFlow<Float> = settingsRepository.appPreferences
        .map { it.gestureHapticIntensity }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1f)
    val gestureTransitionShowConsoleEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.gestureTransitionShowConsoleEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val skipButtonAnimationEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.skipButtonAnimationEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val previousAlwaysSkips: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.previousAlwaysSkips }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val gestureTransitionRoundedCoverEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.gestureTransitionRoundedCoverEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val gestureControlsFullScreenEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.gestureControlsFullScreenEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val oledPixelShiftEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.oledPixelShiftEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val oledCheckerboardDimEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.oledCheckerboardDimEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val grayscaleFilterEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.grayscaleFilterEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val grayscaleFilterStartMinutes: StateFlow<Int> = settingsRepository.appPreferences
        .map { it.grayscaleFilterStartMinutes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 22 * 60)
    val grayscaleFilterEndMinutes: StateFlow<Int> = settingsRepository.appPreferences
        .map { it.grayscaleFilterEndMinutes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 6 * 60)
    val redLightDarkLux: StateFlow<Int> = settingsRepository.appPreferences
        .map { it.redLightDarkLux }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AmbientDarkness.DEFAULT_THRESHOLD_LUX)
    val redLightInDarkEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.redLightInDarkEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val redLightFilterEnabled: StateFlow<Boolean> = settingsRepository.appPreferences
        .map { it.redLightFilterEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val redLightFilterStartMinutes: StateFlow<Int> = settingsRepository.appPreferences
        .map { it.redLightFilterStartMinutes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 22 * 60)
    val redLightFilterEndMinutes: StateFlow<Int> = settingsRepository.appPreferences
        .map { it.redLightFilterEndMinutes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 6 * 60)

    private val _updateAvailable = MutableStateFlow<UpdateInfo?>(null)
    val updateAvailable: StateFlow<UpdateInfo?> = _updateAvailable.asStateFlow()

    init {
        viewModelScope.launch { checkForUpdateIfDue() }
    }

    /** One-shot on every fresh process (this ViewModel doesn't survive process death, so there's
     * no separate "already checked this session" flag needed beyond the throttle below) -- see
     * [UpdateChecker]. Silently does nothing if the toggle is off, the last check was too
     * recent, the network call fails, or the latest release is one the user already dismissed. */
    private suspend fun checkForUpdateIfDue() {
        if (!settingsRepository.appPreferences.first().autoCheckForUpdatesEnabled) return

        val lastCheckAtMillis = settingsRepository.lastUpdateCheckAtMillis.first()
        val now = System.currentTimeMillis()
        if (lastCheckAtMillis != null && now - lastCheckAtMillis < UPDATE_CHECK_THROTTLE_MILLIS) return
        settingsRepository.setLastUpdateCheckAtMillis(now)

        val currentVersionName = currentVersionName() ?: return
        val info = UpdateChecker.checkForNewerRelease(currentVersionName) ?: return
        if (info.version == settingsRepository.lastDismissedUpdateVersion.first()) return
        _updateAvailable.value = info
    }

    private fun currentVersionName(): String? {
        val context = getApplication<Application>()
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        return packageInfo.versionName
    }

    /** Persists [info] as dismissed so [checkForUpdateIfDue] won't re-prompt for this same
     * release again, even on a later launch -- a genuinely newer release still will. */
    fun dismissUpdate(info: UpdateInfo) {
        _updateAvailable.value = null
        viewModelScope.launch { settingsRepository.setLastDismissedUpdateVersion(info.version) }
    }

    fun toggleService() {
        val context = getApplication<Application>()
        if (isServiceRunning.value) {
            SpotifyConnectService.stop(context)
        } else {
            SpotifyConnectService.start(context)
        }
    }

    // GoLibrespotApiClient's player commands are synchronous blocking calls (see its kdoc);
    // dispatched off Dispatchers.IO so they don't run on the Compose UI thread, which would
    // throw NetworkOnMainThreadException -- uncaught, since that's a RuntimeException, not
    // the IOException the client itself catches.
    fun playPause() = control(
        remote = { SpotifyConnectServiceState.commandDevice(it.deviceId, if (it.isPlaying) "pause" else "resume") },
        local = { SpotifyConnectServiceState.playPause() },
    )
    fun next() = control(
        remote = { SpotifyConnectServiceState.commandDevice(it.deviceId, "skip_next") },
        local = { SpotifyConnectServiceState.next() },
    )
    fun previous() = control(
        remote = { SpotifyConnectServiceState.commandDevice(it.deviceId, "skip_prev") },
        local = { SpotifyConnectServiceState.previous() },
    )
    /** [value] is on the scale of whichever volume the screen shows. */
    fun setVolume(value: Int) = control(
        remote = { SpotifyConnectServiceState.setDeviceVolume(it.deviceId, value) },
        local = { SpotifyConnectServiceState.setVolumeCommand(value) },
    )
    fun seek(positionMs: Long) = control(
        remote = { SpotifyConnectServiceState.seekDevice(it.deviceId, positionMs) },
        local = { SpotifyConnectServiceState.seek(positionMs) },
    )

    /** Acts on the other device while the main screen shows its playback, else on this one. */
    private fun control(remote: (RemotePlayback) -> Boolean, local: () -> Unit) = viewModelScope.launch {
        val shown = remotePlayback.value
        val ok = withContext(Dispatchers.IO) {
            if (shown != null) {
                remote(shown)
            } else {
                local()
                true
            }
        }
        if (!ok) Toast.makeText(getApplication<Application>(), R.string.devices_command_failed, Toast.LENGTH_SHORT).show()
    }
    fun clearLogs() = SpotifyConnectServiceState.clearLogs()

    /** The queue sheet is open/closed: while open the service keeps [queue] current as the daemon
     * reports changes, and an initial fetch fills it right away. */
    fun setQueueObserved(observed: Boolean) {
        SpotifyConnectServiceState.queueObserved = observed
        if (observed) refreshQueue()
    }

    suspend fun search(kind: BrowseKind, query: String): SearchOutcome =
        withContext(Dispatchers.IO) { SpotifyConnectServiceState.search(kind, query) }

    suspend fun libraryPlaylists(): List<BrowseItem>? =
        withContext(Dispatchers.IO) { SpotifyConnectServiceState.libraryPlaylists() }

    // The callbacks below run on the main thread.

    fun createPlaylist(name: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        onResult(withContext(Dispatchers.IO) { SpotifyConnectServiceState.createPlaylist(name) != null })
    }

    fun removePlaylist(uri: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        onResult(withContext(Dispatchers.IO) { SpotifyConnectServiceState.removePlaylist(uri) })
    }

    fun playUri(uri: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        onResult(withContext(Dispatchers.IO) { SpotifyConnectServiceState.playUri(uri) })
    }

    fun addToQueue(uri: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        onResult(withContext(Dispatchers.IO) { SpotifyConnectServiceState.addToQueue(uri) })
    }

    fun skipToTrack(uri: String) = viewModelScope.launch(Dispatchers.IO) { SpotifyConnectServiceState.skipTo(uri) }

    fun refreshQueue() = viewModelScope.launch(Dispatchers.IO) {
        SpotifyConnectServiceState.fetchQueue()?.let(SpotifyConnectServiceState::setQueue)
    }

    fun refreshConnectDevices() = viewModelScope.launch(Dispatchers.IO) {
        SpotifyConnectServiceState.fetchConnectDevices()?.let(SpotifyConnectServiceState::setConnectDevices)
    }

    /** [onResult] runs on the main thread with whether Spotify accepted the move. */
    fun transferTo(deviceId: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        onResult(withContext(Dispatchers.IO) { SpotifyConnectServiceState.transferTo(deviceId) })
    }

    /** Brings the playback of another device to this one. */
    fun transferHere(onResult: (Boolean) -> Unit) {
        val self = connectDevices.value?.devices?.firstOrNull { it.isSelf }
        if (self == null) onResult(false) else transferTo(self.id, onResult)
    }

    /** [endpoint] is one of the daemon's simple transport commands: "pause", "resume",
     * "skip_next", "skip_prev". */
    fun commandDevice(deviceId: String, endpoint: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        onResult(withContext(Dispatchers.IO) { SpotifyConnectServiceState.commandDevice(deviceId, endpoint) })
    }

    fun setDeviceVolume(deviceId: String, volume: Int, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        onResult(withContext(Dispatchers.IO) { SpotifyConnectServiceState.setDeviceVolume(deviceId, volume) })
    }

    /** Set while this view model's screen is the screensaver, which has to blank itself: the
     * overlay would sit underneath it. */
    var screensaverSleep: (() -> Unit)? = null

    /** Covers the screen with the black fake-sleep screen. */
    fun fakeSleep() {
        screensaverSleep?.let {
            it()
            return
        }
        BlackScreenOverlayController.show(
            wakeOnSingleTap = fakeSleepSingleTapWakeEnabled.value,
            gestureControlsEnabled = gestureControlsEnabled.value,
            gestureHapticIntensity = gestureHapticIntensity.value,
        )
    }

    private companion object {
        // Comfortably longer than a prefetched track swap typically takes, so the mask reliably
        // absorbs the auto-advance gap without regularly timing out and showing Discoverable
        // anyway; long enough on a real stop that it's a deliberate tradeoff, not a bug -- see
        // maskedConnectionAndTrack. 1500ms used to be enough, but testing auto-advance by
        // seeking right up to a track's end (rather than waiting through it normally) showed the
        // gap occasionally running past that -- bumped up for more headroom.
        const val TRACK_TRANSITION_MASK_WINDOW_MS = 3000L

        // Twice-daily at most, regardless of how often the app is launched -- comfortably
        // inside GitHub's unauthenticated rate limit (60/hour per IP) with room to spare, since
        // this is a background nicety, not something that needs to catch a new release the
        // moment it goes out.
        const val UPDATE_CHECK_THROTTLE_MILLIS = 12 * 60 * 60 * 1000L
    }
}
