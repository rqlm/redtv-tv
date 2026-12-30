package com.redtv.tv

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.ui.components.VideoCard
import com.redtv.tv.ui.theme.RedtvTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 固定本地数据，无网络和磁盘海报。用真实窗口帧统计，不能把 Compose 测试时钟当成帧率。 */
@SdkSuppress(minSdkVersion = 24)
class MotionFlowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun scrollLongCatalog() {
        val cards = List(1200) { VideoBriefDto(id = it + 1L, title = "第${it + 1}部 · 长片名滚动与焦点测试") }
        val frames = mutableListOf<Long>()
        val done = CountDownLatch(1)
        val start = mutableStateOf(false)
        var visible = 0
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            frames.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION))
        }
        val window = rule.activity.window
        rule.setContent {
            RedtvTheme {
                val grid = rememberLazyGridState()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(6), state = grid,
                    contentPadding = PaddingValues(24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    items(cards.size, key = { it }) { VideoCard(cards[it], {}) }
                }
                DisposableEffect(start.value) {
                    val clock = Choreographer.getInstance()
                    val callback = object : Choreographer.FrameCallback {
                        var i = 0
                        override fun doFrame(frameTimeNanos: Long) {
                            if (i == 30) window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
                            grid.dispatchRawDelta(32f)
                            if (++i < 210) clock.postFrameCallback(this)
                            else {
                                visible = grid.firstVisibleItemIndex
                                done.countDown()
                            }
                        }
                    }
                    if (start.value) clock.postFrameCallback(callback)
                    onDispose {
                        clock.removeFrameCallback(callback)
                        if (callback.i > 30) window.removeOnFrameMetricsAvailableListener(listener)
                    }
                }
            }
        }
        rule.runOnIdle { start.value = true }
        rule.waitForIdle()
        assertTrue("滚动没有完成", done.await(60, TimeUnit.SECONDS))
        rule.runOnIdle {
            assertTrue("滚动未超过首屏", visible > 24)
            assertTrue("帧样本不足", frames.size > 60)
            frames.sort()
            fun percentile(p: Int) = frames[(frames.size - 1) * p / 100] / 1_000_000.0
            Log.i("MotionFlow", "index=$visible frames=${frames.size} p50=${percentile(50)} " +
                "p95=${percentile(95)} over16ms=${frames.count { it > 16_666_667 }}")
        }
    }
}
