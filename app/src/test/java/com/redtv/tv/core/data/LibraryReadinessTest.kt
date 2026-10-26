package com.redtv.tv.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LibraryReadinessTest {

    @Test
    fun `未经过 begin 时直接放行`() {
        val gate = LibraryReadiness()
        assertTrue(gate.await(0))
    }

    @Test
    fun `begin 后等待直到 finish`() {
        val gate = LibraryReadiness()
        gate.begin()
        val started = CountDownLatch(1)
        val result = AtomicBoolean(false)
        val worker = Thread {
            started.countDown()
            result.set(gate.await(5_000))
        }
        worker.start()
        assertTrue(started.await(2, TimeUnit.SECONDS))
        Thread.sleep(80)
        assertFalse("finish 之前不该放行", result.get())
        gate.finish()
        worker.join(2_000)
        assertTrue("finish 之后必须放行", result.get())
    }

    @Test
    fun `检查超时返回 false`() {
        val gate = LibraryReadiness()
        gate.begin()
        assertFalse(gate.await(20))
    }

    @Test
    fun `finish 幂等且之后放行`() {
        val gate = LibraryReadiness()
        gate.begin()
        gate.finish()
        gate.finish()
        assertTrue(gate.await(0))
    }

    @Test
    fun `finish 之后 begin 不会重新关门`() {
        val gate = LibraryReadiness()
        gate.begin()
        gate.finish()
        gate.begin()
        assertTrue(gate.await(0))
    }
}
