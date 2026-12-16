package io.github.seky443.librething.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppPreferencesTest {

    @Test
    fun `merged sections keep tab order and skip unknown values`() {
        val sections = PanelSection.fromWireValues(setOf("devices", "gone", "search"))

        assertEquals(listOf(PanelSection.SEARCH, PanelSection.DEVICES), sections.toList())
    }

    @Test
    fun `symmetric display only applies when switched on in fullscreen`() {
        val on = AppPreferences(fullscreenModeEnabled = true, symmetricDisplayEnabled = true)

        assertEquals(SymmetricDisplayMode.FILL_CUTOUT, on.activeSymmetricDisplayMode)
        assertNull(on.copy(fullscreenModeEnabled = false).activeSymmetricDisplayMode)
        assertNull(on.copy(symmetricDisplayEnabled = false).activeSymmetricDisplayMode)
    }

    @Test
    fun `each button has exactly one placement`() {
        val hidden = AppPreferences().withPlacement(PanelSection.QUEUE, ButtonPlacement.HIDDEN)
        val panel = hidden.withPlacement(PanelSection.QUEUE, ButtonPlacement.PANEL)

        assertEquals(ButtonPlacement.HIDDEN, hidden.placementOf(PanelSection.QUEUE))
        assertEquals(ButtonPlacement.PANEL, panel.placementOf(PanelSection.QUEUE))
        assertEquals(false, panel.hideQueueButtonEnabled)
        assertEquals(AppPreferences(), panel.withPlacement(PanelSection.QUEUE, ButtonPlacement.SHOWN))
        assertEquals(ButtonPlacement.SHOWN, panel.placementOf(PanelSection.SEARCH))
    }
}
