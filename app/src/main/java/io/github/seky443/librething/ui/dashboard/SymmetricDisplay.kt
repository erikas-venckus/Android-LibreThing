package io.github.seky443.librething.ui.dashboard

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import io.github.seky443.librething.data.SymmetricDisplayMode

/**
 * The space around the simple dashboard's content that comes from the screen itself, before the
 * dashboard's own margins. Without symmetric display ([symmetry] null) that's the horizontal safe
 * area, plus the larger of the two system bars on both top and bottom. With it, both sides of each
 * axis get the same strip: none, so content may use the camera cutout area, or the cutout's own
 * size mirrored onto the opposite side -- top/bottom in portrait, left/right in landscape.
 */
@Composable
internal fun Modifier.screenEdgeInsets(symmetry: SymmetricDisplayMode?): Modifier = when (symmetry) {
    null -> {
        // Status bar and gesture-nav insets aren't the same size (status bar is taller), so
        // matching them 1:1 via plain safeDrawingPadding() left a visibly bigger gap above the
        // cover art than below the bottom buttons. Padding both sides by the larger of the two
        // instead makes the top/bottom gaps read as equal.
        val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(vertical = maxOf(statusBarInset, navigationBarInset))
    }
    SymmetricDisplayMode.FILL_CUTOUT -> this
    SymmetricDisplayMode.MIRROR_CUTOUT -> {
        val cutout = WindowInsets.displayCutout.asPaddingValues()
        val layoutDirection = LocalLayoutDirection.current
        padding(
            horizontal = maxOf(cutout.calculateLeftPadding(layoutDirection), cutout.calculateRightPadding(layoutDirection)),
            vertical = maxOf(cutout.calculateTopPadding(), cutout.calculateBottomPadding()),
        )
    }
}

/**
 * Before Android 15 a fullscreen window is letterboxed beside the camera cutout, and the system
 * consumes that area's insets. Symmetric display lays the area out itself, so while [active] this
 * lets the window draw there (Android 15+ always does, so nothing changes on it).
 *
 * @return true while the window is changed: any other screen in it then has to keep clear of the
 * cutout and the keyboard itself.
 */
@Composable
internal fun drawIntoCutoutEffect(active: Boolean): Boolean {
    val applies = active &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM
    val view = LocalView.current
    DisposableEffect(applies) {
        if (!applies) return@DisposableEffect onDispose {}
        val window = (view.context as Activity).window
        val previousCutoutMode = window.attributes.layoutInDisplayCutoutMode
        val previousSoftInputMode = window.attributes.softInputMode
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            // Needed for the keyboard to be reported as an inset once the window stops fitting
            // the system's own.
            @Suppress("DEPRECATION")
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        onDispose {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = previousCutoutMode
                softInputMode = previousSoftInputMode
            }
        }
    }
    return applies
}
