package com.huijui.sunext.edition.core.ui.effect

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Pure timing rules shared by finite transitions, continuous effects and tests. */
internal object HuiMotionPolicy {
    fun speed(raw: Float): Float = if (raw.isFinite()) raw.coerceIn(0.4f, 2.5f) else 1f

    fun duration(baseMs: Int, rawSpeed: Float, disabled: Boolean): Int {
        if (disabled || baseMs <= 0) return 0
        return (baseMs / speed(rawSpeed)).toInt().coerceIn(1, 60_000)
    }

    fun canAnimate(started: Boolean, disabled: Boolean, systemScale: Float): Boolean =
        started && !disabled && systemScale.isFinite() && systemScale > 0f

    /** A frame gap after pause must not cause a large phase jump on resume. */
    fun advance(playTimeNanos: Long, deltaNanos: Long, rawSpeed: Float, systemScale: Float): Long {
        if (!canAnimate(true, false, systemScale)) return playTimeNanos
        val delta = deltaNanos.coerceIn(0L, 100_000_000L).toDouble() * speed(rawSpeed) / systemScale
        return (playTimeNanos.toDouble() + delta).coerceAtMost(Long.MAX_VALUE.toDouble() - 1024).toLong()
    }
}

/** Keeps phase across background pauses without counting the time spent offscreen. */
internal class PausableMotionTimeline {
    var playTimeNanos: Long = 0L
        private set
    private var previousFrame: Long? = null

    fun resume() { previousFrame = null }

    fun frame(now: Long, speed: Float, systemScale: Float): Long {
        val previous = previousFrame
        previousFrame = now
        if (previous != null) playTimeNanos = HuiMotionPolicy.advance(playTimeNanos, now - previous, speed, systemScale)
        return playTimeNanos
    }
}


/** Suspension and cancellation are explicit so a zero duration scale cannot spin. */
internal suspend fun runPausableMotionFrames(
    timeline: PausableMotionTimeline,
    speed: Float,
    disabled: () -> Boolean,
    systemScale: () -> Float,
    nextFrame: suspend () -> Long,
    onPlayTime: (Long) -> Unit
) {
    timeline.resume()
    while (true) {
        currentCoroutineContext().ensureActive()
        if (!HuiMotionPolicy.canAnimate(true, disabled(), systemScale())) return
        val frame = nextFrame()
        currentCoroutineContext().ensureActive()
        val scale = systemScale()
        if (!HuiMotionPolicy.canAnimate(true, disabled(), scale)) return
        onPlayTime(timeline.frame(frame, speed, scale))
    }
}
