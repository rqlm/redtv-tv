package com.redtv.tv.core.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 双检锁的"第二判"：拿到锁之后必须再看一眼持有者。
 *
 * 少了这一眼，两个线程同时看到 null 就会各建一个 Room 实例，后者覆盖前者，前者连带连接泄漏。
 * 这里用"第一次 peek 返回 null、第二次返回哨兵"的确定性序列把第二判钉死，不依赖线程调度。
 */
class DoubleCheckedLockingTest {

    @Test
    fun `锁内必须再判一次，别人已经建好就直接用`() {
        val existing = Any()
        var peeks = 0
        var created = 0
        var published = 0

        val result = DoubleCheckedLocking.get(
            peek = { if (peeks++ == 0) null else existing },
            publish = { published += 1 },
            create = {
                created += 1
                Any()
            }
        )

        assertSame("拿到锁后要复用别人建好的实例", existing, result)
        assertEquals("不能重复创建", 0, created)
        assertEquals("不能重复发布", 0, published)
        assertEquals("先锁外判一次、锁内再判一次", 2, peeks)
    }

    @Test
    fun `没有实例时只创建一次并发布`() {
        var stored: Any? = null
        var created = 0

        val first = DoubleCheckedLocking.get(
            peek = { stored },
            publish = { stored = it },
            create = {
                created += 1
                Any()
            }
        )
        val second = DoubleCheckedLocking.get(
            peek = { stored },
            publish = { stored = it },
            create = {
                created += 1
                Any()
            }
        )

        assertSame(first, second)
        assertEquals(1, created)
        assertSame(first, stored)
    }
}
