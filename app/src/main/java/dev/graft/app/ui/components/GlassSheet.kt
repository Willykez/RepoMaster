@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.graft.app.ui.components

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

/** True when Android 12+ can blur behind a window and the user has not turned that off. */
@Composable
fun rememberWindowBlurSupported(): Boolean {
    val context = LocalContext.current
    return remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
    }
}

/**
 * Asks Android (12+) to blur whatever is behind this window. In Material3 1.3 the bottom sheet is
 * not a Dialog but a view added straight to the WindowManager, so the earlier Dialog-only code never
 * ran and nothing was blurred. This handles both cases.
 */
@Composable
fun BlurBehindWindow(radius: Dp = 40.dp) {
    val view = LocalView.current
    val px = with(LocalDensity.current) { radius.roundToPx() }
    SideEffect {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@SideEffect
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window
        if (dialogWindow != null) {
            dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            dialogWindow.attributes = dialogWindow.attributes.also { it.blurBehindRadius = px }
            return@SideEffect
        }
        val root = view.rootView
        val params = root.layoutParams as? WindowManager.LayoutParams ?: return@SideEffect
        if (params.blurBehindRadius != px) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            params.blurBehindRadius = px
            runCatching { view.context.getSystemService(WindowManager::class.java).updateViewLayout(root, params) }
        }
    }
}

/**
 * A glass bottom sheet: the app behind it is really blurred, the surface is a light tint with a
 * sheen that fades downward, and the top edge is lit. Without window blur it stays mostly opaque.
 */
@Composable
fun GlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val colors = MaterialTheme.colorScheme
    val blurred = rememberWindowBlurSupported()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier.glassEdge(shape, 1.6f),
        sheetState = sheetState,
        shape = shape,
        containerColor = colors.surfaceContainer.copy(alpha = if (blurred) 0.58f else 0.96f),
        scrimColor = Color.Black.copy(alpha = 0.12f),
        tonalElevation = 0.dp,
        dragHandle = dragHandle,
    ) {
        if (blurred) BlurBehindWindow()
        Column(
            Modifier.background(Brush.verticalGradient(listOf(colors.surfaceBright.copy(alpha = 0.40f), Color.Transparent))),
            content = content,
        )
    }
}

/**
 * Drop-in replacement for `DropdownMenu`: the same `expanded` / `onDismissRequest` / menu items,
 * shown as a glass bottom sheet, which is easier to reach and tap on a phone.
 */
@Composable
fun GlassMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (!expanded) return
    GlassSheet(onDismissRequest) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp), content = content)
    }
}
