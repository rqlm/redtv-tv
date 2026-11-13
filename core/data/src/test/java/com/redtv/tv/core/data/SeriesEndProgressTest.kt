package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 片尾落库（2026-10-18 裁定：「看到片尾即算看完，加上」）。
 *
 * 此前片尾只提示三秒就退回，一条进度都不写（`reportOnExit` 刻意跳过 STATE_ENDED），
 * 所以「看完」这件事只有靠周期上报碰运气撞上 85% 才会成立。
 * 这里钉的是补写那一对数该怎么取，以及取完确实被判成看完。
 */
class SeriesEndProgressTest {

    @Test
    fun `片尾把位置写成时长本身`() {
        assertEquals(1200 to 1200, WatchProgressRules.endOfSeriesPoint(1200))
    }

    @Test
    fun `拿不到时长时一条都不写`() {
        // Media3 取不到时长写 0：0/0 既过不了 isFinished 的门槛，又会把已有的真实续播点冲没
        assertEquals(null, WatchProgressRules.endOfSeriesPoint(0))
        assertEquals(null, WatchProgressRules.endOfSeriesPoint(-1))
    }

    @Test
    fun `补写的这一对数确实判成看完`() {
        val point = WatchProgressRules.endOfSeriesPoint(durationSec = 60)!!

        assertTrue(
            WatchProgressRules.isFinished(
                episodeIndex = 8,
                episodeCount = 8,
                positionSec = point.first,
                durationSec = point.second
            )
        )
    }

    @Test
    fun `末集之前的片尾不能靠这一对数判成看完`() {
        // 中间集播完会直接续下一集，episodeIndex 追不上 episodeCount，所以这套写法不会把半部剧标成看完
        val point = WatchProgressRules.endOfSeriesPoint(durationSec = 60)!!

        assertFalse(
            WatchProgressRules.isFinished(
                episodeIndex = 3,
                episodeCount = 8,
                positionSec = point.first,
                durationSec = point.second
            )
        )
    }
}
