package com.huijui.sunext.edition.core.ui.component

import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.huijui.sunext.edition.core.ui.effect.HuiMotion
import com.huijui.sunext.edition.core.ui.effect.PausableMotionTimeline
import com.huijui.sunext.edition.core.ui.effect.runPausableMotionFrames
import kotlinx.coroutines.currentCoroutineContext

/** The theme shares one lifecycle snapshot across its cards and effects. */
val LocalHuiMotionStarted = compositionLocalOf<Boolean?> { null }

/** Outside the theme, observe the actual owner rather than its first value. */
@Composable
fun rememberIsLifecycleStarted(): Boolean {
    LocalHuiMotionStarted.current?.let { return it }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var isStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            isStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return isStarted
}

class PausableInfiniteTransition internal constructor(
    private val debugLabel: String
) {
    var isStarted: Boolean by mutableStateOf(false)
        internal set

    @Composable
    fun animateFloat(
        initialValue: Float,
        targetValue: Float,
        animationSpec: InfiniteRepeatableSpec<Float>,
        label: String = "FloatAnimation"
    ): State<Float> {
        val disabled = HuiMotion.disabled()
        val speed = HuiMotion.speed()
        val state = remember(this, label, initialValue, targetValue, animationSpec) { mutableStateOf(initialValue) }
        val animation = remember(initialValue, targetValue, animationSpec) {
            TargetBasedAnimation(animationSpec, Float.VectorConverter, initialValue, targetValue)
        }
        val timing = remember(animation) { PausableMotionTimeline() }
        val specDuration = animationSpec.animation.vectorize(Float.VectorConverter).let {
            it.durationMillis.toLong() + it.delayMillis
        }
        LaunchedEffect(isStarted, disabled, speed, animation) {
            val context = currentCoroutineContext()
            if (disabled || initialValue == targetValue || specDuration <= 0) {
                state.value = initialValue
                return@LaunchedEffect
            }
            if (!isStarted) return@LaunchedEffect
            // Sampling the whole repeat spec preserves reverse direction and start offsets.
            runPausableMotionFrames(timing, speed,
                disabled = { !isStarted || HuiMotion.disabled() },
                systemScale = { context[MotionDurationScale]?.scaleFactor ?: 1f },
                nextFrame = { withFrameNanos { it } },
                onPlayTime = { state.value = animation.getValueFromNanos(it) })
            if ((context[MotionDurationScale]?.scaleFactor ?: 1f) <= 0f) state.value = initialValue
        }
        return state
    }
}

@Composable
fun rememberPausableInfiniteTransition(
    label: String = "PausableInfiniteTransition"
): PausableInfiniteTransition {
    val started = rememberIsLifecycleStarted()
    val transition = remember(label) { PausableInfiniteTransition(label) }
    SideEffect { transition.isStarted = started }
    return transition
}
