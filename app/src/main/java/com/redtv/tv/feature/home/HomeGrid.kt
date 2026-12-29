package com.redtv.tv.feature.home

/**
 * 首页页头三个可选项的开关：断网提示条、继续观看栏、「全部影视 (N部)」标题。
 *
 * 收成数据类是为了让"页头厚度"这条算术只有一个取值口径（见 [HomeGrid.headerFlags]）。
 * 已知的一处例外：[HomeRailFocus.landing] 从参数里收这两个布尔，并在网格分支内联 `hasGrid = true`——
 * 那条分支的前置条件本身就是 `catalogIds.isNotEmpty()`，与 [HomeGrid.headerFlags] 的取值等价，不是第二套口径。
 */
internal data class HomeHeaderFlags(
    val hasOfflineNotice: Boolean,
    val hasContinueWatch: Boolean,
    val hasGrid: Boolean
)

/**
 * 首页网格的「行 ↔ LazyColumn item 下标」定位逻辑。
 *
 * 做成纯函数是为了让"深层卡返回后该滚到第几项"这条判据能在 JVM 里离线回放：
 * HomeScreen 要 Compose 运行环境，而首页焦点是这个项目反复出问题的地方（v0.4.63/65/67 三轮），
 * 不先离线钉住映射就烧设备轮，等于拿真机试错。
 */
internal object HomeGrid {

    /** 栅格列数（5 列）：行分片、全局下标、焦点行定位都只认这一个常量 */
    const val COLUMNS = 5

    /** 只有带这个前缀的焦点键才落在网格行上；其余（resume-/latest-/banner/settings）都在页头 */
    const val GRID_PREFIX = "grid-"

    /**
     * 网格行之前占多少个 item。
     *
     * 恒在三项：app 标题、顶部轮播、最新入库。轮播与最新入库这两项由调用方**无条件发射 item**——
     * 数据为空时内容画不出东西，但槽位还占着，下标才不随数据态漂移（调用方一旦给这两个 item 加 if，
     * 下面所有行下标整体偏移一格）。可选三项：断网提示条、继续观看、"全部影视 (N部)"标题，
     * 后两者为空时整块不发射，所以必须按当期数据现算。
     */
    fun headerItemCount(flags: HomeHeaderFlags): Int =
        3 + (if (flags.hasOfflineNotice) 1 else 0) +
            (if (flags.hasContinueWatch) 1 else 0) +
            (if (flags.hasGrid) 1 else 0)

    /**
     * 从首页状态组装页头开关——把"三个布尔各自怎么来"这条算式收在一处。
     * 唯一的第二处组装点是 [HomeRailFocus.landing]（见 [HomeHeaderFlags] 的说明），新增模块时要同时核对那里。
     */
    fun headerFlags(state: HomeUiState): HomeHeaderFlags = HomeHeaderFlags(
        hasOfflineNotice = !state.isOnline,
        hasContinueWatch = state.continueWatch.isNotEmpty(),
        hasGrid = state.catalogIds.isNotEmpty()
    )

    /** Header focus keys restore to the title item, whose lazy index shifts only with the offline notice. */
    fun focusRestoreItem(key: String?, state: HomeUiState): Int? =
        if (key == SEARCH_KEY) titleItemIndex(state.isOnline) else null

    const val SEARCH_KEY = "search"

    private fun titleItemIndex(isOnline: Boolean): Int = if (isOnline) 0 else 1

    /** 总行数 = 目录条数向上取整；空片库 0 行（此时标题与行都不发射） */
    fun gridRowCount(total: Int, columns: Int = COLUMNS): Int =
        if (total <= 0) 0 else (total + columns - 1) / columns

    fun rowItemIndex(headerCount: Int, rowIndex: Int): Int = headerCount + rowIndex

    /**
     * 「最新入库」那一格在 LazyColumn 里的下标。
     *
     * 它前面依次是：可选的断网提示条、app 标题、轮播、可选的继续观看栏。标题与轮播是恒在项，
     * 空数据也照样发射 item（见 [headerItemCount] 的口径），所以只有另外两项要现算。
     */
    fun latestItemIndex(hasOfflineNotice: Boolean, hasContinueWatch: Boolean): Int =
        2 + (if (hasOfflineNotice) 1 else 0) + (if (hasContinueWatch) 1 else 0)

    /** 第 rowIndex 行的卡片 id；末行可以不满 COLUMNS 张，起点越界返回空表 */
    fun rowSlice(ids: List<Long>, rowIndex: Int, columns: Int = COLUMNS): List<Long> {
        // 只读取当前行。drop 会复制从当前行到片库末尾的全部 ID。
        val start = rowIndex.toLong() * columns
        if (start !in 0L until ids.size.toLong() || columns <= 0) return emptyList()
        return ids.subList(start.toInt(), minOf(start + columns, ids.size.toLong()).toInt())
    }

    /**
     * 一行里的第 columnInRow 张卡，在**分页数据**里的全局下标。
     *
     * 这条算术必须只有一个来源：网格行的长度由 [rowSlice] 决定，而卡面是从 LazyPagingItems
     * 按全局下标取的（`get(index)` 才会注册加载）。两处各算一套的话，页长一漂
     * 就是"滚到第 N 行、显示的是第 M 行的片"，而且只在深处才显形。
     */
    fun cardIndex(rowIndex: Int, columnInRow: Int, columns: Int = COLUMNS): Int =
        rowIndex * columns + columnInRow

    /**
     * 焦点键 → 该卡所在行的 item 下标；返回 null 表示「不必滚」（页头项、键已失效、或静默刷新后位次变了）。
     *
     * 同 id 重复时取第一个命中——目录键的 SQL 不保证 id 唯一（历史上有过重复行），这里钉住取值口径，
     * 免得滚到后一张重复行、焦点却落在前一张上。
     */
    fun focusKeyToRowItem(
        key: String?,
        ids: List<Long>,
        headerCount: Int,
        columns: Int = COLUMNS
    ): Int? {
        val rowIndex = focusKeyToRowIndex(key, ids, columns) ?: return null
        return rowItemIndex(headerCount, rowIndex)
    }

    /**
     * 焦点键 → 该卡所在的**行下标**（从 0 起，不含页头）；null 表示这张键不在网格行上。
     *
     * 与 [focusKeyToRowItem] 区分开是为了给悬浮件的焦点出口用：回顶按钮按【左】要交给
     * 「当前这一行最后一列」那张卡的 FocusRequester，而 requester 是按行号存进表里的，
     * 掺进页头厚度的 item 下标当键用会在可选块（断网条/续播/网格标题）增减时错位。
     */
    fun focusKeyToRowIndex(key: String?, ids: List<Long>, columns: Int = COLUMNS): Int? {
        if (key == null || !key.startsWith(GRID_PREFIX)) return null
        val id = key.removePrefix(GRID_PREFIX).toLongOrNull() ?: return null
        val index = ids.indexOf(id)
        if (index < 0) return null
        return index / columns
    }
}
