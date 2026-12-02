package com.huijui.sunext.edition.core.ui.effect

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import com.huijui.sunext.edition.core.utils.AnimationStyle
import com.huijui.sunext.edition.core.utils.AppSettings

/** Finite transitions share the same disabled/speed settings as continuous effects. */
fun <T> huiTween(
    durationMillis: Int = 300,
    delayMillis: Int = 0,
    easing: Easing = FastOutSlowInEasing
): FiniteAnimationSpec<T> = if (HuiMotion.disabled()) {
    snap()
} else {
    tween(
        durationMillis = HuiMotion.duration(durationMillis),
        delayMillis = HuiMotion.duration(delayMillis),
        easing = easing
    )
}

/** Scaling stiffness by speed squared preserves the original spring's damping. */
fun <T> huiSpring(
    dampingRatio: Float = Spring.DampingRatioNoBouncy,
    stiffness: Float = Spring.StiffnessMedium,
    visibilityThreshold: T? = null
): FiniteAnimationSpec<T> = when {
    HuiMotion.disabled() -> snap()
    AppSettings.animationStyle == AnimationStyle.SMOOTH -> huiTween(180)
    else -> {
        val speed = HuiMotion.speed()
        spring(
            dampingRatio = dampingRatio,
            stiffness = stiffness * speed * speed,
            visibilityThreshold = visibilityThreshold
        )
    }
}
