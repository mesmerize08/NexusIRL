// Port of the frame timer's presentation time stamps (makePresentationTimeStamp and handleFrameTimer
// in Moblin/Media/HaishinKit/Media/Video/VideoUnit.swift) @97e26d2.
package io.github.mesmerize08.nexusirl.media.pipeline

import kotlin.math.abs

/**
 * Output times on a fixed grid of `start + counter × interval`, whatever the camera's own timing.
 * Normally each tick moves the grid by one frame time. When the grid is more than [driftLimitNanos]
 * from the clock, an early tick repeats the previous time, and a late tick moves the grid by as many
 * extra whole frames as fit in the gap, at least one. [onAdjust] gets the grid time before the
 * adjustment and the clock time, which upstream logs.
 *
 * Upstream moves a late grid by only one extra frame per tick. That never caught up on a phone that
 * kept missing ticks, and the video timestamps ended up seconds away from the sound.
 */
class FrameClock(
    private val intervalNanos: Long,
    private val driftLimitNanos: Long = DRIFT_LIMIT_NANOS,
    private val onAdjust: (calculatedNanos: Long, clockNanos: Long) -> Unit = { _, _ -> },
) {
    private var start: Long? = null
    private var counter = 0L

    /** The time for the next output frame, given the current [clockNanos]. */
    fun next(clockNanos: Long): Long {
        val start = start ?: run {
            start = clockNanos
            counter = 0
            return clockNanos
        }
        counter += 1
        var time = start + counter * intervalNanos
        val delta = time - clockNanos
        if (abs(delta) > driftLimitNanos) {
            onAdjust(time, clockNanos)
            counter += if (delta > 0) -1 else (-delta / intervalNanos).coerceAtLeast(1)
            time = start + counter * intervalNanos
        }
        return time
    }

    companion object {
        /** Upstream `deltaLimit`: 30 ms. */
        const val DRIFT_LIMIT_NANOS = 30_000_000L
    }
}
