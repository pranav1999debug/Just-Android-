package com.example.justfan.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws a continuously flowing animated neon glowing border around any card or surface.
 * Uses GPU-friendly linear gradient angle animation + soft dual-stroke glow without expensive blurs.
 */
fun Modifier.animatedNeonBorder(
    cornerRadius: Dp = 14.dp,
    borderWidth: Dp = 1.6.dp,
    colors: List<Color>? = null,
    durationMs: Int = 3600
): Modifier = composed {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val container = MaterialTheme.colorScheme.primaryContainer
    val gradientColors = remember(primary, secondary, container, colors) {
        colors ?: listOf(primary, container, secondary, primary.copy(alpha = 0.72f), primary)
    }

    val infiniteTransition = rememberInfiniteTransition(label = "neon_border_transition")
    val angleDeg by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "neon_border_angle"
    )

    this.drawWithContent {
        drawContent()
        val strokePx = borderWidth.toPx()
        val glowStrokePx = strokePx * 2.4f
        val radiusPx = cornerRadius.toPx()
        val rad = (angleDeg * PI / 180.0).toFloat()
        val center = Offset(size.width / 2f, size.height / 2f)
        val diag = maxOf(size.width, size.height) * 0.72f
        val start = Offset(center.x + cos(rad) * diag, center.y + sin(rad) * diag)
        val end = Offset(center.x - cos(rad) * diag, center.y - sin(rad) * diag)

        val crispBrush = Brush.linearGradient(
            colors = gradientColors,
            start = start,
            end = end
        )
        val haloBrush = Brush.linearGradient(
            colors = gradientColors.map { it.copy(alpha = 0.28f) },
            start = start,
            end = end
        )

        val halfStroke = strokePx / 2f
        val topLeft = Offset(halfStroke, halfStroke)
        val borderSize = Size(
            width = (size.width - strokePx).coerceAtLeast(0f),
            height = (size.height - strokePx).coerceAtLeast(0f)
        )
        val corner = CornerRadius(radiusPx, radiusPx)

        drawRoundRect(
            brush = haloBrush,
            topLeft = topLeft,
            size = borderSize,
            cornerRadius = corner,
            style = Stroke(width = glowStrokePx)
        )
        drawRoundRect(
            brush = crispBrush,
            topLeft = topLeft,
            size = borderSize,
            cornerRadius = corner,
            style = Stroke(width = strokePx)
        )
    }
}

/**
 * Adds smooth bouncy spring press-scale micro-interaction alongside Material click handling.
 */
fun Modifier.springPressClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    baseScale: Float = 1f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressedScale else baseScale,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "spring_press_scale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

/**
 * Renders animated shimmering gradient text for the brand wordmark, section headers,
 * and highlighted creator names.
 */
@Composable
fun ShimmerHighlightText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    fontSize: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    maxLines: Int = 1,
    colors: List<Color>? = null,
    durationMs: Int = 2600
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val container = MaterialTheme.colorScheme.primaryContainer
    val onContainer = MaterialTheme.colorScheme.onPrimaryContainer
    val shimmerColors = remember(primary, secondary, container, onContainer, colors) {
        colors ?: listOf(primary, onContainer, secondary, container, primary)
    }

    val infiniteTransition = rememberInfiniteTransition(label = "shimmer_text_transition")
    val shimmerOffset by infiniteTransition.animateFloat(
        initialValue = -260f,
        targetValue = 780f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_text_offset"
    )

    val brush = Brush.linearGradient(
        colors = shimmerColors,
        start = Offset(shimmerOffset, 0f),
        end = Offset(shimmerOffset + 260f, 90f)
    )

    Text(
        text = text,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = style.copy(
            brush = brush,
            fontWeight = fontWeight,
            fontSize = if (fontSize != TextUnit.Unspecified) fontSize else style.fontSize,
            letterSpacing = if (letterSpacing != TextUnit.Unspecified) letterSpacing else style.letterSpacing
        ),
        modifier = modifier
    )
}

/**
 * Pulsing live neon indicator dot for active VPN shield and live auto-playing videos.
 */
@Composable
fun PulsingNeonDot(
    color: Color,
    size: Dp = 7.dp,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulsing_dot_transition")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulsing_dot_scale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size * 1.7f)
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                    alpha = (1.55f - pulse).coerceIn(0.15f, 0.55f)
                }
                .background(color, CircleShape)
        )
        Box(
            modifier = Modifier
                .size(size)
                .background(color, CircleShape)
        )
    }
}

/**
 * Highlighted shimmering creator attribution pill with subtle glowing accent.
 */
@Composable
fun HighlightedCreatorBadge(
    authorName: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val cleanAuthor = authorName.trim().ifBlank { "JUSTFAN Creator" }
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        color = primary.copy(alpha = 0.14f),
        shape = RoundedCornerShape(999.dp),
        modifier = modifier.animatedNeonBorder(
            cornerRadius = 999.dp,
            borderWidth = 1.dp,
            colors = listOf(primary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.primaryContainer, primary),
            durationMs = 4200
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(
                horizontal = if (compact) 7.dp else 9.dp,
                vertical = if (compact) 2.dp else 3.dp
            )
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(if (compact) 10.dp else 12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            ShimmerHighlightText(
                text = cleanAuthor,
                fontSize = if (compact) 10.sp else 11.sp,
                fontWeight = FontWeight.ExtraBold,
                colors = listOf(primary, MaterialTheme.colorScheme.onPrimaryContainer, MaterialTheme.colorScheme.secondary, primary),
                durationMs = 2800
            )
        }
    }
}
