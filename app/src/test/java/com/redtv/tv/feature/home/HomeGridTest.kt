package com.redtv.tv.feature.home

import com.redtv.tv.core.data.ProgressItemDto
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
        assertEquals(3, HomeGrid.headerItemCount(HomeHeaderFlags(false, false, false)))
    }

    @Test
    fun `断网加续播加网格时页头是6`() {
        assertEquals(6, HomeGrid.headerItemCount(HomeHeaderFlags(true, true, true)))
    }

    @Test
    fun `空片库不占网格标题那一项`() {
        assertEquals(5, HomeGrid.headerItemCount(HomeHeaderFlags(true, true, false)))
    }

    @Test
    fun `页头计数覆盖三开关的全部八种组合`() {
        mapOf(
            HomeHeaderFlags(false, false, false) to 3,
            HomeHeaderFlags(true, false, false) to 4,
            HomeHeaderFlags(false, true, false) to 4,
            HomeHeaderFlags(false, false, true) to 4,
            HomeHeaderFlags(true, true, false) to 5,
            HomeHeaderFlags(true, false, true) to 5,
            HomeHeaderFlags(false, true, true) to 5,
            HomeHeaderFlags(true, true, true) to 6
        ).forEach { (flags, expected) ->
            assertEquals("$flags", expected, HomeGrid.headerItemCount(flags))
        }
    }

    @Test
    fun `页头开关从首页状态同一处组装`() {
        // 每态只让一个开关为真；hasContinueWatch/hasGrid 映射互换时这里必须变红（T4 审查 Minor-1）
        listOf(
            Triple(HomeUiState(), HomeHeaderFlags(false, false, false), "全空"),
            Triple(
                HomeUiState(isOnline = false),
                HomeHeaderFlags(hasOfflineNotice = true, hasContinueWatch = false, hasGrid = false),
                "仅断网"
            ),
            Triple(
                HomeUiState(continueWatch = listOf(ProgressItemDto())),
                HomeHeaderFlags(hasOfflineNotice = false, hasContinueWatch = true, hasGrid = false),
                "仅续播"
            ),
            Triple(
                HomeUiState(allVideos = videos(1)),
                HomeHeaderFlags(hasOfflineNotice = false, hasContinueWatch = false, hasGrid = true),
                "仅片库"
            ),
            Triple(
                HomeUiState(
                    isOnline = false,
                    continueWatch = listOf(ProgressItemDto()),
                    allVideos = videos(1)
                ),
                HomeHeaderFlags(hasOfflineNotice = true, hasContinueWatch = true, hasGrid = true),
                "三项全亮"
            )
        ).forEach { (state, expected, label) ->
            assertEquals(label, expected, HomeGrid.headerFlags(state))
        }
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
        // 无 grid- 前缀的纯数字键也不许当成网格行——只有这条输入能区分"有/无前缀闸门"
        assertNull(HomeGrid.focusKeyToRowItem("1004", all, headerCount = 6))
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

    @Test
    fun `列数可覆盖默认四列`() {
        // 显式传非默认 columns，证明三处函数真按传入列数算，而不是把 COLUMNS 写死在函数体里
        assertEquals(3, HomeGrid.gridRowCount(7, columns = 3))
        val five = videos(5, idBase = 1L)
        // 3 列网格第 1 行（下标从 0 起）放的是第 4、5 张
        assertEquals(listOf(five[3], five[4]), HomeGrid.rowSlice(five, rowIndex = 1, columns = 3))
        // id=4 在五元素列表里位次 3，按 3 列算落在第 1 行 → item = headerCount + 1
        assertEquals(6 + 1, HomeGrid.focusKeyToRowItem("grid-${five[3].id}", five, headerCount = 6, columns = 3))
    }

    @Test
    fun `行下标从0起算不含页头`() {
        val all = videos(9)
        // 与 focusKeyToRowItem 的唯一区别：这里返回「第几行」，页头多厚都不参与
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-1000", all))
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-1003", all))
        assertEquals(1, HomeGrid.focusKeyToRowIndex("grid-1004", all))
        assertEquals(2, HomeGrid.focusKeyToRowIndex("grid-1008", all))
    }

    @Test
    fun `行下标只认grid前缀的网格键`() {
        val all = videos(9)
        assertNull(HomeGrid.focusKeyToRowIndex(null, all))
        assertNull(HomeGrid.focusKeyToRowIndex("banner", all))
        assertNull(HomeGrid.focusKeyToRowIndex("resume-1004", all))
        assertNull(HomeGrid.focusKeyToRowIndex("latest-1004", all))
        assertNull(HomeGrid.focusKeyToRowIndex("settings", all))
        assertNull(HomeGrid.focusKeyToRowIndex("grid-abc", all))
        assertNull(HomeGrid.focusKeyToRowIndex("grid-", all))
        // 无前缀纯数字键不许当成网格行
        assertNull(HomeGrid.focusKeyToRowIndex("1004", all))
        // 片库里查不到的 id（静默刷新后位次没了）返回空
        assertNull(HomeGrid.focusKeyToRowIndex("grid-77777", all))
    }

    @Test
    fun `行下标重复id取第一个命中`() {
        val dup = listOf(
            VideoBriefDto(id = 5L, title = "第一部"),
            VideoBriefDto(id = 9L, title = "夹在中间"),
            VideoBriefDto(id = 7L, title = "占位"),
            VideoBriefDto(id = 8L, title = "占位"),
            VideoBriefDto(id = 5L, title = "第二部同名id")
        )
        // 取第一个命中 → 第 0 行；若误取最后一个命中（下标 4）会算成第 1 行
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-5", dup))
    }

    @Test
    fun `行下标列数可覆盖`() {
        // videos(5, idBase=1L) → id 1..5 依次占列表位次 0..4
        val five = videos(5, idBase = 1L)
        // 1 列：位次即行号
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-1", five, columns = 1))
        assertEquals(3, HomeGrid.focusKeyToRowIndex("grid-4", five, columns = 1))
        // 3 列：位次 0..2 在第一行，位次 3 起进第二行
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-1", five, columns = 3))
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-3", five, columns = 3))
        assertEquals(1, HomeGrid.focusKeyToRowIndex("grid-4", five, columns = 3))
    }

    @Test
    fun `行下标加上页头就是item下标`() {
        val all = videos(37)
        all.forEachIndexed { index, video ->
            val rowIndex = HomeGrid.focusKeyToRowIndex("grid-${video.id}", all)
            assertEquals(
                HomeGrid.rowItemIndex(6, index / HomeGrid.COLUMNS),
                HomeGrid.rowItemIndex(6, rowIndex!!)
            )
            // 两个函数不许各算一套：item 口径始终 = 页头 + 行口径
            assertEquals(
                HomeGrid.focusKeyToRowItem("grid-${video.id}", all, headerCount = 6),
                HomeGrid.rowItemIndex(6, rowIndex)
            )
        }
    }
}
