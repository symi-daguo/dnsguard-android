package io.github.dnsguard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp

/** Liquid Glass design tokens - premium ink + gold, aligned with the 大锅 brand. */
object Ds {
    val Ink = Color(0xFF0B1220)
    val InkDeep = Color(0xFF060B14)
    val InkSoft = Color(0xFF111C2E)
    val Gold = Color(0xFFD6A856)
    val GoldLight = Color(0xFFF2D9A0)
    val GoldDim = Color(0x66D6A856)
    val Cyan = Color(0xFF5BC8E8)
    val Green = Color(0xFF4FD1A5)
    val Red = Color(0xFFE8756A)
    val Text = Color(0xFFF5F1E8)
    val TextMuted = Color(0xFFA8B4C8)
    val Glass = Color(0x14FFFFFF)
    val GlassStrong = Color(0x24FFFFFF)
    val Stroke = Color(0x33FFFFFF)
    val StrokeGold = Color(0x66D6A856)

    val RadiusL = 24.dp
    val RadiusM = 16.dp
    val RadiusS = 12.dp

    val SpXs = 4.dp
    val SpSm = 8.dp
    val SpMd = 16.dp
    val SpLg = 24.dp
    val SpXl = 32.dp
}

/**
 * Full-bleed background: a seamless vertical gradient plus three soft ambient
 * blobs anchored to corners. Every layer fills the whole screen so there is no
 * visible seam or cut-off between the tinted top and the dark bottom.
 */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Color(0xFF0E1626),
                0.45f to Color(0xFF0A1220),
                1f to Color(0xFF060B14),
            )
        )
    ) {
        // Three anchored OVAL halos, matching the elliptical 大锅 logo.
        Box(
            Modifier.fillMaxSize().drawBehind {
                val w = size.width
                val h = size.height
                fun oval(cx: Float, cy: Float, rx: Float, ry: Float, inner: Color, outer: Color) {
                    drawOval(
                        brush = Brush.radialGradient(
                            colors = listOf(inner, outer),
                            center = Offset(cx, cy),
                            radius = rx,
                        ),
                        topLeft = Offset(cx - rx, cy - ry),
                        size = androidx.compose.ui.geometry.Size(rx * 2, ry * 2),
                    )
                }
                oval(w * 0.14f, h * 0.12f, w * 0.80f, h * 0.46f, Color(0x3A6B5BC8), Color(0x006B5BC8))
                oval(w * 0.90f, h * 0.80f, w * 0.74f, h * 0.42f, Color(0x2E49C6E8), Color(0x0049C6E8))
                oval(w * 0.78f, h * 0.36f, w * 0.54f, h * 0.30f, Color(0x1ED6A856), Color(0x00D6A856))
            }
        )
    }
}

/** Translucent card with hairline border and top-edge specular highlight. */
@Composable
fun Modifier.glassCard(
    shape: Shape = RoundedCornerShape(Ds.RadiusL),
    borderColor: Color = Ds.Stroke,
): Modifier = this
    .clip(shape)
    .background(Ds.Glass)
    .drawBehind {
        drawTopHighlight(size, shape)
    }
    .border(1.dp, borderColor, shape)

private fun DrawScope.drawTopHighlight(size: androidx.compose.ui.geometry.Size, shape: Shape) {
    val w = size.width
    drawLine(
        brush = Brush.horizontalGradient(
            0f to Color.Transparent,
            0.3f to Color(0x55FFFFFF),
            0.7f to Color(0x33FFFFFF),
            1f to Color.Transparent,
        ),
        start = Offset(w * 0.08f, 1f),
        end = Offset(w * 0.92f, 1f),
        strokeWidth = 1.5.dp.toPx(),
    )
}

/** TV remote friendly: D-pad / Enter activation and visible focus ring. */
@Composable
fun Modifier.tvFocusable(
    enabled: Boolean = true,
    onActivate: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused }
        .focusable(enabled, interaction)
        .onKeyEvent { e ->
            if (e.type == KeyEventType.KeyUp &&
                (e.key == Key.Enter || e.key == Key.DirectionCenter || e.key == Key.Spacebar)
            ) {
                onActivate()
                true
            } else false
        }
        .border(
            width = if (focused) 2.dp else 0.dp,
            color = if (focused) Ds.Gold else Color.Transparent,
            shape = RoundedCornerShape(Ds.RadiusM),
        )
        .clickable(interaction, null, enabled, onClick = onActivate)
}
