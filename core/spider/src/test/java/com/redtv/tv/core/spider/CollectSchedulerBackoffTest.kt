package com.redtv.tv.core.spider

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectSchedulerBackoffTest {

    @Test
    fun `本轮构建之前的设备都要迁`() {
        // 老构建从没写过这个键，读出来是 0——规格变过一次，就该迁一次
        assertTrue(CollectScheduler.needsBackoffMigration(0L))
    }

    @Test
    fun `迁过就不再迁`() {
        assertFalse(CollectScheduler.needsBackoffMigration(CollectScheduler.BACKOFF_VERSION))
    }

    @Test
    fun `比当前更新的版本也不倒车`() {
        // 降级装回来的设备，键值可能比当前版本大：不能把它当"旧设备"再来一刀
        assertFalse(CollectScheduler.needsBackoffMigration(CollectScheduler.BACKOFF_VERSION + 97L))
    }
}
