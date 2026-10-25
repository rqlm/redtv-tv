package com.redtv.tv.core.spider

import android.content.Context
import com.redtv.tv.core.data.local.SourceSiteEntity
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C-A：取消不是"这一源采不到"。把 CancellationException 吞成源失败，本轮会照常走到收尾，
 * 把断点账本清掉——下一段只能从头重采；用户主动停/系统限时收手都会被记成"跑完了"。
 */
class CollectorServiceCancellationTest {

    private fun service(fetcher: CmsFetcher = mockk(relaxed = true)) =
        CollectorService(mockk<Context>(relaxed = true), fetcher)

    private val site = SourceSiteEntity(id = 1, name = "测试源", apiUrl = "https://example.com/api.php/provide/vod")

    @Test
    fun `分类表请求被取消时整轮中止而不是记成源失败`() = runTest {
        val fetcher = mockk<CmsFetcher>()
        coEvery { fetcher.categories(any()) } coAnswers { throw CancellationException("取消") }

        val result = runCatching { service(fetcher).collectFromSite(site, null) { false } }

        assertTrue(
            "取消必须向上抛出；被吞成 SiteRun 后循环会走完并清掉断点账本",
            result.exceptionOrNull() is CancellationException
        )
    }

    @Test
    fun `取消后不清断点账本`() = runTest {
        var cleared = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } catch (e: CancellationException) {
                // 取消传到 collectAllOnce 收尾那一行时，账本还不能清
                service().clearRoundUnlessCancelled { cleared = true }
            }
        }

        job.cancelAndJoin()

        assertFalse("已取消的轮次清掉断点，下一段就接不上了", cleared)
    }

    @Test
    fun `未取消时正常清断点账本`() = runTest {
        var cleared = false

        service().clearRoundUnlessCancelled { cleared = true }

        assertTrue(cleared)
    }
}
