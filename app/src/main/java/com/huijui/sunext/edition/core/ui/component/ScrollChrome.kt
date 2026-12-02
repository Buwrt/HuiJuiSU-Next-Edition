package com.huijui.sunext.edition.core.ui.component

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** Scrollable content consumes this as content padding, without shrinking its viewport. */
val LocalHuiBottomContentPadding = staticCompositionLocalOf { 0.dp }
val LocalHuiTopContentPadding = staticCompositionLocalOf { 0.dp }

/** One clean content recording, shared by chrome drawn later in the same root. */
class HuiBackdropState internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Unspecified)
    internal var contentSize by mutableStateOf(IntSize.Zero)
    private var drawEpoch by mutableIntStateOf(0)
    private var nextEpoch = 0
    internal var recording = false
    internal var sourceOwner: Any? = null

    internal fun sourceDrawn() {
        // Do not read snapshot state in source drawing: that would invalidate itself.
        nextEpoch++
        drawEpoch = nextEpoch
    }

    internal fun observeSource() { drawEpoch }
}

@Composable
fun rememberHuiBackdropState(): HuiBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { HuiBackdropState(layer) }
}

/**
 * Capture only the source sibling, before its chrome is drawn. Never put a consumer
 * of this same state inside the captured subtree: that would record the layer itself.
 * No pixels are copied to CPU memory; text and controls in the chrome stay sharp.
 */
fun Modifier.huiBackdropSource(state: HuiBackdropState): Modifier = composed {
    val owner = remember(state) { Any() }
    DisposableEffect(state, owner) {
        onDispose {
            // A departing source must not clear a newly attached source's geometry.
            if (state.sourceOwner === owner) {
                state.sourceOwner = null
                state.origin = Offset.Unspecified
                state.contentSize = IntSize.Zero
                state.sourceDrawn()
            }
        }
    }
    this.onGloballyPositioned {
        state.sourceOwner = owner
        state.origin = it.positionInRoot()
        state.contentSize = it.size
    }.drawWithContent {
        if (state.recording || state.layer.isReleased) {
            drawContent()
        } else {
            state.recording = true
            try {
                state.layer.record { this@drawWithContent.drawContent() }
            } finally {
                state.recording = false
            }
            state.sourceDrawn()
            drawLayer(state.layer)
        }
    }
}

/**
 * Replay the content behind this node with a blur and a feathered tint, then draw
 * its foreground normally. [fadeTop] and [fadeBottom] soften the chrome boundaries.
 * Place clipping before this modifier when a pill or rounded outline is wanted.
 * Android 8-11 use the same feathered tint while keeping foreground controls crisp.
 */
fun Modifier.huiBackdrop(
    state: HuiBackdropState,
    blurRadius: Dp = 24.dp,
    fadeTop: Dp = 0.dp,
    fadeBottom: Dp = 0.dp,
    tint: Color = Color(0xFF10151D).copy(alpha = 0.42f)
): Modifier = composed {
    val blurred = rememberGraphicsLayer()
    val masked = rememberGraphicsLayer()
    var origin by remember { mutableStateOf(Offset.Unspecified) }
    this.onGloballyPositioned { origin = it.positionInRoot() }
        .drawWithContent {
            // Ignore an accidentally nested consumer rather than recording our own
            // layer or observing an epoch written by this same draw pass.
            if (state.recording) {
                drawContent()
                return@drawWithContent
            }
            state.observeSource() // A draw dependency, never a composition dependency.
            val sourceOrigin = state.origin
            val ready = sourceOrigin != Offset.Unspecified && origin != Offset.Unspecified &&
                state.contentSize.width > 0 && state.contentSize.height > 0 && !state.layer.isReleased
            val radius = blurRadius.toPx().coerceAtLeast(0f)
            val canBlur = Build.VERSION.SDK_INT >= 31 && radius > 0f && ready
            val top = fadeTop.toPx().coerceIn(0f, size.height)
            val bottom = fadeBottom.toPx().coerceIn(0f, size.height)
            masked.compositingStrategy = CompositingStrategy.Offscreen
            masked.record {
                if (canBlur) {
                    drawBlurredSample(state.layer, origin - sourceOrigin, blurred, radius)
                }
                drawRect(tint)
                edgeMask(top, bottom)?.let { drawRect(it, blendMode = BlendMode.DstIn) }
            }
            clipRect { drawLayer(masked) }
            drawContent()
        }
}

