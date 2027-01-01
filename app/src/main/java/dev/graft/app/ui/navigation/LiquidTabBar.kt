package dev.graft.app.ui.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.styropyr0.prismal.PrismalBackdrop
import com.styropyr0.prismal.components.PrismalGlassBottomTab
import com.styropyr0.prismal.components.PrismalGlassBottomTabs
import com.styropyr0.prismal.interactive.LocalPrismalHapticFeedback
import dev.graft.app.ui.components.GlassStyle

/** Floating bar of real liquid glass: drag the droplet or tap to change tab. */
@Composable
internal fun LiquidTabBar(
    tabs: List<Pair<ImageVector, String>>,
    selectedIndex: Int,
    badges: List<Int>,
    backdrop: PrismalBackdrop,
    onSelect: (Int) -> Unit,
) {
    val current by rememberUpdatedState(selectedIndex)
    val select by rememberUpdatedState(onSelect)
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalPrismalHapticFeedback provides GlassStyle.haptics) {
        PrismalGlassBottomTabs(
            selectedTabIndex = { current },
            onTabSelected = { if (it != current) select(it) },
            backdrop = backdrop,
            tabsCount = tabs.size,
            modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
            dropletContentTint = colors.primary,
            containerColorOverride = colors.surfaceContainer.copy(alpha = 0.45f),
            isLightTheme = colors.surface.luminance() > 0.5f,
        ) {
            tabs.forEachIndexed { i, (icon, label) ->
                val tint = if (current == i) colors.primary else colors.onSurfaceVariant
                PrismalGlassBottomTab(
                    onClick = { if (i != current) select(i) },
                    modifier = Modifier.semantics { selected = current == i },
                ) {
                    BadgedBox(badge = {
                        val n = badges.getOrElse(i) { 0 }
                        if (n > 0) Badge { Text(if (n > 99) "99+" else n.toString()) }
                    }) { Icon(icon, null, tint = tint) }
                    Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
                }
            }
        }
    }
}
