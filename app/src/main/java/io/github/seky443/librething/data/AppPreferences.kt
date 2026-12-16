package io.github.seky443.librething.data

import androidx.annotation.StringRes
import io.github.seky443.librething.R
import io.github.seky443.librething.util.AmbientDarkness

/** Android-side app preferences, distinct from the go-librespot daemon config in [GoLibrespotConfig]. */
data class AppPreferences(
    val keepScreenOn: Boolean = false,
    val holdWakeLock: Boolean = true,
    val quietNotificationEnabled: Boolean = false,
    /** The server stays off; the screensaver starts it as a controller only, and stops it again. */
    val screensaverOnlyModeEnabled: Boolean = false,
    val autostartOnBoot: Boolean = false,
    val volumeSliderEnabled: Boolean = true,
    val volumeSliderLandscapeOnly: Boolean = true,
    val landscapeLeftAlignTrackInfoEnabled: Boolean = true,
    val nerdModeEnabled: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dashboardBackgroundStyle: DashboardBackgroundStyle = DashboardBackgroundStyle.TINTED,
    val fullscreenModeEnabled: Boolean = false,
    /** Evens out the simple dashboard around the camera cutout; see [activeSymmetricDisplayMode]. */
    val symmetricDisplayEnabled: Boolean = false,
    val symmetricDisplayMode: SymmetricDisplayMode = SymmetricDisplayMode.FILL_CUTOUT,
    val autoSleepOnIdleEnabled: Boolean = false,
    val autoSleepIdleDelaySeconds: Int = 30,
    val autoSleepNapModeEnabled: Boolean = false,
    val hideConsoleButtonEnabled: Boolean = false,
    val hideFakeSleepButtonEnabled: Boolean = false,
    /** No disconnect button while the server runs; stopping it moves to the long-press sheets. */
    val hideDisconnectButtonEnabled: Boolean = false,
    val hideQueueButtonEnabled: Boolean = false,
    val hideDevicesButtonEnabled: Boolean = false,
    val hideSearchButtonEnabled: Boolean = false,
    /** Sections combined into one tabbed panel, opened by a long press on a dashboard button;
     * they lose their own buttons. Empty keeps everything separate. */
    val mergedPanelSections: Set<PanelSection> = emptySet(),
    /** While another Connect device holds the playback, the simple dashboard shows it and its
     * controls act on that device. */
    val remoteNowPlayingEnabled: Boolean = false,
    val hideIconRowInLandscapeEnabled: Boolean = true,
    val hideLastSessionLabelInLandscapeEnabled: Boolean = true,
    val landscapeStretchTransportRowEnabled: Boolean = true,
    val autoRestartOnCrashEnabled: Boolean = true,
    val fakeSleepSingleTapWakeEnabled: Boolean = true,
    /** A dim, slowly moving clock on the fake sleep screen. */
    val fakeSleepClockEnabled: Boolean = false,
    val clockLayout: ClockLayout = ClockLayout(),
    /** The screensaver shows just the clock instead of the player with its controls. */
    val screensaverClockOnly: Boolean = false,
    val maskTrackTransitionFlashEnabled: Boolean = true,
    val gestureControlsEnabled: Boolean = false,
    val gestureHapticIntensity: Float = 1f,
    val gestureTransitionShowConsoleEnabled: Boolean = false,
    val gestureTransitionRoundedCoverEnabled: Boolean = true,
    /** The previous and next buttons play the cover transition of a swipe. */
    val skipButtonAnimationEnabled: Boolean = false,
    val gestureControlsFullScreenEnabled: Boolean = false,
    val oledPixelShiftEnabled: Boolean = false,
    val oledCheckerboardDimEnabled: Boolean = false,
    val grayscaleFilterEnabled: Boolean = false,
    val grayscaleFilterStartMinutes: Int = 22 * 60,
    val grayscaleFilterEndMinutes: Int = 6 * 60,
    val redLightFilterEnabled: Boolean = false,
    /** The red light filter comes on while the light sensor reads dark, instead of on its
     * schedule. */
    val redLightInDarkEnabled: Boolean = false,
    /** The room counts as dark below this many lux. */
    val redLightDarkLux: Int = AmbientDarkness.DEFAULT_THRESHOLD_LUX,
    val redLightFilterStartMinutes: Int = 22 * 60,
    val redLightFilterEndMinutes: Int = 6 * 60,
    val autoCheckForUpdatesEnabled: Boolean = true,
    val autoClearCacheEnabled: Boolean = false,
    val autoClearCacheMaxSizeMb: Int = 500,
    /** Previous always goes to the previous track instead of first rewinding a track that's played
     * past a few seconds (sends `allow_seeking: false` to the daemon's `POST /player/prev`). */
    val previousAlwaysSkips: Boolean = false,
) {
    /** [symmetricDisplayMode] while it's in effect, null when switched off or not in fullscreen --
     * with the status bar showing, there's no empty cutout area to even out. */
    val activeSymmetricDisplayMode: SymmetricDisplayMode?
        get() = symmetricDisplayMode.takeIf { fullscreenModeEnabled && symmetricDisplayEnabled }

    /** Where [section]'s button is, read from the merge and hide settings. */
    fun placementOf(section: PanelSection): ButtonPlacement = when {
        section in mergedPanelSections -> ButtonPlacement.PANEL
        section == PanelSection.SEARCH && hideSearchButtonEnabled -> ButtonPlacement.HIDDEN
        section == PanelSection.QUEUE && hideQueueButtonEnabled -> ButtonPlacement.HIDDEN
        section == PanelSection.DEVICES && hideDevicesButtonEnabled -> ButtonPlacement.HIDDEN
        else -> ButtonPlacement.SHOWN
    }

    fun withPlacement(section: PanelSection, placement: ButtonPlacement): AppPreferences {
        val hidden = placement == ButtonPlacement.HIDDEN
        return copy(
            mergedPanelSections = if (placement == ButtonPlacement.PANEL) mergedPanelSections + section else mergedPanelSections - section,
            hideSearchButtonEnabled = if (section == PanelSection.SEARCH) hidden else hideSearchButtonEnabled,
            hideQueueButtonEnabled = if (section == PanelSection.QUEUE) hidden else hideQueueButtonEnabled,
            hideDevicesButtonEnabled = if (section == PanelSection.DEVICES) hidden else hideDevicesButtonEnabled,
        )
    }
}