/** Content scrolls under the measured, sharp top bar and its feathered backdrop. */
@Composable
fun HuiFrostedScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit,
    content: @Composable (topInset: Dp) -> Unit
) {
    val backdrop = rememberHuiBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val topInset = with(LocalDensity.current) { topBarHeight.toDp() } + 16.dp
    Box(modifier = modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().huiBackdropSource(backdrop)) { content(topInset) }
        Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .huiBackdrop(backdrop, fadeBottom = 16.dp)
        ) {
            Box(Modifier.fillMaxWidth().onSizeChanged { topBarHeight = it.height }) { topBar() }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Soften a scroll viewport's own edges, including legacy detail layouts whose
 * heading is a separate sibling above the list. Use as an outer draw modifier on
 * the scrollable node; this never changes measurement, gestures, or scroll range.
 */
fun Modifier.huiScrollEdgeBlur(
    top: Dp = 24.dp,
    bottom: Dp = 24.dp,
    blurRadius: Dp = 18.dp
): Modifier = composed {
    val source = rememberGraphicsLayer()
    val topBlur = rememberGraphicsLayer()
    val bottomBlur = rememberGraphicsLayer()
    val maskPaint = remember { Paint() }
    this.drawWithContent {
        val topPx = top.toPx().coerceIn(0f, size.height / 2f)
        val bottomPx = bottom.toPx().coerceIn(0f, size.height / 2f)
        if (topPx <= 0f && bottomPx <= 0f) {
            drawContent()
            return@drawWithContent
        }
        source.record { this@drawWithContent.drawContent() }
        // Only the edge strips get an offscreen effect. The entire middle remains
        // a direct display-list replay, never a screen-sized blurred texture.
        drawLayer(source)
        val radius = blurRadius.toPx().coerceAtLeast(0f)
        val canBlur = Build.VERSION.SDK_INT >= 31 && radius > 0f
        clipRect {
            if (topPx > 0f) {
                drawScrollEdge(source, topBlur, maskPaint, 0f, topPx, radius, canBlur, true)
            }
            if (bottomPx > 0f) {
                drawScrollEdge(source, bottomBlur, maskPaint, size.height - bottomPx, bottomPx, radius, canBlur, false)
            }
        }
    }
}

/** A small isolated strip makes the mask affect the replay, never the clean page. */
private fun DrawScope.drawScrollEdge(
    source: GraphicsLayer,
    blurred: GraphicsLayer,
    paint: Paint,
    y: Float,
    height: Float,
    radius: Float,
    canBlur: Boolean,
    isTop: Boolean
) {
    val feather = Brush.verticalGradient(
        if (isTop) listOf(Color.White, Color.Transparent) else listOf(Color.Transparent, Color.White),
        startY = y,
        endY = y + height
    )
    val canvas = drawContext.canvas
    canvas.save()
    canvas.clipRect(Rect(0f, y, size.width, y + height))
    canvas.saveLayer(Rect(0f, y, size.width, y + height), paint)
    try {
        if (canBlur) {
            val overscan = ceil(radius * 2f).toInt()
            blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
            blurred.record(size = IntSize(
                ceil(size.width).toInt() + overscan * 2,
                ceil(height).toInt() + overscan * 2
            )) {
                translate(overscan.toFloat(), overscan - y) { drawLayer(source) }
            }
            translate(-overscan.toFloat(), y - overscan) { drawLayer(blurred) }
        } else {
            // RenderEffect is unavailable before Android 12. A translucent,
            // feathered scrim softens the boundary without deleting scroll pixels.
            drawRect(Color(0xFF10151D).copy(alpha = 0.36f), topLeft = Offset(0f, y), size = androidx.compose.ui.geometry.Size(size.width, height))
        }
        drawRect(feather, topLeft = Offset(0f, y), size = androidx.compose.ui.geometry.Size(size.width, height), blendMode = BlendMode.DstIn)
    } finally {
        canvas.restore()
        canvas.restore()
    }
}

/** Sample beyond each edge before applying the effect, avoiding a dark blur seam. */
private fun DrawScope.drawBlurredSample(
    source: GraphicsLayer,
    sourceOffset: Offset,
    blurred: GraphicsLayer,
    radius: Float
) {
    val overscan = ceil(radius * 2f).toInt()
    val sampleSize = IntSize(
        ceil(size.width).toInt() + overscan * 2,
        ceil(size.height).toInt() + overscan * 2
    )
    blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
    blurred.record(size = sampleSize) {
        translate(overscan - sourceOffset.x, overscan - sourceOffset.y) { drawLayer(source) }
    }
    translate(-overscan.toFloat(), -overscan.toFloat()) { drawLayer(blurred) }
}

private fun DrawScope.edgeMask(top: Float, bottom: Float, inverse: Boolean = false): Brush? {
    if (size.height <= 0f || (top <= 0f && bottom <= 0f)) return null
    val total = top + bottom
    val scale = if (total > size.height) size.height / total else 1f
    val upper = top * scale / size.height
    val lower = 1f - bottom * scale / size.height
    val outside = if (inverse) Color.White else Color.Transparent
    val inside = if (inverse) Color.Transparent else Color.White
    val stops = buildList {
        add(0f to if (top > 0f) outside else inside)
        if (top > 0f) add(upper to inside)
        if (bottom > 0f) add(lower to inside)
        add(1f to if (bottom > 0f) outside else inside)
    }
    return Brush.verticalGradient(*stops.toTypedArray(), startY = 0f, endY = size.height)
}
