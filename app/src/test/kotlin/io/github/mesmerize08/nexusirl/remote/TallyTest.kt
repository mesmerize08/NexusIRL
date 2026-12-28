package io.github.mesmerize08.nexusirl.remote

import androidx.compose.ui.graphics.Color
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlRgbColor
import io.github.mesmerize08.nexusirl.ui.toComposeColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TallyTest {
    @Test
    fun showAndHide() {
        val tally = Tally()
        assertNull(tally.state.value)
        val bg = RemoteControlRgbColor(red = 220, green = 38, blue = 38)
        val fg = RemoteControlRgbColor(red = 255, green = 255, blue = 255)
        tally.show("ON AIR", bg, fg)
        assertEquals(TallyState("ON AIR", bg, fg), tally.state.value)
        tally.hide()
        assertNull(tally.state.value)
    }

    @Test
    fun colorConversionClampsOutOfRangeChannels() {
        val color = RemoteControlRgbColor(red = 300, green = -10, blue = 128).toComposeColor()
        assertEquals(Color(255, 0, 128), color)
    }
}
