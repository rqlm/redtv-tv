package com.redtv.tv.core.data

import android.content.Context

/**
 * 开机迁移清单里的一项：执行与抹 marker 必须指向同一个迁移。
 *
 * [label] 只用于日志，文案与原先各 `runStage` 的名字逐字一致。
 *
 * L4 阶段 C 起随 [CatalogMigrations] 一起升 public：装配点（ServiceLocator）在 app 模块，
 * 要能遍历这份清单。
 */
data class Entry(
    val label: String,
    val run: suspend (Context) -> Unit,
    val reset: (Context) -> Unit,
)

/**
 * 开机迁移的唯一清单：跑（[ServiceLocator]）与抹 marker（[LibraryBackup]）都遍历这一份，
 * 以后加第 6 条迁移只改这里，两侧不会再各抄一遍。
 *
 * 顺序即执行顺序。marker 抹除与执行共用这一份清单——原先抹 marker 的顺序
 * （片库合并→红线清退→分类校正→封面替换→站点角色）与执行的顺序
 * （站点角色→片库合并→红线清退→分类校正→封面替换）不同，统一成执行侧的顺序是**有意的**：
 * marker 抹除彼此无关，但单一顺序才能保证加/删迁移时不会在两侧漂移。
 *
 * L4 阶段 C 起本对象在 :core:data，装配遍历在 app 的 ServiceLocator，跨模块必须可见，故升 public。
 */
object CatalogMigrations {

    val ALL: List<Entry> = listOf(
        Entry("站点角色", SiteRoleMigration::runIfNeeded, SiteRoleMigration::resetMarker),
        Entry("片库合并", LibraryDedupMigration::runIfNeeded, LibraryDedupMigration::resetMarker),
        Entry("红线清退", RedLinePurgeMigration::runIfNeeded, RedLinePurgeMigration::resetMarker),
        Entry("复查清退", ReviewPurgeMigration::runIfNeeded, ReviewPurgeMigration::resetMarker),
        Entry("分类校正", CategoryFixMigration::runIfNeeded, CategoryFixMigration::resetMarker),
        Entry("封面替换", CoverFixMigration::runIfNeeded, CoverFixMigration::resetMarker),
    )
}
