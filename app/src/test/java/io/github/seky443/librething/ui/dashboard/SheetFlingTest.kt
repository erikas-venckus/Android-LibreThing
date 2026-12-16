package io.github.seky443.librething.ui.dashboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetFlingTest {

    private var closed = 0
    private val guard = SheetDragGuard(closeDistance = 100f, closeSpeed = 1000f) { closed++ }

    private fun flung(speed: Float) = runBlocking { guard.onPostFling(Velocity.Zero, Velocity(0f, speed)) }

    @Test
    fun `a fling down from the top closes the sheet`() {
        flung(1500f)
        assertEquals(1, closed)
    }

    @Test
    fun `a fling into the end of a list never moves the sheet`() {
        flung(-3000f)
        assertEquals(0, closed)
    }

    @Test
    fun `a slow fling down is not enough`() {
        flung(300f)
        assertEquals(0, closed)
    }

    @Test
    fun `a long pull down closes the sheet when let go`() {
        guard.onPostScroll(Offset.Zero, Offset(0f, 70f), NestedScrollSource.UserInput)
        guard.onPostScroll(Offset.Zero, Offset(0f, 70f), NestedScrollSource.UserInput)
        flung(0f)
        assertEquals(1, closed)
    }

    @Test
    fun `pulling down and back up again does not close it`() {
        guard.pull(90f)
        guard.pull(-60f)
        guard.release(0f)
        assertEquals(0, closed)
    }

    @Test
    fun `a pull is counted from the next touch`() {
        guard.pull(150f)
        guard.release(0f)
        guard.release(0f)
        assertEquals(1, closed)
    }

    @Test
    fun `a swipe past a slop is sideways only when it is more across than down`() {
        assertTrue(isSidewaysDrag(dx = 40f, dy = 25f, slop = 8f))
        assertTrue(isSidewaysDrag(dx = -40f, dy = 25f, slop = 8f))
        assertFalse(isSidewaysDrag(dx = 20f, dy = 25f, slop = 8f))
        assertFalse(isSidewaysDrag(dx = 5f, dy = 1f, slop = 8f))
    }

    @Test
    fun `closing needs distance or speed`() {
        assertTrue(closesSheet(distance = 120f, speed = 0f, closeDistance = 100f, closeSpeed = 1000f))
        assertTrue(closesSheet(distance = 0f, speed = 1200f, closeDistance = 100f, closeSpeed = 1000f))
        assertFalse(closesSheet(distance = 50f, speed = 500f, closeDistance = 100f, closeSpeed = 1000f))
    }
}
