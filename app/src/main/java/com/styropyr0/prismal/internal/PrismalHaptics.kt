package com.styropyr0.prismal.internal

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import kotlin.math.roundToInt

internal enum class PrismalHapticKind { Tick, Scrub, ToggleOn, ToggleOff, Confirm }

internal fun interface PrismalHapticPerformer {
    fun perform(kind: PrismalHapticKind)
}

@Stable
internal class PrismalHaptics(
    private val performer: PrismalHapticPerformer,
    private val enabled: () -> Boolean,
) {
    private fun perform(kind: PrismalHapticKind) {
        if (!enabled()) return
        runCatching { performer.perform(kind) }
    }

    fun tick() = perform(PrismalHapticKind.Tick)

    fun scrub() = perform(PrismalHapticKind.Scrub)

    fun toggle(on: Boolean) = perform(if (on) PrismalHapticKind.ToggleOn else PrismalHapticKind.ToggleOff)

    fun confirm() = perform(PrismalHapticKind.Confirm)
}

@Composable
internal fun rememberPrismalHaptics(enabled: Boolean): PrismalHaptics {
    val performer = rememberPrismalHapticPerformer()
    val enabledState = rememberUpdatedState(enabled)
    return remember(performer) { PrismalHaptics(performer) { enabledState.value } }
}

internal fun hapticStep(value: Float, start: Float, end: Float, steps: Int): Int {
    val span = (end - start).coerceAtLeast(1e-6f)
    return (((value - start) / span) * steps).roundToInt()
}



@Composable
internal fun rememberPrismalHapticPerformer(): PrismalHapticPerformer {
    val view = LocalView.current
    return remember(view) {
        PrismalHapticPerformer { kind ->
            val constant = when (kind) {
                PrismalHapticKind.Tick -> pick(
                    HapticFeedbackConstants.SEGMENT_TICK,
                    Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                    HapticFeedbackConstants.CLOCK_TICK
                )
                PrismalHapticKind.Scrub -> pick(
                    HapticFeedbackConstants.SEGMENT_FREQUENT_TICK,
                    Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                    HapticFeedbackConstants.CLOCK_TICK
                )
                PrismalHapticKind.ToggleOn -> pick(
                    HapticFeedbackConstants.TOGGLE_ON,
                    Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                    HapticFeedbackConstants.VIRTUAL_KEY
                )
                PrismalHapticKind.ToggleOff -> pick(
                    HapticFeedbackConstants.TOGGLE_OFF,
                    Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                    HapticFeedbackConstants.VIRTUAL_KEY
                )
                PrismalHapticKind.Confirm -> pick(
                    HapticFeedbackConstants.CONFIRM,
                    Build.VERSION_CODES.R,
                    HapticFeedbackConstants.VIRTUAL_KEY
                )
            }
            view.performHapticFeedback(constant)
        }
    }
}

private fun pick(modern: Int, minSdk: Int, fallback: Int): Int =
    if (Build.VERSION.SDK_INT >= minSdk) modern else fallback
