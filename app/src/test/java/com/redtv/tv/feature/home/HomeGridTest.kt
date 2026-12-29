package com.redtv.tv.feature.home

import com.redtv.tv.core.data.ProgressItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeGridTest {

    /** 首页网格的入参是「目录 id 列表」——卡面由分页窗口按全局下标回表取，不在这里参与算术 */
    private fun ids(count: Int, idBase: Long = 1000L) = (0 until count).map { idBase + it }

    private val homeScreenSource by lazy {
        listOf(
            "src/main/java/com/redtv/tv/feature/home/HomeScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt"
        ).map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 HomeScreen.kt，守卫失效")
    }

    @Test
    fun rowReadsOnlyItsOwnFiveIdsInALargeCatalog() {
        var reads = 0
        val ids = object : AbstractList<Long>() {
            override val size = 20_000
            override fun get(index: Int): Long {
                reads++
                return index.toLong()
            }
        }
        assertEquals(listOf(50L, 51L, 52L, 53L, 54L), HomeGrid.rowSlice(ids, 10).toList())
        assertEquals(5, reads)
    }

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
                HomeUiState(catalogIds = ids(1)),
                HomeHeaderFlags(hasOfflineNotice = false, hasContinueWatch = false, hasGrid = true),
                "仅片库"
            ),
            Triple(
                HomeUiState(
                    isOnline = false,
                    continueWatch = listOf(ProgressItemDto()),
                    catalogIds = ids(1)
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
        assertEquals(1, HomeGrid.gridRowCount(5))
        assertEquals(2, HomeGrid.gridRowCount(6))
        assertEquals(176, HomeGrid.gridRowCount(876))
    }

    @Test
    fun `行下标从页头之后起算`() {
        assertEquals(6, HomeGrid.rowItemIndex(headerCount = 6, rowIndex = 0))
        assertEquals(7, HomeGrid.rowItemIndex(headerCount = 6, rowIndex = 1))
    }

    @Test
    fun `按行切片每行五张`() {
        val all = ids(12)
        assertEquals(listOf(1000L, 1001L, 1002L, 1003L, 1004L), HomeGrid.rowSlice(all, 0))
        assertEquals(listOf(1005L, 1006L, 1007L, 1008L, 1009L), HomeGrid.rowSlice(all, 1))
    }

    @Test
    fun `末行不满五张就几张`() {
        val all = ids(12)
        assertEquals(listOf(1010L, 1011L), HomeGrid.rowSlice(all, 2))
    }

    @Test
    fun `行起点越界返回空`() {
        assertTrue(HomeGrid.rowSlice(ids(12), 3).isEmpty())
    }

    @Test
    fun `网格键按列表位次映射到所在行`() {
        val all = ids(9)
        // 第 0 张在第一行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-1000", all, headerCount = 6))
        // 第 4 张仍在第一行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-1004", all, headerCount = 6))
        // 第 5 张起进第二行
        assertEquals(7, HomeGrid.focusKeyToRowItem("grid-1005", all, headerCount = 6))
        // 第 8 张仍在第二行
        assertEquals(7, HomeGrid.focusKeyToRowItem("grid-1008", all, headerCount = 6))
    }

    @Test
    fun `页头项的键不必滚返回空`() {
        val all = ids(9)
        assertNull(HomeGrid.focusKeyToRowItem("resume-1004", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("latest-1004", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("banner", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("settings", all, headerCount = 6))
    }

    @Test
    fun `空键与非数字键返回空`() {
        val all = ids(9)
        assertNull(HomeGrid.focusKeyToRowItem(null, all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("grid-abc", all, headerCount = 6))
        assertNull(HomeGrid.focusKeyToRowItem("grid-", all, headerCount = 6))
        // 无 grid- 前缀的纯数字键也不许当成网格行——只有这条输入能区分"有/无前缀闸门"
        assertNull(HomeGrid.focusKeyToRowItem("1004", all, headerCount = 6))
    }

    @Test
    fun `片库里查不到的id返回空`() {
        assertNull(HomeGrid.focusKeyToRowItem("grid-77777", ids(9), headerCount = 6))
    }

    @Test
    fun `重复id取第一个命中`() {
        val dup = listOf(5L, 9L, 7L, 8L, 6L, 5L)
        // id=5 第一次出现在下标 0 → 第一行；若误取最后一个命中（下标 5）会滚到第二行
        assertEquals(6, HomeGrid.focusKeyToRowItem("grid-5", dup, headerCount = 6))
    }

    @Test
    fun `每一张卡的键都能被自己的行号找回`() {
        val all = ids(37)
        all.forEachIndexed { index, id ->
            val item = HomeGrid.focusKeyToRowItem("grid-$id", all, headerCount = 6)
            assertEquals(HomeGrid.rowItemIndex(6, index / HomeGrid.COLUMNS), item)
            // 找回的那一行确实包含这张卡
            assertTrue(HomeGrid.rowSlice(all, index / HomeGrid.COLUMNS).contains(id))
        }
    }

    @Test
    fun `列数可覆盖默认五列`() {
        // 显式传非默认 columns，证明三处函数真按传入列数算，而不是把 COLUMNS 写死在函数体里
        assertEquals(3, HomeGrid.gridRowCount(7, columns = 3))
        val five = ids(5, idBase = 1L)
        // 3 列网格第 1 行（下标从 0 起）放的是第 4、5 张
        assertEquals(listOf(five[3], five[4]), HomeGrid.rowSlice(five, rowIndex = 1, columns = 3))
        // id=4 在五元素列表里位次 3，按 3 列算落在第 1 行 → item = headerCount + 1
        assertEquals(6 + 1, HomeGrid.focusKeyToRowItem("grid-${five[3]}", five, headerCount = 6, columns = 3))
    }

    @Test
    fun `行下标从0起算不含页头`() {
        val all = ids(9)
        // 与 focusKeyToRowItem 的唯一区别：这里返回「第几行」，页头多厚都不参与
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-1000", all))
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-1004", all))
        assertEquals(1, HomeGrid.focusKeyToRowIndex("grid-1005", all))
        assertEquals(1, HomeGrid.focusKeyToRowIndex("grid-1008", all))
    }

    @Test
    fun `行下标只认grid前缀的网格键`() {
        val all = ids(9)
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
        val dup = listOf(5L, 9L, 7L, 8L, 6L, 5L)
        // 取第一个命中 → 第 0 行；若误取最后一个命中（下标 5）会算成第 1 行
        assertEquals(0, HomeGrid.focusKeyToRowIndex("grid-5", dup))
    }

    @Test
    fun `行下标列数可覆盖`() {
        // ids(5, idBase=1L) → id 1..5 依次占列表位次 0..4
        val five = ids(5, idBase = 1L)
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
        val all = ids(37)
        all.forEachIndexed { index, id ->
            val rowIndex = HomeGrid.focusKeyToRowIndex("grid-$id", all)
            assertEquals(
                HomeGrid.rowItemIndex(6, index / HomeGrid.COLUMNS),
                HomeGrid.rowItemIndex(6, rowIndex!!)
            )
            // 两个函数不许各算一套：item 口径始终 = 页头 + 行口径
            assertEquals(
                HomeGrid.focusKeyToRowItem("grid-$id", all, headerCount = 6),
                HomeGrid.rowItemIndex(6, rowIndex)
            )
        }
    }

    @Test
    fun `行内位次换算成全局下标`() {
        val all = ids(37)
        // HomeScreen 用 rowSlice 决定一行有几张卡，又用 cardIndex 去分页数据里取卡面：
        // 这两个口径必须严格互逆，否则"滚到第 N 行、显示的是第 M 行的片"
        (0 until HomeGrid.gridRowCount(all.size)).forEach { rowIndex ->
            val row = HomeGrid.rowSlice(all, rowIndex)
            row.forEachIndexed { column, id ->
                val global = HomeGrid.cardIndex(rowIndex, column)
                assertEquals("第 $rowIndex 行第 $column 列", id, all[global])
                // 全局下标连续铺满，末行不足五张也不留空洞
                assertEquals(rowIndex * HomeGrid.COLUMNS + column, global)
            }
        }
        // 末行起点 = 行号 × 列数；最后一张的全局下标由它在本行的列位算出（37 除 5 余 2，末行两张）
        val lastRowIndex = HomeGrid.gridRowCount(all.size) - 1
        val lastRowSlice = HomeGrid.rowSlice(all, lastRowIndex)
        assertEquals(lastRowIndex * HomeGrid.COLUMNS, HomeGrid.cardIndex(lastRowIndex, 0))
        assertEquals(all.size - 1, HomeGrid.cardIndex(lastRowIndex, lastRowSlice.lastIndex))
    }

    @Test
    fun `列数覆盖时全局下标同口径`() {
        val five = ids(5, idBase = 1L)
        // 3 列：第二行（rowIndex=1）的第三列 = 位次 5，但列表只有 5 张，所以按 3 列只到位次 4
        assertEquals(3, HomeGrid.cardIndex(1, 0, columns = 3))
        assertEquals(4, HomeGrid.cardIndex(1, 1, columns = 3))
        (0 until HomeGrid.gridRowCount(five.size, columns = 3)).forEach { rowIndex ->
            HomeGrid.rowSlice(five, rowIndex, columns = 3).forEachIndexed { column, id ->
                assertEquals(id, five[HomeGrid.cardIndex(rowIndex, column, columns = 3)])
            }
        }
    }

    @Test
    fun `六千条目录最后一行仍能定位`() {
        // 改造前首页只取前 1500 条；分页化后目录是全量，深处的行必须算得出来
        val all = ids(6000, idBase = 1L)
        assertEquals(1200, HomeGrid.gridRowCount(all.size))
        val lastRow = HomeGrid.gridRowCount(all.size) - 1
        // 最后一张（位次 5999）落在第 1199 行 → item = 页头 + 1199
        assertEquals(lastRow, HomeGrid.focusKeyToRowIndex("grid-6000", all))
        assertEquals(6 + lastRow, HomeGrid.focusKeyToRowItem("grid-6000", all, headerCount = 6))
        assertEquals(5999, HomeGrid.cardIndex(lastRow, HomeGrid.COLUMNS - 1))
        assertTrue(HomeGrid.rowSlice(all, lastRow).contains(6000L))
        // 6000 正好整除五列；再多一条就成了「尾行只剩一张」，深处的末行也不能算错
        val odd = ids(6001, idBase = 1L)
        assertEquals(1201, HomeGrid.gridRowCount(odd.size))
        assertEquals(listOf(6001L), HomeGrid.rowSlice(odd, 1200))
        assertEquals(6 + 1200, HomeGrid.focusKeyToRowItem("grid-6001", odd, headerCount = 6))
        assertEquals(6000, HomeGrid.cardIndex(1200, 0))
    }

    @Test
    fun `网格卡面只按下标读，不漂回 peek`() {
        // R1：LazyPagingItems.peek(i) 与 itemSnapshotList 读数都不向 Paging 登记"我要这一格"，
        // 换成它们渲染就会"滚过首屏全是空位"（3.2.1 里 peek(int) 确实存在，能编过）。
        // 这件事发生在 Compose 组合期，JVM 里没有可断言的下游，只能钉源码写法
        //（同一打法见 CatalogKeysSqlTest 的 Daos 漂移守卫）；行为判据在设备轮连按【下】40 次仍有卡。
        assertFalse(homeScreenSource.contains(".peek("))
        assertFalse(homeScreenSource.contains("itemSnapshotList"))
        assertTrue(homeScreenSource.contains("catalogItems[index]"))
        assertTrue(homeScreenSource.contains("catalogCardAt(HomeGrid.cardIndex("))
    }

    @Test
    fun searchHeaderRestoresToItsTitleItemWithOrWithoutOfflineNotice() {
        assertEquals(0, HomeGrid.focusRestoreItem("search", HomeUiState(isOnline = true)))
        assertEquals(1, HomeGrid.focusRestoreItem("search", HomeUiState(isOnline = false)))
        assertEquals(null, HomeGrid.focusRestoreItem("settings", HomeUiState(isOnline = false)))
    }
}
