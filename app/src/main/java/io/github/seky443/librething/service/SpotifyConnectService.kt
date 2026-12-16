package io.github.seky443.librething.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import io.github.seky443.librething.MainActivity
import io.github.seky443.librething.R
import io.github.seky443.librething.data.AppPreferences
import io.github.seky443.librething.data.CredentialsType
import io.github.seky443.librething.data.SettingsRepository
import io.github.seky443.librething.service.model.ConnectionState
import io.github.seky443.librething.service.model.LogEntry
import io.github.seky443.librething.service.model.LogLevel
import io.github.seky443.librething.service.model.PlayerStatus
import io.github.seky443.librething.service.model.TrackInfo
import io.github.seky443.librething.util.GoLibrespotPaths
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the go-librespot child process, its FIFO audio player, and
 * the REST/WebSocket control client for its whole lifetime. Started/stopped from the
 * Dashboard's toggle (or on boot, see [io.github.seky443.librething.receiver.BootCompletedReceiver]),
 * never expected to be bound to directly -- UI reads/writes through [SpotifyConnectServiceState].
 */
class SpotifyConnectService : LifecycleService() {

    companion object {
        private const val CHANNEL_ID = "spotify_connect_service"
        private const val QUIET_CHANNEL_ID = "spotify_connect_service_quiet"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "io.github.seky443.librething.action.STOP"
        const val ACTION_PLAY_PAUSE = "io.github.seky443.librething.action.PLAY_PAUSE"
        const val ACTION_NEXT = "io.github.seky443.librething.action.NEXT"
        const val ACTION_PREVIOUS = "io.github.seky443.librething.action.PREVIOUS"
        private val AUTH_URL_REGEX = Regex("""https://accounts\.spotify\.com/authorize\S*""")

        // Caps a crash loop (e.g. a config that makes the daemon fail immediately every time)
        // from restarting forever; the counter resets once a launch actually reaches a ready
        // status (see waitForLogin), so a daemon that runs fine for days before one
        // real crash still gets a full fresh budget of retries.
        private const val MAX_CONSECUTIVE_RESTART_ATTEMPTS = 5

        // Must safely outlast GoProcessController.stop()'s own worst case: a process that
        // ignores SIGTERM gets a 3-second grace period there before SIGKILL. A shorter delay
        // here (2s, previously) let launchDaemon() spawn a new process and try to bind the API
        // port while the old one -- SIGTERM'd but not yet reaped -- was still holding it,
        // observed on-device as an immediate bind failure/exit on every single restart attempt
        // in a row until the retry budget ran out and the whole service gave up.
        private const val RESTART_DELAY_MILLIS = 4000L

        // A hung-but-still-alive daemon (a goroutine deadlock rather than a crash -- see the
        // two channel-send races already found and fixed in dealer/recv.go and
        // output/driver-pipe-unix.go; nothing guarantees those were the only ones) never fires
        // handleProcessExit, since the process never actually exits on its own. Polling /status
        // on this slow cadence once startup succeeds catches that case too.
        private const val HEALTH_CHECK_INTERVAL_MILLIS = 30_000L
        private const val HEALTH_CHECK_FAILURE_THRESHOLD = 3
        /** @param controllerOnly Run as a controller only (see [SpotifyConnectServiceState.controllerOnly]). */
        fun start(context: Context, controllerOnly: Boolean = false) {
            // Read by onCreate, which runs before the intent could carry it.
            SpotifyConnectServiceState.setControllerOnly(controllerOnly)
            try {
                ContextCompat.startForegroundService(context, Intent(context, SpotifyConnectService::class.java))
            } catch (e: IllegalStateException) {
                SpotifyConnectServiceState.setControllerOnly(false)
                throw e
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SpotifyConnectService::class.java))
        }
    }

    private lateinit var settingsRepository: SettingsRepository
    private var processController: GoProcessController? = null
    private var soloist: ClockSoloist? = null
    private var pipeAudioPlayer: PipeAudioPlayer? = null
    private var apiClient: GoLibrespotApiClient? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val authUrlOpened = AtomicBoolean(false)
    private var restartAttempts = 0
    private var healthCheckJob: kotlinx.coroutines.Job? = null
    private var serviceEventLog: ServiceEventLog? = null

    // Backs hardware/Bluetooth media-button routing (play/pause/next/previous) into the same
    // GoLibrespotApiClient calls the Dashboard UI uses, and lets a paired speaker's own volume
    // controls reach the daemon -- see GoLibrespotPlayer and DeviceVolumeBridge.
    private var mediaSession: MediaSession? = null
    @Volatile private var quietNotification = false
    private var player: GoLibrespotPlayer? = null
    private var volumeBridge: DeviceVolumeBridge? = null
    private var bluetoothConnectionWatcher: BluetoothConnectionWatcher? = null

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
        // Read before the first notification is posted, so a quiet one never flashes in its usual form.
        quietNotification = SpotifyConnectServiceState.controllerOnly.value ||
            runBlocking { settingsRepository.appPreferences.first().quietNotificationEnabled }
        createNotificationChannel()
        setupMediaSession()
        startForeground(NOTIFICATION_ID, buildNotification(ConnectionState.Starting, null))
        serviceEventLog = ServiceEventLog(applicationContext)
            .also { it.append("service starting (pid ${android.os.Process.myPid()})") }
        if (!ClockSoloist.isInstalled(this)) {
            volumeBridge = DeviceVolumeBridge(applicationContext, lifecycleScope, settingsRepository).also { it.start() }
        }
        bluetoothConnectionWatcher = BluetoothConnectionWatcher(applicationContext).also { it.start() }
        launchDaemon()
        observeStateForNotification()
        lifecycleScope.launch {
            settingsRepository.appPreferences.collect {
                SpotifyConnectServiceState.previousAllowsSeeking = !it.previousAlwaysSkips
            }
        }
    }

    private fun setupMediaSession() {
        val goPlayer = GoLibrespotPlayer(Looper.getMainLooper(), lifecycleScope)
        player = goPlayer
        val sessionActivity = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaSession.Builder(this, goPlayer)
            .setSessionActivity(sessionActivity)
            .setCallback(object : MediaSession.Callback {
                // The Play/Pause keys of a speaker or headset, only (the screen and notification
                // buttons don't come through here). While nothing plays here they move the session
                // to this device and start it: a speaker's toggle sends Pause when it still thinks
                // the music is on, which a silent device has nothing to pause for anyway.
                @androidx.annotation.OptIn(UnstableApi::class)
                override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
                    val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
                    val pause = key.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE
                    val play = key.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || key.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    if (!(pause || play) || SpotifyConnectServiceState.connectionState.value == ConnectionState.Playing) return false
                    if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                        lifecycleScope.launch(Dispatchers.IO) {
                            if (pause) SpotifyConnectServiceState.takeOverIfElsewhere() else SpotifyConnectServiceState.resumeOrTakeOver()
                        }
                    }
                    return true
                }
            })
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PLAY_PAUSE -> lifecycleScope.launch(Dispatchers.IO) { SpotifyConnectServiceState.playPause() }
            ACTION_NEXT -> lifecycleScope.launch(Dispatchers.IO) { SpotifyConnectServiceState.next() }
            ACTION_PREVIOUS -> lifecycleScope.launch(Dispatchers.IO) { SpotifyConnectServiceState.previous() }
        }
        return START_STICKY
    }

    private fun launchDaemon() {
        lifecycleScope.launch(Dispatchers.IO) {
            val appPrefs = settingsRepository.appPreferences.first()
            if (appPrefs.holdWakeLock && wakeLock?.isHeld != true) acquireWakeLock()
            clearCacheIfOverLimit(appPrefs)

            if (ClockSoloist.isInstalled(this@SpotifyConnectService)) {
                settingsRepository.goLibrespotConfig.map { it.deviceName }.distinctUntilChanged().collectLatest { name ->
                    val receiver = ClockSoloist(this@SpotifyConnectService, lifecycleScope)
                    soloist = receiver
                    SpotifyConnectServiceState.attach(receiver)
                    SpotifyConnectServiceState.setConnectionState(ConnectionState.Starting)
                    receiver.run(name)
                }
                return@launch
            }
            val config = settingsRepository.goLibrespotConfig.first()
                .let { if (SpotifyConnectServiceState.controllerOnly.value) it.copy(hideWhenIdle = true) else it }
            val initialVolumeSteps = (settingsRepository.lastVolumeFraction.first() * GoLibrespotConfigWriter.VOLUME_STEPS)
                .roundToInt()

            // Reused across an auto-restart (see handleProcessExit) rather than recreated:
            // PipeAudioPlayer's reader loop already tolerates the daemon's write end closing
            // and reopening (that's the normal Connect-session-transfer case), so a crash
            // restart doesn't need a fresh AudioTrack either -- and releasing/recreating one
            // is a well-known trigger for Android to briefly tear down and re-establish the
            // active Bluetooth A2DP route, which shows up as the peripheral disconnecting and
            // immediately reconnecting on every crash restart.
            val player = pipeAudioPlayer ?: PipeAudioPlayer(GoLibrespotPaths.audioPipe(applicationContext)) { message ->
                SpotifyConnectServiceState.appendLog(LogEntry(LogLevel.WARN, message))
            }.also { pipeAudioPlayer = it }
            player.start()

            val client = GoLibrespotApiClient(
                onEvent = ::handlePlayerEvent,
                onLog = SpotifyConnectServiceState::appendLog,
            )
            apiClient = client
            SpotifyConnectServiceState.attach(client)
            SpotifyConnectServiceState.setConnectionState(ConnectionState.Starting)

            // onExit checks that `controller` is still the active processController before
            // acting: teardownDaemonProcess() only kills the process, it doesn't stop this
            // controller's own reader thread from eventually observing that exit and firing
            // onExit anyway -- for a real crash that's harmless (this exact callback already
            // ran once and this launch replaced it), but for a launchDaemon() triggered by
            // startHealthCheck (the process was still alive, just hung) the old reader thread's
            // delayed exit report would otherwise land on whatever new session has since
            // started and spuriously restart it too.
            lateinit var controller: GoProcessController
            controller = GoProcessController(
                context = applicationContext,
                onLog = ::handleDaemonLog,
                onExit = { exitCode -> if (processController === controller) handleProcessExit(exitCode) },
            )
            processController = controller
            controller.start(config, initialVolumeSteps)

            client.connectEvents(lifecycleScope)
            startHealthCheck(client)
            waitForLogin(client, watchPairingCode = config.credentialsType == CredentialsType.DEVICE_AUTH)
        }
    }

    /**
     * Picks up the daemon's initial status once its API answers, and -- for `device_auth` --
     * keeps surfacing the pairing code from `GET /auth/code` until login actually completes.
     *
     * Login can legitimately take minutes (the user approving a pairing code on another device,
     * or finishing an `interactive` login in a browser). The daemon answers `/status` with 204
     * throughout (see go-librespot-termux fc71be6), so for `device_auth` a mere answer isn't
     * "done": this keeps polling until `/status` reports a real session, and clears the prompt
     * as soon as `/auth/code` stops returning one (approved, or expired). Other credential types
     * have no code to show, so the first answer of any kind is enough. Ends early if this launch
     * is torn down or restarted.
     */
    private suspend fun waitForLogin(client: GoLibrespotApiClient, watchPairingCode: Boolean) {
        var attempt = 0
        var announcedReady = false
        while (apiClient === client) {
            if (watchPairingCode) {
                val auth = client.getAuthCode()
                SpotifyConnectServiceState.setDeviceAuthPrompt((auth as? AuthCodeResult.Pending)?.prompt)
            }
            val result = client.getStatusResult()
            if (result != StatusResult.Unreachable && !announcedReady) {
                // The daemon takes volume writes from here on (even with no session, even during
                // login): hand the phone's current level to it before any daemon volume may flow
                // back onto the stream -- see DeviceVolumeBridge.
                announcedReady = true
                volumeBridge?.onDaemonReady()
            }
            when (result) {
                is StatusResult.Active -> {
                    // Only a real session resets the crash budget, same as before: a daemon that
                    // answers 204 and then keeps crashing during login must still run out of it.
                    restartAttempts = 0
                    SpotifyConnectServiceState.setDeviceAuthPrompt(null)
                    SpotifyConnectServiceState.setConnectionState(connectionStateFor(result.status))
                    SpotifyConnectServiceState.setNowPlaying(result.status.track)
                    SpotifyConnectServiceState.setVolume(result.status.volume, result.status.volumeSteps)
                    return
                }
                // e.g. zeroconf with nobody connected yet: nothing more to wait for here.
                StatusResult.NoSession -> if (!watchPairingCode) return
                StatusResult.Unreachable -> Unit
            }
            if (attempt == 0) SpotifyConnectServiceState.setConnectionState(ConnectionState.Discoverable)
            attempt++
            kotlinx.coroutines.delay(1000)
        }
    }

    /** See [HEALTH_CHECK_INTERVAL_MILLIS]'s kdoc. Safe to start right at launch: the daemon
     * answers `/status` even while login is still in progress (204), so only true silence --
     * startup never finishing, or the request loop hanging later -- counts as a failure. */
    private fun startHealthCheck(client: GoLibrespotApiClient) {
        healthCheckJob = lifecycleScope.launch(Dispatchers.IO) {
            var consecutiveFailures = 0
            while (true) {
                kotlinx.coroutines.delay(HEALTH_CHECK_INTERVAL_MILLIS)
                // Any answer counts, including 204 "no session" -- zeroconf logs out after every
                // Connect session, which is idle, not hung. Only silence means the request loop
                // (or the whole process) is stuck.
                if (client.getStatusResult() != StatusResult.Unreachable) {
                    consecutiveFailures = 0
                    continue
                }
                consecutiveFailures++
                if (consecutiveFailures < HEALTH_CHECK_FAILURE_THRESHOLD) continue
                serviceEventLog?.append("health check: $HEALTH_CHECK_FAILURE_THRESHOLD consecutive failures, forcing a restart")
                SpotifyConnectServiceState.appendLog(
                    LogEntry(
                        LogLevel.ERROR,
                        "go-librespot stopped responding to $HEALTH_CHECK_FAILURE_THRESHOLD consecutive status checks -- forcing a restart",
                    )
                )
                SpotifyConnectServiceState.setConnectionState(ConnectionState.Error("go-librespot stopped responding"))
                scheduleRestart()
                return@launch
            }
        }
    }

    /** Checked before every daemon launch (including an auto-restart) rather than on a timer:
     * a plain recursive size sum over the cache directory is cheap next to everything else this
     * function already does, so there's no need for a separate schedule. Clearing wipes tracks
     * the daemon would otherwise reuse from cache, but only once actually over the configured
     * limit -- see AppPreferences.autoClearCacheEnabled/autoClearCacheMaxSizeMb. */
    private fun clearCacheIfOverLimit(appPrefs: AppPreferences) {
        if (!appPrefs.autoClearCacheEnabled) return
        val limitBytes = appPrefs.autoClearCacheMaxSizeMb.toLong() * 1024 * 1024
        if (GoLibrespotPaths.cacheDirSizeBytes(applicationContext) <= limitBytes) return
        GoLibrespotPaths.clearCacheDir(applicationContext)
        SpotifyConnectServiceState.appendLog(
            LogEntry(LogLevel.INFO, "Cleared audio cache (exceeded ${appPrefs.autoClearCacheMaxSizeMb}MB limit)")
        )
    }

    private fun connectionStateFor(status: PlayerStatus): ConnectionState = when {
        status.stopped -> ConnectionState.Discoverable
        status.paused -> ConnectionState.Paused
        else -> ConnectionState.Playing
    }

    /**
     * Interactive-login mode (session.go's runInteractive) logs a one-time
     * "to complete authentication visit the following link: https://accounts.spotify.com/..."
     * line with no other way to surface that URL to the user. Auto-launching it removes the
     * need to hunt for it in the log console and copy it out by hand.
     */
    private fun handleDaemonLog(entry: LogEntry) {
        SpotifyConnectServiceState.appendLog(entry)

        val url = AUTH_URL_REGEX.find(entry.message)?.value ?: return
        if (!authUrlOpened.compareAndSet(false, true)) return
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            applicationContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            SpotifyConnectServiceState.appendLog(LogEntry(LogLevel.WARN, "No browser available to open the login link: $e"))
        }
    }

    private fun handlePlayerEvent(event: PlayerEvent) {
        when (event) {
            is PlayerEvent.Metadata -> SpotifyConnectServiceState.setNowPlaying(event.track)
            PlayerEvent.Playing -> SpotifyConnectServiceState.setConnectionState(ConnectionState.Playing)
            PlayerEvent.Paused -> SpotifyConnectServiceState.setConnectionState(ConnectionState.Paused)
            PlayerEvent.Stopped, PlayerEvent.Inactive -> {
                SpotifyConnectServiceState.setConnectionState(ConnectionState.Discoverable)
                SpotifyConnectServiceState.setNowPlaying(null)
            }
            PlayerEvent.Active -> refreshConnectionStateFromStatus()
            is PlayerEvent.Volume -> {
                SpotifyConnectServiceState.setVolume(event.value, event.max)
                volumeBridge?.onRemoteVolume(event.value, event.max)
            }
            is PlayerEvent.Seek -> SpotifyConnectServiceState.updatePosition(event.positionMs, event.durationMs)
            PlayerEvent.QueueChanged -> refreshQueueIfObserved()
            is PlayerEvent.Cluster -> SpotifyConnectServiceState.setConnectDevices(event.devices)
        }
    }

    /**
     * "active" only means this device just became the Connect session's target -- it fires the
     * same way whether the incoming session is playing or paused, so treating it as "now
     * playing" outright (as this used to) caused a brief flash of real audio on connect when the
     * other client was actually paused, before a later event corrected it back. Fetch the real
     * status instead of assuming, so nothing audible happens unless go-librespot says it should.
     */
    private fun refreshQueueIfObserved() {
        if (!SpotifyConnectServiceState.queueObserved) return
        val client = apiClient ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            client.getQueue()?.let { SpotifyConnectServiceState.setQueue(it) }
        }
    }

    private fun refreshConnectionStateFromStatus() {
        val client = apiClient ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val status = client.getStatus() ?: return@launch
            SpotifyConnectServiceState.setConnectionState(connectionStateFor(status))
            SpotifyConnectServiceState.setNowPlaying(status.track)
        }
    }

    /**
     * [GoProcessController] never calls this for a stop *it* was asked to perform (see its
     * `stopRequested` flag) -- so by the time this runs, the daemon exiting was never requested
     * by anything in this service, no matter what the exit code says. A clean exit (0) used to
     * be special-cased as "the daemon quit on its own for a good reason, stop the whole service
     * too", but that's exactly what a health-check-triggered restart's own teardown looked like
     * before that flag existed (`destroy()` sends SIGTERM, which go-librespot handles by exiting
     * with code 0) -- it isn't a real distinction to make here, since restarting is the right
     * response to *any* exit this service didn't ask for, code 0 included.
     */
    private fun handleProcessExit(exitCode: Int) {
        serviceEventLog?.append("go-librespot process exited (code $exitCode)")
        SpotifyConnectServiceState.appendLog(LogEntry(LogLevel.INFO, "go-librespot process exited (code $exitCode)"))
        SpotifyConnectServiceState.setDeviceAuthPrompt(null)
        SpotifyConnectServiceState.setConnectionState(ConnectionState.Error("go-librespot exited (code $exitCode)"))
        scheduleRestart()
    }

    /**
     * Shared by a real crash ([handleProcessExit]) and a detected hang ([startHealthCheck]).
     * onExit fires from GoProcessController's own reader thread, not a coroutine -- hop onto
     * lifecycleScope both to read the auto-restart preference and, if it applies, to delay
     * before relaunching. lifecycleScope is cancelled as soon as the service actually starts
     * tearing down (e.g. the user hit Stop), so a restart already in flight cannot outlive it.
     */
    private fun scheduleRestart() {
        lifecycleScope.launch(Dispatchers.IO) {
            val autoRestartEnabled = settingsRepository.appPreferences.first().autoRestartOnCrashEnabled
            if (!autoRestartEnabled || restartAttempts >= MAX_CONSECUTIVE_RESTART_ATTEMPTS) {
                // Logged either way now -- this used to be silent when autoRestartEnabled was
                // false, which looked identical to the service just hanging with no explanation
                // at all once the in-memory log had scrolled past it.
                val reason = if (autoRestartEnabled) {
                    "after $restartAttempts consecutive failures"
                } else {
                    "auto-restart is disabled"
                }
                serviceEventLog?.append("giving up on auto-restart ($reason), stopping service")
                if (autoRestartEnabled) {
                    SpotifyConnectServiceState.appendLog(
                        LogEntry(LogLevel.ERROR, "Giving up auto-restart after $restartAttempts consecutive failures")
                    )
                }
                stopSelf()
                return@launch
            }

            restartAttempts++
            serviceEventLog?.append("restarting go-librespot (attempt $restartAttempts/$MAX_CONSECUTIVE_RESTART_ATTEMPTS)")
            SpotifyConnectServiceState.appendLog(
                LogEntry(LogLevel.WARN, "Restarting go-librespot automatically (attempt $restartAttempts/$MAX_CONSECUTIVE_RESTART_ATTEMPTS)")
            )
            teardownDaemonProcess()
            kotlinx.coroutines.delay(RESTART_DELAY_MILLIS)
            launchDaemon()
        }
    }

    /** Tears down the daemon process and its API client, without touching the FIFO audio
     * player -- see [pipeAudioPlayer]'s reuse comment in [launchDaemon] for why a crash restart
     * deliberately keeps the same instance (and its [android.media.AudioTrack]) alive instead
     * of tearing it down here too. */
    private fun teardownDaemonProcess() {
        soloist?.close()
        soloist = null
        healthCheckJob?.cancel()
        healthCheckJob = null
        apiClient?.disconnectEvents()
        apiClient?.shutdown()
        // Also what ends a still-running waitForLogin loop for this launch.
        apiClient = null
        volumeBridge?.onDaemonStopped()
        processController?.stop()
    }

    /** Tears down everything tied to one daemon launch (the process, its FIFO player, and the
     * API client) -- the full version of [teardownDaemonProcess], used only for an actual
     * service shutdown ([onDestroy]), not a crash auto-restart. */
    private fun teardownDaemon() {
        teardownDaemonProcess()
        pipeAudioPlayer?.stop()
    }

    private fun observeStateForNotification() {
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                SpotifyConnectServiceState.connectionState,
                SpotifyConnectServiceState.nowPlaying,
                settingsRepository.appPreferences.map { it.quietNotificationEnabled }.distinctUntilChanged(),
            ) { state, track, quiet -> Triple(state, track, quiet) }.collectLatest { (state, track, quiet) ->
                quietNotification = quiet || SpotifyConnectServiceState.controllerOnly.value
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, buildNotification(state, track))
            }
        }
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "AndroidGoLibrespot::PlaybackWakeLock",
        ).apply { setReferenceCounted(false); acquire() }
    }

    private fun createNotificationChannel() {
        // Channels arrived with Android 8; before it a notification is simply posted.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
        }
        // A channel's importance can't be lowered from here once it exists, hence a second one.
        val quietChannel = NotificationChannel(
            QUIET_CHANNEL_ID,
            getString(R.string.notification_channel_quiet_name),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = getString(R.string.notification_channel_quiet_description)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannels(listOf(channel, quietChannel))
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun buildNotification(state: ConnectionState, track: TrackInfo?): Notification {
        val contentText = when (state) {
            ConnectionState.Idle -> getString(R.string.status_idle)
            ConnectionState.Starting -> getString(R.string.status_starting)
            ConnectionState.Discoverable -> getString(R.string.status_discoverable)
            ConnectionState.Playing -> track?.let { "${it.name} — ${it.artistNames.joinToString(", ")}" }
                ?: getString(R.string.status_playing)
            ConnectionState.Paused -> getString(R.string.status_paused)
            is ConnectionState.Error -> state.message
        }

        val openAppIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun serviceAction(action: String) = PendingIntent.getService(
            this, 0,
            Intent(this, SpotifyConnectService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val isPlaying = state == ConnectionState.Playing

        val quiet = quietNotification
        val builder = NotificationCompat.Builder(this, if (quiet) QUIET_CHANNEL_ID else CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_connect)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)

        if (quiet) {
            // Without a media style there is no media card in the quick settings or on the lock
            // screen; the session itself, and so a speaker's buttons, carries on.
            builder.setPriority(NotificationCompat.PRIORITY_MIN)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setSilent(true)
                .addAction(0, getString(R.string.action_stop), serviceAction(ACTION_STOP))
            return builder.build()
        }

        builder
            .addAction(R.drawable.ic_media_previous, getString(R.string.action_previous), serviceAction(ACTION_PREVIOUS))
            .addAction(
                if (isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play,
                getString(if (isPlaying) R.string.action_pause else R.string.action_play),
                serviceAction(ACTION_PLAY_PAUSE),
            )
            .addAction(R.drawable.ic_media_next, getString(R.string.action_next), serviceAction(ACTION_NEXT))
            .addAction(0, getString(R.string.action_stop), serviceAction(ACTION_STOP))

        mediaSession?.let { session ->
            builder.setStyle(MediaStyleNotificationHelper.MediaStyle(session).setShowActionsInCompactView(0, 1, 2))
        }

        return builder.build()
    }

    override fun onDestroy() {
        serviceEventLog?.append("service stopping")
        teardownDaemon()
        SpotifyConnectServiceState.attach(null)
        volumeBridge?.stop()
        bluetoothConnectionWatcher?.stop()
        mediaSession?.let { it.player.release(); it.release() }
        wakeLock?.let { if (it.isHeld) it.release() }
        serviceEventLog?.close()
        // lifecycleScope is already cancelled by this point (tied to the same ON_DESTROY event
        // this override runs on); a standalone scope is the only way left to persist this.
        @OptIn(DelicateCoroutinesApi::class)
        GlobalScope.launch(Dispatchers.IO) { settingsRepository.setLastSessionEndAtMillis(System.currentTimeMillis()) }
        super.onDestroy()
    }
}
