// Port of Moblin/Various/Model/ModelTally.swift @15eeacd.
package io.github.mesmerize08.nexusirl.remote

import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlRgbColor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Active tally indicator state shown over the camera preview (upstream `TallyState`). */
data class TallyState(val message: String, val background: RemoteControlRgbColor, val foreground: RemoteControlRgbColor)

/** Holds the current tally state driven by remote control (upstream `Tally`). */
class Tally {
    private val mutableState = MutableStateFlow<TallyState?>(null)
    val state: StateFlow<TallyState?> = mutableState

    fun show(message: String, background: RemoteControlRgbColor, foreground: RemoteControlRgbColor) {
        mutableState.value = TallyState(message, background, foreground)
    }

    fun hide() {
        mutableState.value = null
    }
}
