package com.redtv.tv.feature.home

import com.redtv.tv.core.data.VideoBriefDto

/** 横向行按【下】要落到的下一栏 */
internal enum class RailTarget { Latest, Grid }

/** 落点：滚到哪一格保证它被组合，再把焦点要给哪张卡 */
internal data class RailLanding(val target: RailTarget, val scrollToItem: Int, val focusKey: String)

/**
 * 首页两条横向行（继续观看、最新入库）的【下】落点。
 *
 * 为什么不能交给几何搜索：见 HomeRailFocusTest 顶部引的设备取证——行内卡片高度不等，
 * 下一节又还没被 LazyColumn 组合时，【下】会退到同一行里底边最低的那张卡。
 * 这里只算"该落到哪"，怎么滚怎么要焦点留给 HomeScreen。
 */
internal object HomeRailFocus {

    /** 继续观看栏卡片的焦点键前缀（与 HomeScreen 里 focusMod 写的键同源） */
    const val RESUME_PREFIX = "resume-"

    /** 最新入库栏卡片的焦点键前缀 */
    const val LATEST_PREFIX = "latest-"

    /**
     * @param key 当前焦点那张卡的键；只有两条横向行里的键（resume-/latest- 前缀）会被接管，
     *            其余一律返回 null——网格与页头本来就靠几何搜索走得住，不该被这条逻辑插手。
     *            落点只看前缀、不看键上的 id：id 会随静默刷新失效，而"该落到哪一栏"与它无关。
     * @param latest 最新入库栏当期内容
     * @param allVideos 全部影视当期内容
     * @return null 表示下一栏是空的（没有可落的地方），此时绝不吞按键，交回默认分发。
     */
    fun landing(
        key: String?,
        latest: List<VideoBriefDto>,
        allVideos: List<VideoBriefDto>,
        hasOfflineNotice: Boolean,
        hasContinueWatch: Boolean
    ): RailLanding? {
        if (key == null) return null
        return when {
            key.startsWith(RESUME_PREFIX) && latest.isNotEmpty() -> RailLanding(
                target = RailTarget.Latest,
                scrollToItem = HomeGrid.latestItemIndex(hasOfflineNotice, hasContinueWatch),
                focusKey = LATEST_PREFIX + latest.first().id
            )

            key.startsWith(LATEST_PREFIX) && allVideos.isNotEmpty() -> RailLanding(
                target = RailTarget.Grid,
                // [HomeGrid.headerFlags] 声明过的那唯一例外：标志在这里手搓，因为 landing() 只拿到当期两份列表。
                // hasGrid 硬编码 true 与本分支的前置条件 `allVideos.isNotEmpty()` 同值，与 headerFlags 的
                // `hasGrid = state.allVideos.isNotEmpty()` 等价——新增模块时两处都要核对。
                scrollToItem = HomeGrid.rowItemIndex(
                    headerCount = HomeGrid.headerItemCount(
                        HomeHeaderFlags(
                            hasOfflineNotice = hasOfflineNotice,
                            hasContinueWatch = hasContinueWatch,
                            hasGrid = true
                        )
                    ),
                    rowIndex = 0
                ),
                focusKey = HomeGrid.GRID_PREFIX + allVideos.first().id
            )

            else -> null
        }
    }
}
