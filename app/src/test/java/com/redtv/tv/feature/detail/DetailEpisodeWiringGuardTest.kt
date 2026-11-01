package com.redtv.tv.feature.detail

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 二.2 的接线守卫：只改纯函数不接线等于没改。钉四处——播放按钮把【下】交给 epDownFocus、
 * 选集下落点格子挂了 focusRequester(downFocus)、下标由 downTargetIndex 现算、
 * 「看到此集」字色走 watchedMarkArgb。源码守卫跑前必须 --rerun-tasks（FROM-CACHE 会假绿）。
 */
class DetailEpisodeWiringGuardTest {

    private val source by lazy {
        listOf("src/main/java/com/redtv/tv/feature/detail/DetailScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/detail/DetailScreen.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 DetailScreen.kt，守卫失效")
    }

    @Test
    fun `播放按钮的下落点钉在选集当前格`() {
        assertTrue("playFocusModifier 没挂 focusProperties { down = epDownFocus }：焦点跟随没接上",
            source.contains("focusProperties { down = epDownFocus }"))
    }

    @Test
    fun `下落点格子挂了 focusRequester`() {
        assertTrue("EpisodeButton 没挂 Modifier.focusRequester(downFocus)",
            source.contains("Modifier.focusRequester(downFocus)"))
    }

    @Test
    fun `下落点下标由纯函数现算`() {
        assertTrue("没调 DetailEpisodeFocus.downTargetIndex(：落点写死就跟不上换线",
            source.contains("DetailEpisodeFocus.downTargetIndex("))
    }

    @Test
    fun `看到此集字色走样式函数`() {
        assertTrue("标记字色没走 DetailEpisodeFocus.watchedMarkArgb()：黄字没接上",
            source.contains("DetailEpisodeFocus.watchedMarkArgb()"))
    }
}
