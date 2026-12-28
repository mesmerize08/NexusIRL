// Port of Moblin/View/Stream/TallyView.swift @15eeacd.
package io.github.mesmerize08.nexusirl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mesmerize08.nexusirl.remote.TallyState
import io.github.mesmerize08.nexusirl.remotecontrol.RemoteControlRgbColor

internal fun RemoteControlRgbColor.toComposeColor(): Color = Color(
    red = red.coerceIn(0, 255),
    green = green.coerceIn(0, 255),
    blue = blue.coerceIn(0, 255),
)

/**
 * Draws the remote control tally border and optional top label over the camera preview without
 * consuming touch input (upstream `TallyView`).
 */
@Composable
fun TallyOverlay(tally: TallyState?, modifier: Modifier = Modifier) {
    if (tally == null) {
        return
    }
    val background = tally.background.toComposeColor()
    val foreground = tally.foreground.toComposeColor()
    Box(modifier = modifier.fillMaxSize().border(4.dp, background)) {
        if (tally.message.isNotEmpty()) {
            Text(
                text = tally.message,
                color = foreground,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .background(background)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}
