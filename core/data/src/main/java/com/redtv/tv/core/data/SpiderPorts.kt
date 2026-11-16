package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.Mod1Scorer

/**
 * 采集侧（core.spider）留给数据侧的端口——M6 接口反转。
 *
 * 为什么反转：`core.data` 过去直接引用 core.spider 的 object（同名异物闸门、豆瓣片单、
 * 随包模型、全量采集），数据层反过来吃采集层。这里把数据层**真正要问的那几个问题**
 * 收成接口，实现仍留在 spider（现有 object 直接 implements），装配点在 ServiceLocator.init。
 * 依赖方向变成 spider → data，与 CollectorService 写库同向。
 *
 * 为什么用 [SpiderPorts] 持有而不是逐处构造器注入：LocalRepository 之外，
 * RedLinePurgeMigration 与 DataInitializer 都挂在 CatalogMigrations 的
 * `suspend (Context) -> Unit` 清单上，把端口塞进每个迁移的签名会牵动全部六条迁移
 * 与 marker 抹除两侧；这些调用点本来就只在 ServiceLocator 编排下运行
 * （RedtvApp.onCreate 先装后跑），与 LibraryReadiness 同一类进程级事实，
 * 用持有器最省事，且守卫测试（SpiderDependencyGuardTest）钉死"数据层不许再直连采集实现"。
 */

/** 同名异物闸门 / 简介总表：数据层只问"有没有、原文是什么、空不空" */
interface SynopsisPort {
    /** 简介总表里有没有同名条目（复查页"简介证据"列） */
    fun listed(context: Context, title: String): Boolean

    /** 按归一剧名取总表原文简介（空简介回填用），返回 归一剧名 -> 原文 */
    fun rawSynopses(context: Context, titles: Collection<String>): Map<String, String>

    /** 空/占位简介判定 */
    fun rejectsBlankSynopsis(desc: String?): Boolean

    /** 剧名归一：rawSynopses 的键就是它，回填侧按同一个口径认领 */
    fun normalize(title: String): String
}

/** 豆瓣双片单：复查页"片单证据"列 */
interface DoubanListPort {
    fun listed(context: Context, title: String, year: String?): Boolean
}

/** 随包过滤模型的两个通道取用口 */
interface FilterModelPort {
    /** 旧 n-gram 模型；读不到/读坏返回 FilterModel.EMPTY */
    fun model(context: Context): FilterModel

    /** MOD-1 新通道；没装/读坏/构建开关关掉返回 null */
    fun mod1(context: Context): Mod1Scorer?
}

/** 一轮采集对数据层可见的那本总账：逐源明细（SiteOutcome/断点游标）留在 spider 不外泄 */
data class CollectReport(
    val newVideos: Int,
    val newLines: Int,
    val error: String?,
    /** 断点已落盘、下一段续跑：本轮既不算完成也不算失败 */
    val paused: Boolean,
    val verdict: CollectReportVerdict,
    /** 逐源异常的一行汇总；全绿为 null */
    val siteSummary: String?,
)

enum class CollectReportVerdict { NO_SOURCE, ALL_FAILED, PARTIAL, ALL_OK }

interface CollectorPort {
    /** 全量采集一轮（首启补采入口） */
    suspend fun collectAll(context: Context): CollectReport
}

/** 端口装配持有器：ServiceLocator.init 第一件事装好，之后数据层只经这里取用
 *
 * L4 阶段 C 起本对象在 :core:data，装配点在 app 的 ServiceLocator，跨模块必须可见，故由 internal 升 public。 */
object SpiderPorts {
    private val installed = java.util.concurrent.atomic.AtomicBoolean(false)

    private lateinit var _synopsis: SynopsisPort
    private lateinit var _doubanList: DoubanListPort
    private lateinit var _filterModels: FilterModelPort
    private lateinit var _collector: CollectorPort

    val synopsis: SynopsisPort
        get() { requireInstalled("synopsis"); return _synopsis }
    val doubanList: DoubanListPort
        get() { requireInstalled("doubanList"); return _doubanList }
    val filterModels: FilterModelPort
        get() { requireInstalled("filterModels"); return _filterModels }
    val collector: CollectorPort
        get() { requireInstalled("collector"); return _collector }

    /** 是否已装配。供守卫测试与启动期自检查询装配状态。 */
    fun isInstalled(): Boolean = installed.get()

    /**
     * 装配四个端口。幂等守卫：同一进程只允许装配一次，重复调用抛明确异常，
     * 不静默覆盖已装实现（否则数据层读到的端口可能与启动时注入的实现悄悄分叉）。
     */
    fun install(
        synopsis: SynopsisPort,
        doubanList: DoubanListPort,
        filterModels: FilterModelPort,
        collector: CollectorPort,
    ) {
        if (!installed.compareAndSet(false, true)) {
            throw IllegalStateException(
                "SpiderPorts 已装配，拒绝重复 install（防止静默覆盖启动时注入的端口实现）"
            )
        }
        _synopsis = synopsis
        _doubanList = doubanList
        _filterModels = filterModels
        _collector = collector
    }

    /**
     * 读取端口前的可读诊断：未装配时把裸 UninitializedPropertyAccessException
     * 换成带装配提示的 IllegalStateException，便于定位谁在 ServiceLocator.init 之前触达数据层。
     */
    private fun requireInstalled(name: String) {
        if (!installed.get()) {
            throw IllegalStateException(
                name + " 尚未装配：请确认 ServiceLocator.init 已先于任何数据层入口执行"
            )
        }
    }
}
