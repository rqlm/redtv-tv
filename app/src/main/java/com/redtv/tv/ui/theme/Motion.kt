package com.redtv.tv.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationInstance
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.request.ImageRequest
import com.redtv.tv.R
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull

// 缓存命中由 Coil 直接展示，只给轮播和详情的大图做解码完成过渡。
@Composable
internal fun posterRequest(url: String?): Any? {
    if (url.isNullOrBlank() || !LocalMotionEnabled.current) return url
    val context = LocalContext.current
    return remember(context, url) {
        ImageRequest.Builder(context).data(url).crossfade(Motion.Content).build()
    }
}

internal object Motion {
    const val Press = 80
    const val Exit = 110
    const val Focus = 130
    const val Content = 150
    const val Page = 210
    const val Scroll = 300
    val ease = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    fun <T> spec(ms: Int) = tween<T>(ms, easing = ease)
}

internal val LocalMotionEnabled = staticCompositionLocalOf { true }

// Compose 自己处理非零倍速。自动翻页、字幕滚动和无限转圈需要显式停掉。
@Composable
internal fun systemMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val key = Settings.Global.ANIMATOR_DURATION_SCALE
    fun enabled() = Settings.Global.getFloat(resolver, key, 1f) > 0f
    var running by remember(resolver) { mutableStateOf(enabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { running = enabled() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer)
        running = enabled()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return running
}

/** 原位更换文案。只保留最新语义与焦点，快速反复切换时接续当前亮度。 */
@Composable
internal fun Modifier.reveal(value: Any?, enter: Boolean = false): Modifier {
    if (!LocalMotionEnabled.current) return this
    val opacity = remember { Animatable(if (enter) 0.55f else 1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(value) {
        if (first) {
            first = false
            if (!enter) return@LaunchedEffect
        } else if (opacity.value >= 0.99f) {
            opacity.snapTo(0.72f)
        }
        opacity.animateTo(1f, Motion.spec(Motion.Content))
    }
    return graphicsLayer { alpha = opacity.value }
}

/** 仅用于不可交互的浮层。退场保留最后一帧，防止提示变空或时间归零。 */
@Composable
internal fun <T : Any> MotionOverlay(
    value: T?,
    modifier: Modifier = Modifier,
    direction: Int = 0,
    content: @Composable (T) -> Unit
) {
    if (!LocalMotionEnabled.current) {
        if (value != null) Box(modifier) { content(value) }
        return
    }
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = value != null
    AnimatedVisibility(
        visibleState = visible,
        modifier = modifier,
        enter = fadeIn(Motion.spec(Motion.Content)) +
            slideInVertically(Motion.spec(Motion.Content)) { direction * (it / 10) },
        exit = fadeOut(Motion.spec(Motion.Exit)) +
            slideOutVertically(Motion.spec(Motion.Exit)) { direction * (it / 12) }
    ) {
        var last by remember { mutableStateOf(value) }
        if (value != null) SideEffect { last = value }
        (value ?: last)?.let { content(it) }
    }
}

/** 点击、键盘与指针共享反馈。按压优先，拖出或取消时也能恢复。 */
internal object ControlIndication : Indication {
    @Composable
    override fun rememberUpdatedInstance(interactionSource: InteractionSource): IndicationInstance {
        val enabled = LocalMotionEnabled.current
        val intensity = remember(interactionSource, enabled) { Animatable(0f) }
        LaunchedEffect(interactionSource, enabled) {
            var hover = false
            var down = false
            interactionSource.interactions.mapNotNull { event ->
                when (event) {
                    is PressInteraction.Press -> down = true
                    is PressInteraction.Release, is PressInteraction.Cancel -> down = false
                    is HoverInteraction.Enter -> hover = true
                    is HoverInteraction.Exit -> hover = false
                    else -> return@mapNotNull null
                }
                when {
                    down -> 0.16f
                    hover -> 0.08f
                    else -> 0f
                }
            }.distinctUntilChanged().collectLatest { target ->
                if (!enabled) intensity.snapTo(target)
                else intensity.animateTo(target, Motion.spec(if (down) Motion.Press else Motion.Exit))
            }
        }
        return remember(intensity) {
            object : IndicationInstance {
                override fun ContentDrawScope.drawIndication() {
                    drawContent()
                    if (intensity.value > 0f) drawRoundRect(
                        Color.White, cornerRadius = CornerRadius(12.dp.toPx()), alpha = intensity.value
                    )
                }
            }
        }
    }
}

@Composable
internal fun LoadingIndicator(color: Color, modifier: Modifier = Modifier, strokeWidth: Dp = 4.dp) {
    if (LocalMotionEnabled.current) {
        CircularProgressIndicator(modifier = modifier, color = color, strokeWidth = strokeWidth)
    } else {
        val label = stringResource(R.string.player_loading)
        Box(modifier.size(40.dp).progressSemantics().semantics { contentDescription = label }.drawBehind {
            val stroke = strokeWidth.toPx()
            val radius = (size.minDimension - stroke).coerceAtLeast(0f) / 2
            drawCircle(color, radius, style = Stroke(stroke))
            drawCircle(color, radius / 3)
        })
    }
}
