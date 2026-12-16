package io.github.seky443.librething.ui.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipAnimationTest {

    @Test
    fun `previous a few seconds into a track only rewinds it`() {
        assertTrue(previousOnlyRewinds(positionMs = 3001, alwaysSkips = false))
    }

    @Test
    fun `previous right at the start leaves the track`() {
        assertFalse(previousOnlyRewinds(positionMs = 3000, alwaysSkips = false))
    }

    @Test
    fun `previous always leaves the track when set to`() {
        assertFalse(previousOnlyRewinds(positionMs = 60_000, alwaysSkips = true))
    }
}
