package dev.graft.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

/** A thin lit edge: brighter at the top, fading downward, like light catching glass. */
@Composable
fun Modifier.glassEdge(shape: Shape, strength: Float = 1f): Modifier {
    val c = MaterialTheme.colorScheme.onSurface
    return border(1.dp, Brush.verticalGradient(listOf(c.copy(0.22f * strength), c.copy(0.05f * strength))), shape)
}

/** Springs to a slightly smaller size while pressed. Observes touches without consuming them. */
fun Modifier.pressScale(pressedScale: Float = 0.97f): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        if (pressed) pressedScale else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pressScale",
    )
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                pressed = true
                waitForUpOrCancellation()
                pressed = false
            }
        }
}

/** Returns a function that gives a light tap of haptic feedback. */
@Composable
fun rememberTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) { { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
}

/**
 * The shared glass look: a soft gradient that brightens toward the top, clipped to [shape], with a
 * lit edge. The bottom bar, sheets, dialogs and cards all use this so they match.
 */
@Composable
fun Modifier.glassPanel(
    shape: Shape,
    base: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    baseAlpha: Float = 0.97f,
    sheenAlpha: Float = 0.92f,
    edge: Float = 1.4f,
): Modifier {
    val c = MaterialTheme.colorScheme
    return clip(shape)
        .background(Brush.verticalGradient(listOf(c.surfaceBright.copy(alpha = sheenAlpha), base.copy(alpha = baseAlpha))))
        .glassEdge(shape, edge)
}
