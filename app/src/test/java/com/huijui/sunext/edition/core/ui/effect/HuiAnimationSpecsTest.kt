package com.huijui.sunext.edition.core.ui.effect

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import com.huijui.sunext.edition.core.utils.AnimationStyle
import com.huijui.sunext.edition.core.utils.AppSettings
import org.junit.Assert.*
import org.junit.Test

class HuiAnimationSpecsTest {
    @Test fun noneMakesSpringAndTweenImmediate() = withMotionSettings {
        AppSettings.animationStyle = AnimationStyle.NONE
        assertTrue(huiSpring<Float>() is SnapSpec<*>)
        assertTrue(huiTween<Float>(200, 100) is SnapSpec<*>)
    }

    @Test fun systemRemovalMakesEveryFiniteStyleImmediate() = withMotionSettings {
        HuiMotion.systemDisablesAnimations = true
        for (style in listOf(AnimationStyle.SPRING, AnimationStyle.SMOOTH)) {
            AppSettings.animationStyle = style
            assertTrue(huiSpring<Float>() is SnapSpec<*>)
            assertTrue(huiTween<Float>() is SnapSpec<*>)
        }
    }

    @Test fun tweenScalesDurationAndDelayWithoutChangingEasing() = withMotionSettings {
        AppSettings.animationSpeedScale = 2f
        val spec = huiTween<Float>(200, 80, LinearEasing) as TweenSpec<Float>
        assertEquals(100, spec.durationMillis)
        assertEquals(40, spec.delay)
        assertSame(LinearEasing, spec.easing)
    }

    @Test fun springScalesFrequencyAndSmoothStyleUsesTimedMotion() = withMotionSettings {
        AppSettings.animationSpeedScale = 2f
        val spring = huiSpring(0.6f, 300f, 0.001f) as SpringSpec<Float>
        assertEquals(0.6f, spring.dampingRatio, 0f)
        assertEquals(1200f, spring.stiffness, 0f)
        assertEquals(0.001f, spring.visibilityThreshold!!, 0f)
        AppSettings.animationStyle = AnimationStyle.SMOOTH
        val smooth = huiSpring<Float>() as TweenSpec<Float>
        assertEquals(90, smooth.durationMillis)
    }

    private fun withMotionSettings(block: () -> Unit) {
        val oldStyle = AppSettings.animationStyle
        val oldSpeed = AppSettings.animationSpeedScale
        val oldDisabled = HuiMotion.systemDisablesAnimations
        try {
            AppSettings.animationStyle = AnimationStyle.SPRING
            AppSettings.animationSpeedScale = 1f
            HuiMotion.systemDisablesAnimations = false
            block()
        } finally {
            AppSettings.animationStyle = oldStyle
            AppSettings.animationSpeedScale = oldSpeed
            HuiMotion.systemDisablesAnimations = oldDisabled
        }
    }
}