enum class ThemeMode(val wireValue: String, @param:StringRes val labelRes: Int) {
    SYSTEM("system", R.string.theme_mode_system),
    LIGHT("light", R.string.theme_mode_light),
    DARK("dark", R.string.theme_mode_dark),
    ;

    companion object {
        fun fromWireValue(value: String): ThemeMode = entries.firstOrNull { it.wireValue == value } ?: SYSTEM
    }
}

/** A part of the simple dashboard's sheets that can go into the combined panel, in tab order. */
enum class PanelSection(val wireValue: String, @param:StringRes val labelRes: Int) {
    SEARCH("search", R.string.panel_section_search),
    QUEUE("queue", R.string.panel_section_queue),
    PLAYLISTS("playlists", R.string.panel_section_playlists),
    DEVICES("devices", R.string.panel_section_devices),
    ;

    companion object {
        /** Keeps declaration order whatever order [values] come in; unknown ones are ignored. */
        fun fromWireValues(values: Set<String>): Set<PanelSection> = entries.filterTo(LinkedHashSet()) { it.wireValue in values }
    }
}

/** Where a main screen button's function lives: its own button, the combined panel, or nowhere
 * on screen (still reachable by long press). */
enum class ButtonPlacement(@param:StringRes val labelRes: Int) {
    SHOWN(R.string.placement_shown),
    PANEL(R.string.placement_panel),
    HIDDEN(R.string.placement_hidden),
}

/** How symmetric display treats the two sides of the screen facing the camera cutout. */
enum class SymmetricDisplayMode(val wireValue: String, @param:StringRes val labelRes: Int) {
    /** Content may use the cutout area, with the same margin on both sides. */
    FILL_CUTOUT("fill_cutout", R.string.symmetric_display_fill_cutout),

    /** The cutout area stays empty and the opposite side gets an equally large empty strip. */
    MIRROR_CUTOUT("mirror_cutout", R.string.symmetric_display_mirror_cutout),
    ;

    companion object {
        fun fromWireValue(value: String): SymmetricDisplayMode = entries.firstOrNull { it.wireValue == value } ?: FILL_CUTOUT
    }
}

/** Simplified Dashboard's page background -- see [SimpleDashboardScreen]. */
enum class DashboardBackgroundStyle(val wireValue: String, @param:StringRes val labelRes: Int) {
    /** Theme colors lightly tinted by the current track's album-art accent. */
    TINTED("tinted", R.string.dashboard_background_tinted),

    /** Pure black regardless of album art -- for OLED burn-in protection. */
    OLED_BLACK("oled_black", R.string.dashboard_background_oled_black),

    /** The album art itself, heavily blurred and darkened, filling the page. */
    BLURRED_COVER("blurred_cover", R.string.dashboard_background_blurred_cover),
    ;

    companion object {
        fun fromWireValue(value: String): DashboardBackgroundStyle = entries.firstOrNull { it.wireValue == value } ?: TINTED
    }
}
