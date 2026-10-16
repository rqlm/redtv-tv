package com.redtv.tv.feature.home

import com.redtv.tv.core.data.VideoBriefDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeGridTest {

    private fun videos(count: Int, idBase: Long = 1000L) =
        (0 until count).map { VideoBriefDto(id = idBase + it, title = "片$it") }

    @Test
    fun `只有恒在三项时页头是3`() {
        assertEquals(3, HomeGrid.headerItemCount(hasOfflineNotice = false, hasContinueWatch = false, hasGrid = false))
    }

    @Test
    fun `断网加续播加网格时页头是6`() {
        assertEquals(6, HomeGrid.headerItemCount(hasOfflineNotice = true, hasContinueWatch = true, hasGrid = true))
    }

    @Test
    fun `空片库不占网格标题那一项`() {
        assertEquals(5, HomeGrid.headerItemCount(hasOfflineNotice = true, hasContinueWatch = true, hasGrid = false))
    }

    @Test
    fun `行数向上取整`() {
        assertEquals(0, HomeGrid.gridRowCount(0))
        assertEquals(1, HomeGrid.gridRowCount(1))
        assertEquals(1, HomeGrid.gridRowCount(4))
        assertEquals(2, HomeGrid.gridRowCount(5))
        assertEquals(219, HomeGrid.gridRowCount(876))
    }

    @Test
    fun `行下标从页头之后起算`() {
        assertEquals(6, HomeGrid.rowItemIndex(headerCount = 6, rowIndex = 0))
        assertEquals(7, HomeGrid.rowItemIndex(headerCount = 6, rowIndex = 1))
    }

    @Test
    fun `按行切片每行四张`() {
        val all = videos(9)
        assertEquals(listOf(1000L, 1001L, 1002L, 1003L), HomeGrid.rowSlice(all, 0).map { it.id })
        assertEquals(listOf(1004L, 1005L, 1006L, 1007L), HomeGrid.rowSlice(all, 1).map { it.id })
    }

    @Test
    fun `末行不满四张就几张`() {
        val all = videos(9)
        assertEquals(listOf(1008L), HomeGrid.rowSlice(all, 2).map { it.id })
    }

    @Test
    fun `行起点越界返回空`() {
        assertTrue(HomeGrid.rowSlice(videos(9), 3).isEmpty())
    }

    @Test
    fun `网格键按列表位次映射到所在行`() {
        val all = videos(9)
        // 第 0 张在第一行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-1000", all, headerCount = 6))
        // 第 3 张仍在第一行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-1003", all, headerCount = 6))
        // 第 4 张起进第二行
        assertEquals(7, HomeGrid.focusKeyToRowItem("grid-1004", all, headerCount = 6))
        // 第 8 张在第三行
        assertEquals(8, HomeGrid.focusKeyToRowItem("grid-1008", all, headerCount = 6))
    }

    @Test
    fun `页头项的键不必滚返回空`() {
        val all = videos(9)
        assertNull(HomeGrid.focusKeyToRowItem("resume-1004", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("latest-1004", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("banner", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("settings", all, headerCount = 6))
    }

    @Test
    fun `空键与非数字键返回空`() {
        val all = videos(9)
        assertNull(HomeGrid.focusKeyToRowItem(null, all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("grid-abc", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("grid-", all, headerCount = 6))
    }

    @Test
    fun `片库里查不到的id返回空`() {
        assertNull(HomeGrid.focusKeyToRowItem("grid-77777", videos(9), headerCount = 6))
    }

    @Test
    fun `重复id取第一个命中`() {
        val dup = listOf(
            VideoBriefDto(id = 5L, title = "第一部"),
            VideoBriefDto(id = 9L, title = "夹在中间"),
            VideoBriefDto(id = 7L, title = "占位"),
            VideoBriefDto(id = 8L, title = "占位"),
            VideoBriefDto(id = 5L, title = "第二部同名id")
        )
        // id=5 第一次出现在下标 0 → 第一行；若误取最后一个命中（下标 4）会滚到第二行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-5", dup, headerCount = 6))
    }

    @Test
    fun `每一张卡的键都能被自己的行号找回`() {
        val all = videos(37)
        all.forEachIndexed { index, video ->
            val item = HomeGrid.focusKeyToRowItem("grid-${video.id}", all, headerCount = 6)
            assertEquals(HomeGrid.rowItemIndex(6, index / HomeGrid.COLUMNS), item)
            // 找回的那一行确实包含这张卡
            assertTrue(HomeGrid.rowSlice(all, index / HomeGrid.COLUMNS).any { it.id == video.id })
        }
    }
}
