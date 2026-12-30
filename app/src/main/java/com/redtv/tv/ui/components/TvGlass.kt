package com.redtv.tv.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.redtv.tv.ui.theme.LocalMotionEnabled
import com.redtv.tv.ui.theme.Motion
import com.redtv.tv.ui.theme.RedtvTokens
import com.redtv.tv.ui.theme.reveal

// 只合成控件自身的色层。无需读取视频帧，也不给海报列表加模糊层。
private val smokedGlass = Brush.verticalGradient(
    listOf(RedtvTokens.ScrimSoft, RedtvTokens.Ink.copy(alpha = 0.88f), Color(0xCD251F1D))
)
private val rubyGlass = Brush.verticalGradient(
    listOf(RedtvTokens.GlassPrimary, RedtvTokens.CrimsonDeep)
)
private val rim = Brush.linearGradient(
    listOf(Color(0x9AFFFFFF), Color(0x26FFFFFF), Color(0x55FFE9D0))
)

internal fun Modifier.tvGlass(shape: Shape = CircleShape, primary: Boolean = false) =
    clip(shape).background(if (primary) rubyGlass else smokedGlass).border(1.dp, rim, shape)

/** 焦点切换时只在按钮顶部移动一束反光，停止后不持续刷新。 */
@Composable
private fun Modifier.glassHighlight(focused: Boolean): Modifier {
    if (!LocalMotionEnabled.current) return this
    val progress by animateFloatAsState(
        if (focused) 1f else 0f, Motion.spec(if (focused) Motion.Focus else Motion.Exit), label = "glassHighlight"
    )
    return drawWithCache {
        val light = Brush.radialGradient(
            listOf(RedtvTokens.GlassLight, Color.Transparent),
            center = Offset.Zero, radius = size.width * 0.65f
        )
        onDrawBehind {
            if (progress > 0f) {
                translate(left = size.width * (progress - 0.25f)) {
                    drawCircle(light, radius = size.width * 0.65f, center = Offset.Zero, alpha = progress)
                }
            }
        }
    }
}

/** 只在图层读动画值。焦点环随焦点立即切换，缩放中断时也能识别落点。 */
@Composable
internal fun Modifier.tvFocusScale(focused: Boolean): Modifier {
    if (!LocalMotionEnabled.current) return this
    val scale by animateFloatAsState(
        if (focused) RedtvTokens.ScaleFocused else 1f,
        Motion.spec(if (focused) Motion.Focus else Motion.Exit), label = "tvFocusScale"
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
internal fun GlassButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Text(
        text = text,
        style = if (primary) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
        fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
        color = if (primary) colors.onPrimary else RedtvTokens.Ivory,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = modifier
            .onFocusChanged { focused = it.hasFocus }
            .tvFocusScale(focused)
            .tvGlass(primary = primary)
            .glassHighlight(focused)
            .reveal(text)
            .then(if (focused) Modifier.border(RedtvTokens.FocusRingWidth, RedtvTokens.Gold, CircleShape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = if (primary) 30.dp else 22.dp, vertical = if (primary) 14.dp else 10.dp)
    )
}
