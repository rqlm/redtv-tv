package com.redtv.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HLS 中插广告探测单测。夹具按 2026-09-30 实测的三种真实播放表形状构造：
 * ffm3u8（每集 2 段广告，第 6/28 分钟）、lzm3u8（每 ~40s 一个复用噪声拼接点）、hhm3u8（干净）。
 */
class HlsAdSkimmerTest {

    /** 生成 segCount 段、每段 sec 秒的播放表；markers 里的下标在该段前打 DISCONTINUITY */
    private fun pl(segCount: Int, sec: Double = 4.0, markers: Set<Int> = emptySet()): String {
        val sb = StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:${sec.toInt()}\n")
        for (i in 0 until segCount) {
            if (i in markers) sb.append("#EXT-X-DISCONTINUITY\n")
            sb.append("#EXTINF:$sec,\n").append("seg").append(i).append(".ts\n")
        }
        return sb.toString()
    }

    @Test
    fun `ffm3u8 形状——两对孤立拼接点夹住的块判为广告窗`() {
        // 690 段 × 4s = 2760s；广告块 356..376s 与 1696..1712s
        val windows = HlsAdSkimmer.adWindowsMs(pl(690, markers = setOf(89, 94, 424, 428)))
        assertEquals(listOf(356_000L..376_000L, 1_696_000L..1_712_000L), windows)
    }

    @Test
    fun `量子天堂那种每 40 秒一个拼接点的复用噪声不得判成广告`() {
        val dense = (10 until 690 step 10).toSet()
        assertTrue(HlsAdSkimmer.adWindowsMs(pl(690, markers = dense)).isEmpty())
    }

    @Test
    fun `火狐那种零拼接点的干净播放表返回空表`() {
        assertTrue(HlsAdSkimmer.adWindowsMs(pl(135)).isEmpty())
    }

    @Test
    fun `片头边缘2%内的块按片头曲处理不跳`() {
        // 4..24s 落在 2760s 的 2%（55.2s）之内
        assertTrue(HlsAdSkimmer.adWindowsMs(pl(690, markers = setOf(1, 6))).isEmpty())
    }

    @Test
    fun `片尾边缘2%内的块不跳`() {
        // 2740..2756s 超出 2760*0.98=2704.8s
        assertTrue(HlsAdSkimmer.adWindowsMs(pl(690, markers = setOf(685, 689))).isEmpty())
    }

    @Test
    fun `块长不足八秒或超过六十秒都不算广告`() {
        assertTrue(HlsAdSkimmer.adWindowsMs(pl(690, markers = setOf(89, 90))).isEmpty())   // 4s
        assertTrue(HlsAdSkimmer.adWindowsMs(pl(690, markers = setOf(89, 110))).isEmpty())  // 84s
    }

    @Test
    fun `EXTINF 带尾逗号与整数秒都能解析`() {
        val text = "#EXTM3U\n" + (0 until 200).joinToString("") { i ->
            val d = if (i % 2 == 0) "4" else "4.000000,"
            (if (i == 50 || i == 55) "#EXT-X-DISCONTINUITY\n" else "") + "#EXTINF:$d\ns$i.ts\n"
        }
        assertEquals(listOf(200_000L..220_000L), HlsAdSkimmer.adWindowsMs(text))
    }

    @Test
    fun `分段数不足或正文为空一律返回空表`() {
        assertTrue(HlsAdSkimmer.adWindowsMs("").isEmpty())
        assertTrue(HlsAdSkimmer.adWindowsMs("#EXTM3U\n").isEmpty())
        assertTrue(HlsAdSkimmer.adWindowsMs(pl(2, markers = setOf(1))).isEmpty())
    }

    @Test
    fun `多码率主表按主表位置解析子表地址`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n2000k/hls/mixed.m3u8\n"
        assertEquals(
            "https://v.x.com/20221111/1763/2000k/hls/mixed.m3u8",
            HlsAdSkimmer.resolveChild(master, "https://v.x.com/20221111/1763/index.m3u8")
        )
        val abs = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nhttps://cdn.y.com/a/mixed.m3u8\n"
        assertEquals("https://cdn.y.com/a/mixed.m3u8", HlsAdSkimmer.resolveChild(abs, "https://v.x.com/x/index.m3u8"))
        assertNull(HlsAdSkimmer.resolveChild("#EXTM3U\n#EXT-X-ENDLIST\n", "https://v.x.com/x/index.m3u8"))
    }

    @Test
    fun `绝对地址原样保留`() {
        assertEquals(
            "https://cdn.y.com/a/mixed.m3u8",
            HlsAdSkimmer.resolveUrl("https://v.x.com/x/index.m3u8", "https://cdn.y.com/a/mixed.m3u8")
        )
    }

    /** 协议相对地址继承主表的 scheme，不能当普通相对路径拼到目录后面 */
    @Test
    fun `协议相对地址继承基址 scheme`() {
        assertEquals(
            "https://cdn.y.com/a/mixed.m3u8",
            HlsAdSkimmer.resolveUrl("https://v.x.com/x/index.m3u8", "//cdn.y.com/a/mixed.m3u8")
        )
        assertEquals(
            "http://cdn.y.com/a/mixed.m3u8",
            HlsAdSkimmer.resolveUrl("http://v.x.com/x/index.m3u8", "//cdn.y.com/a/mixed.m3u8")
        )
    }

    /** 根相对地址只换路径，authority 保留 */
    @Test
    fun `根相对地址保留 host 与端口`() {
        assertEquals(
            "https://v.x.com:8443/abs/mixed.m3u8",
            HlsAdSkimmer.resolveUrl("https://v.x.com:8443/x/index.m3u8", "/abs/mixed.m3u8")
        )
    }

    @Test
    fun `普通相对地址拼在最后一个斜杠之后`() {
        assertEquals(
            "https://v.x.com/x/a/mixed.m3u8",
            HlsAdSkimmer.resolveUrl("https://v.x.com/x/index.m3u8", "a/mixed.m3u8")
        )
    }

    /** 基址只有 host（没有路径）时不能拼出 https:/x 这种断头 URL */
    @Test
    fun `基址无路径也能拼对`() {
        assertEquals(
            "https://v.x.com/a.m3u8",
            HlsAdSkimmer.resolveUrl("https://v.x.com", "a.m3u8")
        )
        assertEquals(
            "https://v.x.com/a.m3u8",
            HlsAdSkimmer.resolveUrl("https://v.x.com/", "a.m3u8")
        )
    }

    @Test
    fun `主表里两种非相对写法都能下钻`() {
        assertEquals(
            "https://v.x.com/root/mixed.m3u8",
            HlsAdSkimmer.resolveChild(
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n/root/mixed.m3u8\n",
                "https://v.x.com/20221111/index.m3u8"
            )
        )
        assertEquals(
            "https://cdn.y.com/a/mixed.m3u8",
            HlsAdSkimmer.resolveChild(
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n//cdn.y.com/a/mixed.m3u8\n",
                "https://v.x.com/20221111/index.m3u8"
            )
        )
    }
}
