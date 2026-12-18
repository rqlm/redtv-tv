package com.redtv.tv.core.common

import com.redtv.tv.core.common.EpisodeNaming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 打包线集名口径（用户原话"一行20集导致集数口径失真 这个要想办法解决"）。
 * 用例的集名全部抄自预置库实测：火狐系 hhm3u8 / hhyun 那几条一行装 20 集的线路。
 */
class EpisodeNamingTest {

    // ---- rangeEnd ----

    @Test
    fun `各种写法的范围名都解出右端`() {
        assertEquals(20, EpisodeNaming.rangeEnd("第1-20集"))
        assertEquals(40, EpisodeNaming.rangeEnd("第21-40集"))
        assertEquals(80, EpisodeNaming.rangeEnd("第61~80集完结"))
        assertEquals(66, EpisodeNaming.rangeEnd("第41至66集"))
        assertEquals(81, EpisodeNaming.rangeEnd("第61-81集 完结"))
        assertEquals(40, EpisodeNaming.rangeEnd("21 - 40集"))
    }

    @Test
    fun `单集名与没头没尾的文案解不出范围`() {
        assertNull(EpisodeNaming.rangeEnd("第7集"))
        assertNull(EpisodeNaming.rangeEnd("正片"))
        assertNull(EpisodeNaming.rangeEnd(null))
        // 只有左端没有右端集字，不算范围
        assertNull(EpisodeNaming.rangeEnd("第21-40"))
    }

    // ---- isPackedBlock ----

    @Test
    fun `整块都是范围名且右端递增即打包块`() {
        assertTrue(EpisodeNaming.isPackedBlock(listOf("第1-20集", "第21-40集", "第41-60集", "第61-81集完结")))
        // 一块只有一行也算：预置库里《我是传奇》就是四行装到 101 集
        assertTrue(EpisodeNaming.isPackedBlock(listOf("第1-20集")))
    }

    @Test
    fun `混进行下标命名的块不算打包块`() {
        // 改号会跟已有行号撞车，所以整块保持行下标
        assertFalse(EpisodeNaming.isPackedBlock(listOf("第1-20集", "第2集", "第3集")))
        assertFalse(EpisodeNaming.isPackedBlock(listOf("第1集", "第2集")))
        assertFalse(EpisodeNaming.isPackedBlock(emptyList()))
    }

    @Test
    fun `右端不递增的块不改号`() {
        // 源站把顺序写乱了，按右端改号会让同一块出现两个相同序号
        assertFalse(EpisodeNaming.isPackedBlock(listOf("第41-60集", "第21-40集")))
        assertFalse(EpisodeNaming.isPackedBlock(listOf("第1-20集", "第21-20集")))
    }

    @Test
    fun `每行只装一集时按行下标已经是对的 不动`() {
        // 写成区间但其实一集一行（右端 3 对 3 行），改号只会把第 1 行推到 1、第 2 行推到 2——白折腾
        assertFalse(EpisodeNaming.isPackedBlock(listOf("第1-1集", "第2-2集", "第3-3集")))
    }

    @Test
    fun `一行装两集就按跨度读`() {
        // 判据是"最大右端 > 行数"，两行覆盖 4 集是真打包
        assertTrue(EpisodeNaming.isPackedBlock(listOf("第1-2集", "第3-4集")))
        assertEquals(4, EpisodeNaming.blockEpisodeCount(listOf("第1-2集", "第3-4集")))
    }

    // ---- blockEpisodeCount / episodeIndexOf ----

    @Test
    fun `打包块的集数取最大范围右端`() {
        val names = listOf("第21-40集", "第41-60集", "第61-80集", "第81-101集完结")
        assertEquals(101, EpisodeNaming.blockEpisodeCount(names))
        assertEquals(listOf(40, 60, 80, 101), names.indices.map { EpisodeNaming.episodeIndexOf(names, it) })
    }

    @Test
    fun `普通块保持行数与行下标`() {
        val names = listOf("第1集", "第2集", "第3集")
        assertEquals(3, EpisodeNaming.blockEpisodeCount(names))
        assertEquals(listOf(1, 2, 3), names.indices.map { EpisodeNaming.episodeIndexOf(names, it) })
    }

    @Test
    fun `改号后的序号严格递增且顶到真实集数`() {
        // MAX(episode_index) 就是全库读的"集数"口径，改号必须让它等于真实集数
        val names = listOf("第1-20集", "第21-40集", "第41-60集", "第61-81集完结")
        val indexes = names.indices.map { EpisodeNaming.episodeIndexOf(names, it) }
        assertEquals(81, indexes.max())
        assertEquals(indexes.sorted(), indexes.distinct().sorted())
    }
}
