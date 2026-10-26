package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineDao
import com.redtv.tv.core.data.local.PlayLineEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 证书失败必须写绝对值哨兵；普通失败保持原来的递减口径 */
class ReportLineFailTest {

    private val dao = mockk<PlayLineDao>(relaxed = true)
    private val database = mockk<AppDatabase>()

    @Before
    fun setUp() {
        every { database.playLineDao() } returns dao
        mockkObject(AppDatabase.Companion)
        every { AppDatabase.getDatabase(any()) } returns database
    }

    @After
    fun tearDown() {
        unmockkObject(AppDatabase.Companion)
    }

    private fun repo() = LocalRepository(mockk<Context>(relaxed = true))

    @Test
    fun `证书失败写绝对哨兵不叠加衰减`() = runTest {
        coEvery { dao.setWeight(any(), any(), any(), any(), any()) } returns 1

        val result = repo().reportLineFail(100, "3#线路C", certRejected = true)

        assertTrue(result.isSuccess)
        coVerify { dao.setWeight(100, 3L, "线路C", PlayLineEntity.CERT_WEIGHT, any()) }
        coVerify(exactly = 0) { dao.updateWeight(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `普通失败仍按 WEIGHT_DECAY 递减`() = runTest {
        coEvery { dao.updateWeight(any(), any(), any(), any(), any()) } returns 1

        val result = repo().reportLineFail(100, "3#线路C")

        assertTrue(result.isSuccess)
        coVerify { dao.updateWeight(100, 3L, "线路C", -PlayLineEntity.WEIGHT_DECAY, any()) }
        coVerify(exactly = 0) { dao.setWeight(any(), any(), any(), any(), any()) }
    }
}
