package io.github.seky443.librething.ui.dashboard

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.seky443.librething.data.PanelSection

/** What the dashboard asks of a restricted screensaver (see below). */
internal interface ScreensaverHost {
    /** Leaves the screensaver for the app itself. */
    fun openApp()
}

/** True anywhere in the screensaver, where the system takes swipes before the app sees them. */
internal val LocalInScreensaver = staticCompositionLocalOf { false }

/** Non-null while the dashboard is the screensaver of Android 12 or older, whose window isn't an
 * activity's: it can't open further windows (no dialogs or modal sheets) and has no keyboard.
 * Newer versions host the whole app, with this null. */
internal val LocalScreensaverHost = staticCompositionLocalOf<ScreensaverHost?> { null }

/** The panel tabs the screensaver can show: searching needs a keyboard, so its place goes to the
 * playlists, which only need tapping. */
internal fun screensaverSections(sections: List<PanelSection>): List<PanelSection> =
    sections.map { if (it == PanelSection.SEARCH) PanelSection.PLAYLISTS else it }.distinct()
