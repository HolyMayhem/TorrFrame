package tv.torrframe.features.settings

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer

@Composable
internal fun Modifier.settingsBackdrop(panelStart: Float, reveal: Float, blurDp: Float): Modifier {
    if (Build.VERSION.SDK_INT < 33 || reveal <= 0f || blurDp <= 0f) return this
    return progressiveSettingsBlur(panelStart, reveal, blurDp)
}

@RequiresApi(33)
@Composable
private fun Modifier.progressiveSettingsBlur(panelStart: Float, reveal: Float, blurDp: Float): Modifier {
    val shader = remember { RuntimeShader(SettingsBlur) }
    return graphicsLayer {
        shader.setFloatUniform("viewport", size.width, size.height)
        shader.setFloatUniform("panelStart", panelStart.coerceIn(0f, 1f))
        shader.setFloatUniform("radius", blurDp * density * reveal)
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "background").asComposeRenderEffect()
    }
}

private const val SettingsBlur = """
uniform shader background;
uniform float2 viewport;
uniform float panelStart;
uniform float radius;

half4 sampleAt(float2 point) {
    return background.eval(clamp(point, float2(0.5), viewport - float2(0.5)));
}

half4 main(float2 point) {
    float x = point.x / max(viewport.x, 1.0);
    float strength = smoothstep(panelStart - 0.26, panelStart + 0.05, x);
    half4 center = sampleAt(point);
    if (strength < 0.01) return center;
    float r = radius * strength;
    float2 horizontal = float2(r, 0.0);
    float2 vertical = float2(0.0, r);
    half4 axisSamples = sampleAt(point + horizontal) + sampleAt(point - horizontal)
                + sampleAt(point + vertical) + sampleAt(point - vertical);
    float2 diagonal = float2(r * 0.70, r * 0.70);
    float2 other = float2(diagonal.x, -diagonal.y);
    half4 corners = sampleAt(point + diagonal) + sampleAt(point - diagonal)
                  + sampleAt(point + other) + sampleAt(point - other);
    return center * 0.24 + axisSamples * 0.12 + corners * 0.07;
}
"""
