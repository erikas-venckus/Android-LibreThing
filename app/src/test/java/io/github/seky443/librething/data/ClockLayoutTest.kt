package io.github.seky443.librething.data

import io.github.seky443.librething.util.AmbientDarkness
import io.github.seky443.librething.util.GoogleFonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockLayoutTest {

    @Test
    fun `a saved arrangement reads back as it was`() {
        val default = ClockLayout()
        val changed = default.copy(fontFamily = "Bebas Neue")
            .with(default.element(ClockElementType.DATE).copy(column = 2, row = 3, visible = true))

        assertEquals(changed, ClockLayout.decode(changed.encode()))
    }

    @Test
    fun `unreadable or out of range values are repaired`() {
        assertEquals(ClockLayout(), ClockLayout.decode(null))
        assertEquals(ClockLayout(), ClockLayout.decode("not json"))
        val wild = """{"elements":[{"type":"HOUR","column":99,"row":-4,"sizeSp":9999,"visible":true}]}"""
        val layout = ClockLayout.decode(wild)

        assertEquals(ClockElementType.entries, layout.elements.map { it.type })
        val hour = layout.element(ClockElementType.HOUR)
        assertEquals(listOf(ClockLayout.columns(false), 0, ClockLayout.MAX_SIZE_SP), listOf(hour.column, hour.row, hour.sizeSp))
    }

    @Test
    fun `an arrangement saved before newer widgets existed gets them switched off`() {
        val old = """{"elements":[{"type":"HOUR","column":3,"row":4,"sizeSp":80,"visible":true}]}"""
        val layout = ClockLayout.decode(old)

        assertEquals(3, layout.element(ClockElementType.HOUR).column)
        assertFalse(layout.element(ClockElementType.BATTERY).visible)
        assertFalse(layout.element(ClockElementType.TEXT).visible)
    }

    @Test
    fun `portrait and landscape are arranged separately`() {
        val default = ClockLayout()
        val moved = default.with(default.element(ClockElementType.HOUR, landscape = true).copy(column = 20), landscape = true)

        assertEquals(20, moved.element(ClockElementType.HOUR, landscape = true).column)
        assertEquals(default.elements, moved.elements)
        assertEquals(moved, ClockLayout.decode(moved.encode()))
        assertEquals(default, moved.reset(landscape = true))
    }

    @Test
    fun `stretching is saved and kept within limits`() {
        val default = ClockLayout()
        val hour = default.element(ClockElementType.HOUR)
        val stretched = default.with(hour.copy(stretchX = 2.5f, stretchY = 99f))

        assertEquals(2.5f, stretched.element(ClockElementType.HOUR).stretchX)
        assertEquals(ClockLayout.MAX_STRETCH, stretched.element(ClockElementType.HOUR).stretchY)
        assertEquals(stretched, ClockLayout.decode(stretched.encode()))
        assertEquals(1f, default.with(hour.copy(stretchX = Float.NaN)).element(ClockElementType.HOUR).stretchX)
    }

    @Test
    fun `darkness starts below the threshold and ends only well above it`() {
        assertTrue(AmbientDarkness.isDark(2f, wasDark = false, thresholdLux = 8))
        assertFalse(AmbientDarkness.isDark(15f, wasDark = false, thresholdLux = 8))
        assertTrue(AmbientDarkness.isDark(15f, wasDark = true, thresholdLux = 8))
        assertFalse(AmbientDarkness.isDark(40f, wasDark = true, thresholdLux = 8))
        assertTrue(AmbientDarkness.isDark(40f, wasDark = false, thresholdLux = 50))
        assertEquals(6, AmbientDarkness.brightAbove(1))
    }

    @Test
    fun `font names are limited to what families are made of`() {
        assertTrue(GoogleFonts.isValidName("Press Start 2P"))
        listOf("", " Roboto", "../etc", "Roboto&text=x", "a/b").forEach { assertFalse(it, GoogleFonts.isValidName(it)) }
    }

    @Test
    fun `only a font file on google's font host is taken from the stylesheet`() {
        val css = "src: url(https://fonts.gstatic.com/s/x/v1/abc.ttf) format('truetype');"

        assertEquals("https://fonts.gstatic.com/s/x/v1/abc.ttf", GoogleFonts.fontUrlIn(css))
        assertNull(GoogleFonts.fontUrlIn("src: url(https://example.com/abc.ttf)"))
        assertNull(GoogleFonts.fontUrlIn("src: url(http://fonts.gstatic.com/s/abc.ttf)"))
    }
}
