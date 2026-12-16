package io.github.seky443.librething.ui.screensaver

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.seky443.librething.data.AppPreferences
import io.github.seky443.librething.data.ThemeMode
import io.github.seky443.librething.runAutoSleep
import io.github.seky443.librething.ui.dashboard.DashboardViewModel
import io.github.seky443.librething.ui.dashboard.LocalInScreensaver
import io.github.seky443.librething.ui.dashboard.LocalScreensaverHost
import io.github.seky443.librething.ui.dashboard.ScreensaverHost
import io.github.seky443.librething.ui.dashboard.SimpleDashboardScreen
import io.github.seky443.librething.ui.dashboard.fakeSleepClock
import io.github.seky443.librething.ui.navigation.AppNavHost
import io.github.seky443.librething.ui.navigation.ScreenProtection
import io.github.seky443.librething.ui.theme.AndroidGoLibrespotTheme
import io.github.seky443.librething.util.UserInteraction
import io.github.seky443.librething.util.reportsUserInteraction
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/**
 * What the screensaver shows: the app as it is, settings and all -- or just the clock, if chosen.
 * It follows the app's own settings, including fake sleep and auto sleep, which blank it in place.
 *
 * With [fullApp] false (before Android 13, where the window isn't an activity's) it's only the
 * dashboard, without the things that need dialogs or a keyboard.
 */
@Composable
internal fun ScreensaverContent(
    prefs: AppPreferences,
    preferences: Flow<AppPreferences>,
    viewModel: DashboardViewModel,
    fullApp: Boolean,
    onOpenApp: () -> Unit,
    onExit: () -> Unit,
) {
    var asleep by remember { mutableStateOf(false) }
    val host = remember {
        object : ScreensaverHost {
            override fun openApp() = onOpenApp()
        }
    }
    DisposableEffect(viewModel) {
        viewModel.screensaverSleep = { asleep = true }
        onDispose { viewModel.screensaverSleep = null }
    }
    // The app's auto sleep, applied here too; touches on the player put it off.
    LaunchedEffect(prefs.screensaverClockOnly) {
        if (prefs.screensaverClockOnly) return@LaunchedEffect
        runAutoSleep(preferences, UserInteraction.lastAtMillis, isAsleep = { asleep }, sleep = { asleep = true }, wake = { asleep = false })
    }
    val darkTheme = when (prefs.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    // The black fades in over the player, which leaves once covered -- closing whatever sheet or
    // dialog it had open -- and is back underneath as the black fades away.
    val sleeping = prefs.screensaverClockOnly || asleep
    var covered by remember { mutableStateOf(false) }
    LaunchedEffect(sleeping) {
        if (sleeping) delay(SLEEP_FADE_MS.toLong())
        covered = sleeping
    }
    val showPlayer = !prefs.screensaverClockOnly && !(sleeping && covered)

    AndroidGoLibrespotTheme(darkTheme = darkTheme) {
        CompositionLocalProvider(LocalInScreensaver provides true) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (showPlayer) {
                    Box(
                        // Touches put auto sleep off.
                        Modifier.fillMaxSize().reportsUserInteraction(),
                    ) {
                        if (fullApp) {
                            AppNavHost(onSuppressSystemVolumePanelChange = {})
                        } else {
                            CompositionLocalProvider(LocalScreensaverHost provides host) {
                                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                                    ScreenProtection(viewModel) {
                                        Box(Modifier.fillMaxSize()) {
                                            SimpleDashboardScreen(viewModel = viewModel, onOpenSettings = onOpenApp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Again once the player has left: it puts the bars back on its way out.
                if (sleeping) HideSystemBars(playerGone = !showPlayer)
                AnimatedVisibility(
                    visible = sleeping,
                    enter = fadeIn(tween(SLEEP_FADE_MS)),
                    exit = fadeOut(tween(SLEEP_FADE_MS)),
                ) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        // Like the fake sleep overlay: plain black unless its clock is switched on.
                        if (prefs.screensaverClockOnly || prefs.fakeSleepClockEnabled) {
                            AndroidView(factory = { fakeSleepClock(it, prefs) }, modifier = Modifier.fillMaxSize())
                        }
                        // Above the clock, so the tap is this one's: wake the player (by one tap or
                        // two, as set for fake sleep), or end a clock-only run.
                        val oneTap = prefs.screensaverClockOnly || prefs.fakeSleepSingleTapWakeEnabled
                        Box(
                            Modifier.fillMaxSize().pointerInput(oneTap) {
                                val wake = {
                                    if (prefs.screensaverClockOnly) {
                                        onExit()
                                    } else {
                                        asleep = false
                                        // Starts the idle countdown afresh, so it can go back to sleep.
                                        UserInteraction.happened()
                                    }
                                }
                                detectTapGestures(
                                    onTap = if (oneTap) ({ wake() }) else null,
                                    onDoubleTap = if (oneTap) null else ({ wake() }),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

private const val SLEEP_FADE_MS = 600

/** A blank screen shows no system bars, however the app's screens left them on the way out. */
@Composable
private fun HideSystemBars(playerGone: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, playerGone) {
        (view.context as? Activity)?.let { activity ->
            val insets = WindowCompat.getInsetsController(activity.window, view)
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {}
    }
}
