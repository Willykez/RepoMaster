package dev.graft.app.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize

const val LIQUID_MIN_SDK = Build.VERSION_CODES.TIRAMISU // AGSL shaders need Android 13+

private val shaderCompiles: Boolean by lazy {
    Build.VERSION.SDK_INT >= LIQUID_MIN_SDK && try { RuntimeShader(AGSL); true } catch (e: Throwable) { false }
}

/** True when the liquid effect is supported, compiles on this phone, and has not been switched off. */
fun liquidActive(): Boolean = LiquidPrefs.enabled && shaderCompiles

/**
 * Liquid glass, drawn by a small GPU shader (AGSL). Inside the shape it blurs what is behind,
 * bends it hard near the rim like a thick glass lens, splits colour slightly at the edge, and
 * adds a lit rim. [source] is a recording of the screen content, made with [liquidSource].
 */
private const val AGSL = """
uniform shader content;
uniform float2 size;
uniform float radius;

half4 main(float2 p) {
    float2 c = size * 0.5;
    float2 q = abs(p - c) - (c - radius);
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
    if (d > 0.0) return half4(0.0);
    float2 s = sign(p - c);
    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) * s : (q.x > q.y ? float2(s.x, 0.0) : float2(0.0, s.y));
    float depth = -d;
    float lens = pow(smoothstep(30.0, 0.0, depth), 2.0);
    float2 o = n * lens;
    float3 col;
    col.r = content.eval(p - o * 26.0).r;
    col.g = content.eval(p - o * 22.0).g;
    col.b = content.eval(p - o * 18.0).b;
    // soft blur: four extra taps around the refracted point
    float2 b = p - o * 22.0;
    col = 0.5 * col + 0.125 * (content.eval(b + float2(6.0, 0.0)).rgb + content.eval(b - float2(6.0, 0.0)).rgb
        + content.eval(b + float2(0.0, 6.0)).rgb + content.eval(b - float2(0.0, 6.0)).rgb);
    col = mix(col, float3(1.0), 0.08 + 0.06 * (1.0 - p.y / size.y));
    float rim = smoothstep(3.0, 0.0, depth);
    float spec = pow(max(dot(n, normalize(float2(-0.6, -0.8))), 0.0), 2.0)
               + 0.45 * pow(max(dot(n, normalize(float2(0.6, 0.8))), 0.0), 2.0);
    col += rim * (0.10 + 0.75 * spec);
    float a = smoothstep(0.0, -1.5, d);
    return half4(half3(col * a), half(a));
}
"""

/** Marks the content that glass elements should show through. */
fun Modifier.liquidSource(layer: GraphicsLayer, background: Color): Modifier = drawWithContent {
    // Explicit density/size: a DrawScope is itself a Density, and handing a scope to its own layer
    // made getDensity() call itself until the stack overflowed.
    layer.record(Density(density, fontScale), layoutDirection, IntSize(size.width.toInt(), size.height.toInt())) {
        // Screens draw on a transparent area; the theme background lives outside this layer. Without
        // it the glass samples empty pixels and renders as a black pill in light mode.
        drawRect(background)
        this@drawWithContent.drawContent()
    }
    drawLayer(layer)
}

/**
 * Draws this element as liquid glass. The bar sits below the screen content, so it shows the strip
 * of content just above it (moved down by [shift]), as if the content continued beneath the glass.
 */
fun Modifier.liquidGlass(source: GraphicsLayer, cornerRadius: Dp, shift: Dp): Modifier = composed {
    if (!liquidActive()) return@composed this
    val glass = rememberGraphicsLayer()
    val shader = remember { RuntimeShader(AGSL) }
    var position by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .drawWithContent {
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("radius", cornerRadius.toPx())
            glass.renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
            val shiftPx = shift.toPx()
            glass.record(Density(density, fontScale), layoutDirection, IntSize(size.width.toInt(), size.height.toInt())) {
                translate(-position.x, -(position.y - shiftPx)) { drawLayer(source) }
            }
            drawLayer(glass)
            drawContent()
        }
}
