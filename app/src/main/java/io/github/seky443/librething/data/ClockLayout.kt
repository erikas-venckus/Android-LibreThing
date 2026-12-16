package io.github.seky443.librething.data

import androidx.annotation.StringRes
import io.github.seky443.librething.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A part of the fake sleep clock that can be placed on its own. Those with a time pattern are
 * read off the clock; the others are filled in from what the device and the player know. */
enum class ClockElementType(
    @param:StringRes val labelRes: Int,
    val pattern24Hour: String? = null,
    val pattern12Hour: String? = pattern24Hour,
) {
    HOUR(R.string.clock_element_hour, "HH", "h"),
    MINUTE(R.string.clock_element_minute, "mm"),
    DATE(R.string.clock_element_date, "M/d"),
    WEEKDAY(R.string.clock_element_weekday, "EEEE"),
    SECOND(R.string.clock_element_second, "ss"),
    COLON(R.string.clock_element_colon, "':'"),
    AM_PM(R.string.clock_element_am_pm, "a"),
    FULL_DATE(R.string.clock_element_full_date, "yyyy/MM/dd"),
    BATTERY(R.string.clock_element_battery),
    TRACK(R.string.clock_element_track),
    ARTIST(R.string.clock_element_artist),
    NEXT_ALARM(R.string.clock_element_next_alarm),
    TEXT(R.string.clock_element_text),
}

/** Where and how large one element is. [column] and [row] are the grid point its centre sits on. */
@Serializable
data class ClockElement(
    val type: ClockElementType,
    val column: Int,
    val row: Int,
    /** The base text size; [stretchX] and [stretchY] pull the characters from there. */
    val sizeSp: Int,
    val visible: Boolean,
    val stretchX: Float = 1f,
    val stretchY: Float = 1f,
)

/** The user's arrangement of the fake sleep clock: one for portrait and a separate one for
 * landscape, sharing the font and the custom text. Grid points are fractions of the screen. */
