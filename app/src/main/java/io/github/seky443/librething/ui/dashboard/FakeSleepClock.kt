package io.github.seky443.librething.ui.dashboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextClock
import android.widget.TextView
import io.github.seky443.librething.data.AppPreferences
import io.github.seky443.librething.data.ClockElement
import io.github.seky443.librething.data.ClockLayout
import io.github.seky443.librething.ui.navigation.isWithinSchedule
import io.github.seky443.librething.util.AmbientDarkness
import io.github.seky443.librething.util.GoogleFonts
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MOVE_INTERVAL_MS = 60_000L
private const val WIDGET_REFRESH_MS = 2_000L

// The ring of small shifts the arrangement steps round, one a minute: about the width of a thin
// stroke, so pixels get a rest without the clock visibly jumping.
private val SHIFTS_DP = listOf(0 to 0, 3 to 0, 3 to 3, 0 to 3, -3 to 3, -3 to 0, -3 to -3, 0 to -3, 3 to -3)

private val CLOCK_COLOR = Color.rgb(150, 150, 150)
// What the red light filter makes of the grey: its brightness, in the red channel only.
private val RED_LIGHT_COLOR = Color.rgb(150, 0, 0)

/**
 * A dim clock covering a black screen -- the fake sleep overlay's or the screensaver's -- arranged
 * and coloured as [prefs] say. OLED burn-in protection is built in: it is grey, thin unless another
 * font was chosen, and the whole arrangement shifts a little every minute. With checkerboard
 * dimming only every other pixel is lit, the halves swapping at each move. The app's red light
 * filter turns it red, on whichever trigger the filter has.
 *
 * Plain views, as the overlay requires; [TextClock] keeps the text current and follows the
 * system's 12/24-hour setting.
 */
internal fun fakeSleepClock(context: Context, prefs: AppPreferences): View = ClockFace(
    context = context,
    arrangement = prefs.clockLayout,
    checkerboard = prefs.oledCheckerboardDimEnabled,
    redBelowLux = prefs.redLightDarkLux.takeIf { prefs.redLightFilterEnabled && prefs.redLightInDarkEnabled },
    redOnSchedule = if (prefs.redLightFilterEnabled && !prefs.redLightInDarkEnabled) {
        { isWithinSchedule(prefs.redLightFilterStartMinutes, prefs.redLightFilterEndMinutes) }
    } else {
        null
    },
)

