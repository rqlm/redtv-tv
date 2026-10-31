package com.redtv.tv.feature.home

/**
 * 首页「焦点走到哪一行，就把那一行滚到屏幕竖直中间」的定位逻辑（用户 2026-10-31 需求③）。
 *
 * 交给 LazyColumn 自己管是不行的：`animateScrollToItem` 只能把行**顶**对齐到视口顶，
 * 一行 5 张海报在 1080 高的电视屏上只占约五分之一屏，顶对齐等于把正在看的行摁在屏幕最上沿。
 * 这里只算「该落到哪一格、还差多少像素」，怎么滚留给 HomeScreen——和 [HomeGrid] 同一套分工。
 */
internal object HomeRowCenter {

    /** 继续观看栏所在的 item key（与 HomeScreen 里 `item(key = ...)` 同源） */
    const val ITEM_CONTINUE_WATCH = "continueWatch"

    /** 最新入库栏所在的 item key */
    const val ITEM_LATEST = "latest"

    /** 网格行的 item key 前缀，后接行下标 */
    const val ITEM_GRID_ROW_PREFIX = "gridrow-"

    /**
     * 焦点键 → 该卡所在**整格**的 LazyColumn item key；返回 null 表示这一格不参与居中。
     *
     * 豁免的是页头：轮播（banner）自己横向滚，需求③原文就把它排除在外；app 标题、设置、
     * 断网提示条、「全部影视」标题本来也只有一两行高，硬居中会把首屏顶乱。
     * 网格用 [HomeGrid.GRID_PREFIX] 的键查目录位次换算行号——目录是当期的，静默刷新后
     * 失效的键一律返回 null，宁可不动也不把用户正看的视口硬滚一次。
     */
    fun itemKeyFor(
        focusKey: String?,
        catalogIds: List<Long>,
        columns: Int = HomeGrid.COLUMNS
    ): String? {
        if (focusKey == null) return null
        return when {
            focusKey.startsWith(HomeRailFocus.RESUME_PREFIX) -> ITEM_CONTINUE_WATCH
            focusKey.startsWith(HomeRailFocus.LATEST_PREFIX) -> ITEM_LATEST
            else -> {
                val rowIndex = HomeGrid.focusKeyToRowIndex(focusKey, catalogIds, columns)
                    ?: return null
                ITEM_GRID_ROW_PREFIX + rowIndex
            }
        }
    }

    /**
     * 把这一格滚到视口竖直居中还差多少像素（正值 = 内容往上走，即向前滚）。
     *
     * [itemOffset] 是这一格相对视口顶的偏移，[itemSize] 是它自己的高度，两者都从
     * `layoutInfo.visibleItemsInfo` 现取——首页各行高度不等（续播栏比网格行矮），
     * 写死一个行高会在换栏时居中居中到隔壁去。
     * 返回 null 表示布局还没就绪（视口或格高为 0），此时什么都别做。
     */
    fun scrollDelta(itemOffset: Int, itemSize: Int, viewportSize: Int): Int? {
        if (viewportSize <= 0 || itemSize <= 0) return null
        // 格比视口还高：居中会把两头都推出屏幕，只能贴顶
        if (itemSize >= viewportSize) return itemOffset
        return itemOffset + itemSize / 2 - viewportSize / 2
    }
}
