package com.redtv.tv.core.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P2-1 后半段：LocalRepository 按域拆分守卫。
 *
 * 现状问题：LocalRepository.kt 518 行、24 个公开方法，首页/详情/测速/复查/播放/进度/设置
 * 多域职责混在一个类里，单文件过大。
 *
 * 拆分后不变量：
 * 1. LocalRepository.kt 单文件 ≤300 行（拆分验收线）。
 * 2. LocalRepository 仍作为 facade 保留全部 24 个公共方法（签名不变，调用点不受影响）。
 */
class LocalRepositorySplitGuardTest {

    private val repoFile: File = listOf(
        File("src/main/java/com/redtv/tv/core/data/LocalRepository.kt"),
        File("core/data/src/main/java/com/redtv/tv/core/data/LocalRepository.kt")
    ).firstOrNull { it.isFile }
        ?: error("找不到 LocalRepository.kt，测试须从模块根或仓库根跑")

    /** LocalRepository 的全部公开方法（拆分后必须仍由 facade 声明）。 */
    private val publicMethods = listOf(
        "isInitialized", "getHomeScreen", "catalogCards", "getDetail", "getTitle", "getResumePoint",
        "shouldSpeedTest", "getLineCandidates", "applySpeedResult", "reviewSinceMs", "countReviewPending",
        "getReviewQueue", "purgeReviewed", "markReviewDone", "getBlockedPage", "releaseBlocked",
        "requestPlay", "reportProgress", "reportLineFail", "getContinueWatchFlow", "getFinishedWatch",
        "getSourceSites", "getStorageStats", "clearImageCache",
    )

    @Test
    fun `LocalRepository 单文件不超过 300 行`() {
        val n = repoFile.readText().lineSequence().count()
        assertTrue("LocalRepository.kt 现在 $n 行，超过 300 行拆分验收线，应按域拆为领域仓库 + facade", n <= 300)
    }

    @Test
    fun `LocalRepository facade 保留全部公共方法`() {
        val text = repoFile.readText()
        val missing = publicMethods.filter { !Regex("""fun\s+$it\s*\(""").containsMatchIn(text) }
        assertTrue(
            "LocalRepository facade 缺少这些公共方法（API 面必须不变）：$missing",
            missing.isEmpty()
        )
    }
}