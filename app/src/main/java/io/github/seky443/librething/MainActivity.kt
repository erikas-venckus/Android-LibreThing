package io.github.seky443.librething

import android.Manifest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.seky443.librething.data.AppPreferences
import io.github.seky443.librething.data.ThemeMode
import io.github.seky443.librething.ui.dashboard.BlackScreenOverlayController
import io.github.seky443.librething.ui.navigation.AppNavHost
import io.github.seky443.librething.ui.theme.AndroidGoLibrespotTheme
import io.github.seky443.librething.util.UserInteraction
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op either way */ }

    /** Every touch/key event dispatched to this activity's window feeds the auto-sleep-when-idle
     * timer below (see [UserInteraction], which dialogs and sheets report to as well), so actually
     * using the app keeps deferring sleep the same way playback does. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        UserInteraction.happened()
    }

    /** True while the simplified Dashboard's own volume slider is on screen -- see
     * [onKeyDown]/[onKeyUp]. A plain volatile field rather than Compose state: it's only ever
     * read from those two imperative callbacks, never composed. */
    @Volatile private var suppressSystemVolumePanel = false

    /**
     * The simplified Dashboard already shows its own volume slider (see
     * [io.github.seky443.librething.ui.dashboard.SimpleDashboardScreen]), so the system's
     * volume overlay on top of it is redundant chrome -- adjusting the stream directly with
     * `flags = 0` (no `FLAG_SHOW_UI`) instead of deferring to the default key handling gets the
     * same volume change without it. [DeviceVolumeBridge] still picks this up the same way it
     * does any other externally-triggered `STREAM_MUSIC` change (Bluetooth AVRCP, another app).
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (suppressSystemVolumePanel && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            val audioManager = getSystemService(AudioManager::class.java)
            val direction = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        BlackScreenOverlayController.detach(this)
        super.onDestroy()
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (suppressSystemVolumePanel && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        BlackScreenOverlayController.attach(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val settingsRepository = (application as GoLibrespotApplication).settingsRepository
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settingsRepository.appPreferences.map { it.keepScreenOn }.distinctUntilChanged().collect { keepScreenOn ->
                    if (keepScreenOn) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }

        // Auto sleep when idle (see [runAutoSleep]), blanking with the black cover.
        // UserInteraction is how actually using the app defers it.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                runAutoSleep(
                    preferences = settingsRepository.appPreferences,
                    interactions = UserInteraction.lastAtMillis,
                    isAsleep = { BlackScreenOverlayController.isShowing },
                    sleep = { settings ->
                        BlackScreenOverlayController.show(
                            animate = true,
                            wakeOnSingleTap = settings.singleTapWakeEnabled,
                            gestureControlsEnabled = settings.gestureControlsEnabled,
                            gestureHapticIntensity = settings.gestureHapticIntensity,
                        )
                    },
                    wake = { BlackScreenOverlayController.hide(animate = true) },
                )
            }
        }

        setContent {
            val appPrefs by settingsRepository.appPreferences.collectAsState(initial = AppPreferences())
            val systemDarkTheme = isSystemInDarkTheme()
            val darkTheme = when (appPrefs.themeMode) {
                ThemeMode.SYSTEM -> systemDarkTheme
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            AndroidGoLibrespotTheme(darkTheme = darkTheme) {
                AppNavHost(onSuppressSystemVolumePanelChange = { suppressSystemVolumePanel = it })
            }
        }
    }
}
