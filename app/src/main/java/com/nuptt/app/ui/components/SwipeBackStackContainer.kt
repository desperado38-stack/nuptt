package com.nuptt.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * NuPTT-style multi-layer stack container ("左右滑動・一層一層"):
 * - Keeps Base Layer and ALL active stack layers continuously mounted with an INVARIANT LayoutNode
 *   tree inside each [key] (zero conditional sibling Boxes added/removed when [isTop] changes),
 *   preventing Compose slot/applier resets across push/pop transitions.
 * - Blocks pointer pass-through to occluded background layers while tracking horizontal swipe-back
 *   anywhere on the active top layer.
 */
@Composable
fun <T> SwipeBackStackContainer(
    baseKey: String = "root_home",
    baseContent: @Composable () -> Unit,
    layers: List<T>,
    layerKey: (T) -> String,
    canLayerSwipeBack: (T) -> Boolean = { true },
    popTriggerToken: Int = 0,
    onPopTopLayer: () -> Unit,
    layerContent: @Composable (T) -> Unit
) {
    val scope = rememberCoroutineScope()
    var containerWidthPx by remember { mutableIntStateOf(1080) }

    var liveOffsetPx by remember { mutableFloatStateOf(0f) }
    var offsetOwnerKey by remember { mutableStateOf<String?>(null) }
    var previousLayerCount by remember { mutableIntStateOf(layers.size) }
    var previousTopKey by remember { mutableStateOf(layers.lastOrNull()?.let(layerKey)) }
    var isAnimatingPop by remember { mutableStateOf(false) }

    val currentTopLayer = layers.lastOrNull()
    val currentTopKey = currentTopLayer?.let(layerKey)
    val latestOnPop by rememberUpdatedState(onPopTopLayer)
    val latestCanSwipe by rememberUpdatedState(
        currentTopLayer != null && canLayerSwipeBack(currentTopLayer) && !isAnimatingPop
    )
    val hasOverlayLayers by rememberUpdatedState(layers.isNotEmpty())

    // Slide-in animation when pushing a new layer; clean reset when a layer pops
    LaunchedEffect(layers.size, currentTopKey) {
        if (layers.size > previousLayerCount && currentTopKey != null && currentTopKey != previousTopKey) {
            isAnimatingPop = false
            offsetOwnerKey = currentTopKey
            val startX = containerWidthPx.toFloat()
            liveOffsetPx = startX
            val anim = Animatable(startX)
            anim.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            ) {
                if (offsetOwnerKey == currentTopKey) {
                    liveOffsetPx = value
                }
            }
        } else if (layers.size < previousLayerCount) {
            isAnimatingPop = false
            offsetOwnerKey = currentTopKey
            liveOffsetPx = 0f
        }
        previousLayerCount = layers.size
        previousTopKey = currentTopKey
    }

    // Slide-out animation when toolbar '←' or system Back triggers a programmatic pop
    LaunchedEffect(popTriggerToken) {
        val topKey = currentTopKey
        if (popTriggerToken > 0 && topKey != null && !isAnimatingPop) {
            isAnimatingPop = true
            offsetOwnerKey = topKey
            val anim = Animatable(liveOffsetPx)
            anim.animateTo(
                targetValue = containerWidthPx.toFloat(),
                animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing)
            ) {
                if (offsetOwnerKey == topKey) {
                    liveOffsetPx = value
                }
            }
            latestOnPop()
        }
    }

    val widthFloat = containerWidthPx.coerceAtLeast(1).toFloat()
    val activeTopOffset = if (currentTopKey != null && currentTopKey == offsetOwnerKey) {
        liveOffsetPx
    } else {
        0f
    }
    val progress = (activeTopOffset / widthFloat).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { if (it.width > 0) containerWidthPx = it.width }
    ) {
        // 1. Base Layer (Home): ALWAYS stays mounted so Home tabs & scroll positions never reset!
        val drawBase = layers.size <= 1
        val baseParallax = if (layers.size == 1) {
            -widthFloat * 0.24f * (1f - progress)
        } else {
            0f
        }
        key(baseKey) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        if (drawBase) drawContent()
                    }
                    .graphicsLayer { translationX = baseParallax }
                    .pointerInput(baseKey) {
                        awaitEachGesture {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (hasOverlayLayers) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
            ) {
                baseContent()
            }
        }

        // 2. All Overlay Stack Layers: stay continuously mounted with invariant node tree until popped!
        for (idx in layers.indices) {
            val layerItem = layers[idx]
            val itemKey = layerKey(layerItem)
            val isTop = idx == layers.lastIndex
            val isSecondFromTop = idx == layers.lastIndex - 1
            val shouldDraw = isTop || isSecondFromTop

            key(itemKey) {
                val latestIsTop by rememberUpdatedState(isTop)
                val scrimAlpha = if (isTop) 0.45f * (1f - progress) else 0f
                val layerTranslationX = when {
                    isTop -> if (itemKey == offsetOwnerKey) liveOffsetPx else 0f
                    isSecondFromTop -> -widthFloat * 0.24f * (1f - progress)
                    else -> 0f
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            if (scrimAlpha > 0.001f) {
                                drawRect(Color.Black.copy(alpha = scrimAlpha))
                            }
                            if (shouldDraw) {
                                drawContent()
                            }
                        }
                        // CRITICAL: Attach pointerInput on this STATIONARY outer Box (BEFORE
                        // graphicsLayer.translationX on the inner Box) so change.position &
                        // VelocityTracker stay in invariant container coordinates while sliding.
                        // Placing pointerInput AFTER translationX caused the sliding layer to
                        // shift local coordinates backwards underneath the finger, producing
                        // phantom negative velocity and snapping the page back closed!
                        .pointerInput(itemKey) {
                            val touchSlop = viewConfiguration.touchSlop
                            val horizontalStartSlop = (touchSlop * 0.55f).coerceAtLeast(8f)
                            awaitEachGesture {
                                // Block all touch events from reaching occluded background layers
                                if (!latestIsTop) {
                                    val initEvent = awaitPointerEvent(PointerEventPass.Initial)
                                    initEvent.changes.forEach { it.consume() }
                                    return@awaitEachGesture
                                }

                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial
                                )
                                if (!latestCanSwipe) return@awaitEachGesture

                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)

                                var draggingHorizontally = false
                                var rejected = false
                                var currentDragPx = 0f

                                while (!rejected) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: break

                                    if (change.changedToUpIgnoreConsumed()) {
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        break
                                    }

                                    val totalDx = change.position.x - down.position.x
                                    val totalDy = change.position.y - down.position.y
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)

                                    if (!draggingHorizontally) {
                                        val absDx = abs(totalDx)
                                        val absDy = abs(totalDy)
                                        if (absDy > touchSlop && absDy > absDx * 1.25f) {
                                            rejected = true
                                        } else if (totalDx < -horizontalStartSlop) {
                                            rejected = true
                                        } else if (totalDx > horizontalStartSlop && totalDx > absDy * 0.85f && latestCanSwipe) {
                                            draggingHorizontally = true
                                            offsetOwnerKey = itemKey
                                            currentDragPx = (totalDx - horizontalStartSlop).coerceIn(0f, widthFloat)
                                            liveOffsetPx = currentDragPx
                                            change.consume()
                                        }
                                    } else {
                                        change.consume()
                                        currentDragPx = (totalDx - horizontalStartSlop).coerceIn(0f, widthFloat)
                                        liveOffsetPx = currentDragPx
                                    }
                                }

                                if (draggingHorizontally) {
                                    val vx = velocityTracker.calculateVelocity().x
                                    val shouldPop = shouldCommitSwipeBackPop(
                                        dragPx = currentDragPx,
                                        containerWidthPx = widthFloat,
                                        velocityXPxPerSec = vx,
                                        horizontalStartSlopPx = horizontalStartSlop
                                    )
                                    if (shouldPop) {
                                        isAnimatingPop = true
                                        offsetOwnerKey = itemKey
                                        val releaseStart = currentDragPx
                                        scope.launch {
                                            val anim = Animatable(releaseStart)
                                            anim.animateTo(
                                                targetValue = widthFloat,
                                                animationSpec = tween(
                                                    durationMillis = 140,
                                                    easing = FastOutSlowInEasing
                                                )
                                            ) {
                                                if (offsetOwnerKey == itemKey) {
                                                    liveOffsetPx = value
                                                }
                                            }
                                            latestOnPop()
                                        }
                                    } else {
                                        val releaseStart = currentDragPx
                                        scope.launch {
                                            val anim = Animatable(releaseStart)
                                            anim.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            ) {
                                                if (offsetOwnerKey == itemKey && !isAnimatingPop) {
                                                    liveOffsetPx = value
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = layerTranslationX }
                            .drawBehind {
                                if (latestIsTop) {
                                    val shadowPx = 12.dp.toPx()
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)),
                                            startX = -shadowPx,
                                            endX = 0f
                                        ),
                                        topLeft = Offset(-shadowPx, 0f),
                                        size = Size(shadowPx, size.height)
                                    )
                                }
                            }
                    ) {
                        layerContent(layerItem)
                    }
                }
            }
        }
    }
}

internal fun shouldCommitSwipeBackPop(
    dragPx: Float,
    containerWidthPx: Float,
    velocityXPxPerSec: Float,
    horizontalStartSlopPx: Float
): Boolean {
    if (dragPx > containerWidthPx * 0.35f) {
        return velocityXPxPerSec > -800f
    }
    if (velocityXPxPerSec < -350f) return false
    return dragPx > containerWidthPx * 0.14f ||
        (velocityXPxPerSec > 260f && dragPx > horizontalStartSlopPx)
}
