package com.huijui.sunext.edition.core.ui.effect

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HuiMotionPolicyTest {
    @Test fun noneAndZeroDurationAreImmediate() {
        assertEquals(0, HuiMotionPolicy.duration(420, 1f, true))
        assertEquals(0, HuiMotionPolicy.duration(0, 1f, false))
        assertEquals(0, HuiMotionPolicy.duration(-40, 1f, false))
    }

    @Test fun speedScalesFiniteAndLongAmbientAnimationsWithoutThreeSecondCap() {
        assertEquals(210, HuiMotionPolicy.duration(420, 2f, false))
        assertEquals(840, HuiMotionPolicy.duration(420, 0.5f, false))
        assertEquals(12_000, HuiMotionPolicy.duration(12_000, 1f, false))
        assertEquals(1f, HuiMotionPolicy.speed(Float.NaN), 0f)
        assertEquals(1f, HuiMotionPolicy.speed(Float.POSITIVE_INFINITY), 0f)
    }

    @Test fun disabledOrStoppedLoopsMustNeverScheduleFrames() {
        assertFalse(HuiMotionPolicy.canAnimate(false, false, 1f))
        assertFalse(HuiMotionPolicy.canAnimate(true, true, 1f))
        assertFalse(HuiMotionPolicy.canAnimate(true, false, 0f))
        assertFalse(HuiMotionPolicy.canAnimate(true, false, Float.NaN))
        assertFalse(HuiMotionPolicy.canAnimate(true, false, -1f))
        assertTrue(HuiMotionPolicy.canAnimate(true, false, 1f))
    }

    @Test fun continuousPlaybackHonorsSpeedAndSystemDurationScale() {
        assertEquals(20_000_000, HuiMotionPolicy.advance(0, 10_000_000, 2f, 1f))
        assertEquals(5_000_000, HuiMotionPolicy.advance(0, 10_000_000, 1f, 2f))
        assertEquals(90, HuiMotionPolicy.advance(90, 10_000_000, 1f, 0f))
    }

    @Test fun resumeRetainsPhaseAndExcludesBackgroundTime() {
        val timeline = PausableMotionTimeline()
        assertEquals(0, timeline.frame(10_000_000, 1f, 1f))
        assertEquals(10_000_000, timeline.frame(20_000_000, 1f, 1f))
        timeline.resume()
        assertEquals(10_000_000, timeline.frame(60_000_000_000, 1f, 1f))
        assertEquals(20_000_000, timeline.frame(60_010_000_000, 1f, 1f))
    }

    @Test fun badFrameTimesCannotReverseOrOverflowPlayback() {
        val timeline = PausableMotionTimeline()
        timeline.frame(10_000_000, 1f, 1f)
        assertEquals(0, timeline.frame(5_000_000, 1f, 1f))
        assertEquals(100_000_000, timeline.frame(Long.MAX_VALUE, 1f, 1f))
        assertTrue(HuiMotionPolicy.advance(Long.MAX_VALUE - 1, 100_000_000, 2f, 0.01f) > 0)
    }

    @Test fun disabledFrameLoopNeverRequestsFramesOrPublishesValues() = runBlocking {
        for ((disabled, scale) in listOf(true to 1f, false to 0f)) {
            var frames = 0
            var values = 0
            runPausableMotionFrames(PausableMotionTimeline(), 1f, { disabled }, { scale },
                nextFrame = { frames++; 0 }, onPlayTime = { values++ })
            assertEquals(0, frames)
            assertEquals(0, values)
        }
    }

    @Test fun cancellingWhileWaitingForFramePropagatesAndPublishesNothing() = runBlocking {
        val frameRequested = CompletableDeferred<Unit>()
        val neverArrives = CompletableDeferred<Long>()
        var values = 0
        val job = async {
            runPausableMotionFrames(PausableMotionTimeline(), 1f, { false }, { 1f },
                nextFrame = { frameRequested.complete(Unit); neverArrives.await() }, onPlayTime = { values++ })
        }
        frameRequested.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(0, values)
    }

    @Test fun disablingDuringFrameWaitPreventsAStaleMotionUpdate() = runBlocking {
        var disabled = false
        var values = 0
        runPausableMotionFrames(PausableMotionTimeline(), 1f, { disabled }, { 1f },
            nextFrame = { disabled = true; 1_000_000 }, onPlayTime = { values++ })
        assertEquals(0, values)
    }
}
