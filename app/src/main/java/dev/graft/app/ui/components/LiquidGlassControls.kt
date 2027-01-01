package dev.graft.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.styropyr0.prismal.components.PrismalGlassSlider
import com.styropyr0.prismal.components.PrismalGlassToggle
import com.styropyr0.prismal.sources.prismalGlassLayer
import com.styropyr0.prismal.sources.rememberPrismalGlassLayer

/** Height of the floating bar that content scrolls under. Zero on screens without a bar. */
val LocalBarInset = staticCompositionLocalOf<Dp> { 0.dp }

/** Refracting liquid toggle. Disabled switches fall back to Material so they look disabled. */
@Composable
fun LiquidSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (!enabled) {
        Switch(checked, onCheckedChange, modifier, enabled = false)
        return
    }
    val state = rememberUpdatedState(checked)
    // A private backdrop: glass must never sample a layer that contains itself.
    val backdrop = rememberPrismalGlassLayer()
    val surface = MaterialTheme.colorScheme.surfaceContainer
    Box(
        modifier.semantics { toggleableState = ToggleableState(checked) },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().prismalGlassLayer(backdrop).background(surface))
        PrismalGlassToggle(
            selected = { state.value },
            onSelect = onCheckedChange,
            backdrop = backdrop,
            accentColor = MaterialTheme.colorScheme.primary,
            isLightTheme = surface.luminance() > 0.5f,
        )
    }
}

/** Refracting liquid slider. */
@Composable
fun LiquidSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
) {
    val state = rememberUpdatedState(value)
    val backdrop = rememberPrismalGlassLayer()
    val surface = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().prismalGlassLayer(backdrop).background(surface))
        PrismalGlassSlider(
            value = { state.value },
            onValueChange = onValueChange,
            valueRange = valueRange,
            visibilityThreshold = 0.5f,
            backdrop = backdrop,
            accentColor = MaterialTheme.colorScheme.primary,
            isLightTheme = surface.luminance() > 0.5f,
        )
    }
}