@Serializable
data class ClockLayout(
    /** A downloaded Google Fonts family, or null for the system's thin face. */
    val fontFamily: String? = null,
    /** What the [ClockElementType.TEXT] element says. */
    val text: String = "",
    /** The portrait arrangement. */
    val elements: List<ClockElement> = DEFAULT_ELEMENTS,
    val landscapeElements: List<ClockElement> = DEFAULT_LANDSCAPE_ELEMENTS,
) {
    fun elements(landscape: Boolean): List<ClockElement> = if (landscape) landscapeElements else elements

    fun element(type: ClockElementType, landscape: Boolean = false): ClockElement =
        elements(landscape).first { it.type == type }

    /** This layout with [element] in place of the one of its type in one orientation, kept within
     * the limits. */
    fun with(element: ClockElement, landscape: Boolean = false): ClockLayout {
        val changed = elements(landscape).map { if (it.type == element.type) element.clamped(landscape) else it }
        return if (landscape) copy(landscapeElements = changed) else copy(elements = changed)
    }

    /** This layout with one orientation back to how it started. */
    fun reset(landscape: Boolean): ClockLayout =
        if (landscape) copy(landscapeElements = DEFAULT_LANDSCAPE_ELEMENTS) else copy(elements = DEFAULT_ELEMENTS)

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        /** Grid steps across and down; the long edge gets twice as many. */
        fun columns(landscape: Boolean) = if (landscape) LONG_STEPS else SHORT_STEPS
        fun rows(landscape: Boolean) = if (landscape) SHORT_STEPS else LONG_STEPS

        private const val SHORT_STEPS = 12
        private const val LONG_STEPS = 24
        const val MIN_SIZE_SP = 14
        const val MAX_SIZE_SP = 160
        const val MAX_TEXT_LENGTH = 60
        const val MIN_STRETCH = 0.2f
        const val MAX_STRETCH = 6f

        private val DEFAULT_ELEMENTS = listOf(
            ClockElement(ClockElementType.HOUR, column = 6, row = 10, sizeSp = 96, visible = true),
            ClockElement(ClockElementType.MINUTE, column = 6, row = 14, sizeSp = 96, visible = true),
            ClockElement(ClockElementType.DATE, column = 6, row = 18, sizeSp = 22, visible = false),
            ClockElement(ClockElementType.WEEKDAY, column = 6, row = 17, sizeSp = 22, visible = false),
            hidden(ClockElementType.SECOND, column = 10, row = 14, sizeSp = 28),
            hidden(ClockElementType.COLON, column = 6, row = 12, sizeSp = 72),
            hidden(ClockElementType.AM_PM, column = 10, row = 10, sizeSp = 22),
            hidden(ClockElementType.FULL_DATE, column = 6, row = 7, sizeSp = 22),
            hidden(ClockElementType.BATTERY, column = 6, row = 21, sizeSp = 18),
            hidden(ClockElementType.TRACK, column = 6, row = 19, sizeSp = 20),
            hidden(ClockElementType.ARTIST, column = 6, row = 20, sizeSp = 16),
            hidden(ClockElementType.NEXT_ALARM, column = 6, row = 5, sizeSp = 18),
            hidden(ClockElementType.TEXT, column = 6, row = 3, sizeSp = 24),
        )

        private val DEFAULT_LANDSCAPE_ELEMENTS = listOf(
            ClockElement(ClockElementType.HOUR, column = 8, row = 6, sizeSp = 110, visible = true),
            ClockElement(ClockElementType.MINUTE, column = 16, row = 6, sizeSp = 110, visible = true),
            hidden(ClockElementType.DATE, column = 12, row = 9, sizeSp = 22),
            hidden(ClockElementType.WEEKDAY, column = 12, row = 8, sizeSp = 22),
            hidden(ClockElementType.SECOND, column = 21, row = 7, sizeSp = 28),
            hidden(ClockElementType.COLON, column = 12, row = 6, sizeSp = 96),
            hidden(ClockElementType.AM_PM, column = 21, row = 5, sizeSp = 22),
            hidden(ClockElementType.FULL_DATE, column = 12, row = 3, sizeSp = 22),
            hidden(ClockElementType.BATTERY, column = 21, row = 1, sizeSp = 18),
            hidden(ClockElementType.TRACK, column = 12, row = 10, sizeSp = 20),
            hidden(ClockElementType.ARTIST, column = 12, row = 11, sizeSp = 16),
            hidden(ClockElementType.NEXT_ALARM, column = 3, row = 1, sizeSp = 18),
            hidden(ClockElementType.TEXT, column = 12, row = 1, sizeSp = 24),
        )

        private fun hidden(type: ClockElementType, column: Int, row: Int, sizeSp: Int) =
            ClockElement(type, column, row, sizeSp, visible = false)

        private val json = Json { ignoreUnknownKeys = true }

        /** What [encode] wrote; anything unreadable gives the default, and each type ends up
         * present exactly once. */
        fun decode(value: String?): ClockLayout {
            val stored = value?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: return ClockLayout()
            return stored.copy(
                text = stored.text.take(MAX_TEXT_LENGTH),
                elements = repaired(stored.elements, DEFAULT_ELEMENTS, landscape = false),
                landscapeElements = repaired(stored.landscapeElements, DEFAULT_LANDSCAPE_ELEMENTS, landscape = true),
            )
        }

        private fun stretch(value: Float) = if (value.isFinite()) value.coerceIn(MIN_STRETCH, MAX_STRETCH) else 1f

        private fun repaired(stored: List<ClockElement>, defaults: List<ClockElement>, landscape: Boolean) =
            defaults.map { fallback -> (stored.firstOrNull { it.type == fallback.type } ?: fallback).clamped(landscape) }

        private fun ClockElement.clamped(landscape: Boolean) = copy(
            column = column.coerceIn(0, columns(landscape)),
            row = row.coerceIn(0, rows(landscape)),
            sizeSp = sizeSp.coerceIn(MIN_SIZE_SP, MAX_SIZE_SP),
            stretchX = stretch(stretchX),
            stretchY = stretch(stretchY),
        )
    }
}