private class ClockFace(
    context: Context,
    private val arrangement: ClockLayout,
    private val checkerboard: Boolean,
    private val redBelowLux: Int?,
    private val redOnSchedule: (() -> Boolean)?,
) : FrameLayout(context) {

    private class Part(val element: ClockElement, val landscape: Boolean, val view: TextView)

    /** The visible parts of both orientations; only those of the current one are given room. */
    private val parts: List<Part>
    private var landscape = false
    private var phase = 0
    private var moved = false

    private val move = object : Runnable {
        override fun run() {
            drift()
            if (checkerboard) {
                parts.forEach { part ->
                    part.view.paint.shader = checkerboardShader(phase, color)
                    part.view.invalidate()
                }
                phase = 1 - phase
            }
            postDelayed(this, MOVE_INTERVAL_MS)
        }
    }

    /** Keeps the parts that aren't read off the clock current. */
    private val refresh = object : Runnable {
        override fun run() {
            redOnSchedule?.let { active ->
                val wanted = if (active()) RED_LIGHT_COLOR else CLOCK_COLOR
                if (wanted != color) applyColor(wanted)
            }
            parts.forEach { part ->
                val element = part.element
                val view = part.view
                if (element.type.pattern24Hour == null) {
                    val text = clockWidgetText(context, element.type, arrangement)
                    // Only on change: setting the same text would still redo the layout.
                    if (view.text.toString() != text) view.text = text
                }
            }
            postDelayed(this, WIDGET_REFRESH_MS)
        }
    }

    init {
        val face = arrangement.fontFamily?.let { GoogleFonts.typeface(context, it) }
            ?: Typeface.create("sans-serif-thin", Typeface.NORMAL)
        parts = listOf(false, true).flatMap { forLandscape ->
            arrangement.elements(forLandscape).filter { it.visible }.map { it to forLandscape }
        }.map { (element, forLandscape) ->
            val view = if (element.type.pattern24Hour != null) {
                TextClock(context).apply {
                    format12Hour = element.type.pattern12Hour
                    format24Hour = element.type.pattern24Hour
                }
            } else {
                TextView(context).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            }
            view.apply {
                // Height by the text size, width by the horizontal scale: drawn at the final
                // size, so it stays sharp and the checkerboard stays per pixel.
                textSize = element.sizeSp * element.stretchY
                textScaleX = element.stretchX / element.stretchY
                // Too wide for the screen means cut off, never a second line.
                maxLines = 1
                setHorizontallyScrolling(element.type.pattern24Hour != null)
                typeface = face
                setTextColor(CLOCK_COLOR)
            }
            addView(view, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            Part(element, forLandscape, view)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top
        val turned = landscape != width > height
        landscape = width > height
        parts.forEach { part ->
            val view = part.view
            if (part.landscape != landscape) {
                view.layout(0, 0, 0, 0)
                return@forEach
            }
            val x = width * part.element.column / ClockLayout.columns(landscape) - view.measuredWidth / 2
            val y = height * part.element.row / ClockLayout.rows(landscape) - view.measuredHeight / 2
            // Wholly on screen, even when placed on the edge.
            val clampedX = x.coerceIn(0, max(0, width - view.measuredWidth))
            val clampedY = y.coerceIn(0, max(0, height - view.measuredHeight))
            view.layout(clampedX, clampedY, clampedX + view.measuredWidth, clampedY + view.measuredHeight)
        }
        // The first move needs the sizes, so it waits for the first layout. After a rotation the
        // old shift may not fit the new arrangement.
        if (!moved) {
            moved = true
            move.run()
        } else if (turned) {
            drift()
        }
    }

    /** Moves the whole arrangement to the next small shift that keeps every part on screen. */
    private fun drift() {
        val shown = parts.filter { it.landscape == landscape }.map { it.view }
        if (shown.isEmpty()) return
        val density = resources.displayMetrics.density
        val (x, y) = SHIFTS_DP[step++ % SHIFTS_DP.size]
        fun within(shiftDp: Int, roomBefore: Int, roomAfter: Int): Float =
            (shiftDp * density).coerceIn(-max(0, roomBefore).toFloat(), max(0, roomAfter).toFloat())
        translationX = within(x, shown.minOf { it.left }, width - shown.maxOf { it.right })
        translationY = within(y, shown.minOf { it.top }, height - shown.maxOf { it.bottom })
    }

    private var step = 0
    private var color = CLOCK_COLOR
    private var stopWatchingLight: (() -> Unit)? = null

    private fun applyColor(newColor: Int) {
        color = newColor
        parts.forEach { part ->
            part.view.setTextColor(color)
            // The checkerboard draws with its own colour, so it has to be remade.
            if (checkerboard) part.view.paint.shader = checkerboardShader(phase, color)
            part.view.invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh.run()
        redBelowLux?.let { threshold ->
            stopWatchingLight = AmbientDarkness.watch(context, threshold) { dark ->
                applyColor(if (dark) RED_LIGHT_COLOR else CLOCK_COLOR)
            }
        }
        if (moved) post(move)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(move)
        removeCallbacks(refresh)
        stopWatchingLight?.invoke()
        stopWatchingLight = null
        super.onDetachedFromWindow()
    }
}

/** The clock's colour on every other pixel; [phase] picks which half. */
private fun checkerboardShader(phase: Int, color: Int): Shader {
    val pixels = IntArray(4) { if ((it % 2 + it / 2) % 2 == phase) color else Color.TRANSPARENT }
    val tile = Bitmap.createBitmap(pixels, 2, 2, Bitmap.Config.ARGB_8888)
    return BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
}
