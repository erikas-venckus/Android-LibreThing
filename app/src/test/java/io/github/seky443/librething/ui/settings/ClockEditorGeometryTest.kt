package io.github.seky443.librething.ui.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import io.github.seky443.librething.data.ClockElement
import io.github.seky443.librething.data.ClockElementType
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockEditorGeometryTest {

    private val canvas = IntSize(120, 240)
    private val grid = IntSize(12, 24)
    private val hour = ClockElement(ClockElementType.HOUR, column = 6, row = 10, sizeSp = 96, visible = true)

    @Test
    fun `a drag goes as far as the finger, in grid steps`() {
        val moved = dragged(hour, Offset(-31f, 52f), canvas, grid)

        assertEquals(3 to 15, moved.column to moved.row)
        assertEquals(hour, dragged(hour, Offset(4f, -4f), canvas, grid))
        assertEquals(0 to 24, dragged(hour, Offset(-999f, 999f), canvas, grid).let { it.column to it.row })
    }

    @Test
    fun `stretching one way leaves the other alone`() {
        val wider = stretched(hour, IntSize(40, 50), Offset(20f, 0f), canvas, grid)

        assertEquals(2f, wider.stretchX, 0.001f)
        assertEquals(1f, wider.stretchY, 0.001f)
        assertEquals(hour, stretched(hour, IntSize(40, 50), Offset(2f, 2f), canvas, grid))
    }
}
