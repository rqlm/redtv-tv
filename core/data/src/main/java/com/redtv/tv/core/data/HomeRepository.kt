package com.redtv.tv.core.data


/**
 * 首页一屏数据（P2-1 拆分）：轮播 + 最新入库 + 继续观看 + 全部影视。
 * 取卡与进度装配的共享辅助在 [RepositorySupport]。
 */
internal class HomeRepository(context: android.content.Context) : RepositorySupport(context) {

    suspend fun getHomeScreen(): Result<HomeScreenDto> = ioResult("getHomeScreen") {
        val latest = db.videoDao().getLatestBrief(24)

        val targets = db.targetDao().getFeatured(12)
        val featured = if (targets.isEmpty()) {
            latest.take(12)
        } else {
            // 片单顺序即展示顺序，批量取回后按入参重排
            val byId = briefByIds(targets.map { it.videoId })
            targets.mapNotNull { byId[it.videoId] }
        }

        val progresses = db.progressDao().getRecent(deviceId, WatchProgressRules.CONTINUE_WATCH_SCAN)
        // 判完的要扫全量进度，不能只看续播那一窗（看完的剧往往早就看完了）
        val watched = db.progressDao().getAllForDevice(deviceId).watchPointsByVideo()
        // 「全部影视」的滤在这一步就做完（取键 → id 目录），因为分页窗口必须与最终下标严格对齐；
        // 轮播与最新入库走 hideFinishedInHome。三栏只有这两个入口，"某一栏漏过"由 HomeFinishedFilterTest 逐栏钉住
        WatchProgressRules.hideFinishedInHome(
            HomeScreenDto(
                featured = featured.map { it.toDto() },
                latest = latest.map { it.toDto() },
                continueWatch = WatchProgressRules.continueWatch(toProgressItems(progresses)),
                catalogIds = WatchProgressRules.catalogIdsOf(db.videoDao().getCatalogKeys(), watched)
            ),
            watched
        )
    }

    /**
     * 首页网格按下标窗口回表取卡面：只把这几十条 id 交给 SQL，不再整库取回。
     *
     * 返回顺序与入参 ids 一致；查不到的（下架、墓碑）直接缺席，**补占位由调用方负责**
     * （CatalogIdPagingSource）——页长钉死才能让焦点恢复算出的行下标与实际组合出来的格子对上。
     * 这里不套 ioResult：Room 的 suspend 查询自己切线程，异常要让 Paging 框架收成 LoadState.Error
     * （保留已加载的页、只让这一窗变灰），套成 Result 反而把它吞成静默空页。
     */
    suspend fun catalogCards(ids: List<Long>): List<VideoBriefDto> =
        if (ids.isEmpty()) emptyList()
        else briefByIds(ids).let { byId -> ids.mapNotNull { byId[it]?.toDto() } }
}

private fun com.redtv.tv.core.data.local.VideoBriefRow.toDto(): VideoBriefDto = VideoBriefDto(
    id = this.id,
    title = this.title,
    year = this.year,
    category = this.category,
    coverUrl = this.coverUrl,
    episodeCount = this.episodeCount
)