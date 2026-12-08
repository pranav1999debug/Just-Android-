package com.example.justfan.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Source-backed glass surface. The caller must put hazeSource(state) on the scrolling
 * content behind this surface. Haze supplies the real backdrop blur on supported APIs;
 * fallbackColorEffect supplies the opaque fallback on older Android devices.
 */
@Composable
fun GlassSurface(
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(24.dp),
    tint: Color = Color.White.copy(alpha = 0.08f),
    blurRadius: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val style = remember(tint, blurRadius) {
        HazeBlurStyle {
            blurEnabled(true)
            blurRadius(blurRadius)
            noiseFactor(0.05f)
            colorEffects(listOf(HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(Color.Black.copy(alpha = 0.75f)))
        }
    }
    val borderBrush = Brush.verticalGradient(
        colors = listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.05f))
    )
    Box(
        modifier = modifier
            .shadow(12.dp, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.45f))
            .clip(shape)
            .then(
                if (hazeState != null) {
                    Modifier.hazeBlur(input = HazeInput.Sources(hazeState), style = style)
                } else {
                    Modifier
                }
            )
            .border(BorderStroke(1.dp, borderBrush), shape),
        content = content
    )
}

@Composable
fun Modifier.hazeSourceIfAvailable(state: HazeState?): Modifier =
    if (state != null) this.hazeSource(state) else this
