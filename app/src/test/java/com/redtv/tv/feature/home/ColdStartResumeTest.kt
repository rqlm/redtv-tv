package com.redtv.tv.feature.home

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 冷启动【确定】兜底（FOCUS-4）在焦点树整棵不响应的机器上是唯一活路，因此不能因为长按变成连发。
 * 遥控器按住【确定】时系统会持续送 ACTION_DOWN(repeatCount>0)，旧实现每来一个就再续播一次。
 */
class ColdStartResumeTest {

    @Before
    fun setUp() {
        ColdStartResume.action = null
    }

    @After
    fun tearDown() {
        ColdStartResume.action = null
    }

    private fun armed(calls: MutableList<Int>): () -> Unit {
        val body = { calls += calls.size }
        ColdStartResume.action = body
        return body
    }

    @Test
    fun `没有兜底时不吃键`() {
        assertFalse(ColdStartResume.consume(actionDown = true, repeatCount = 0, isEnter = true))
        assertNull(ColdStartResume.action)
    }

    @Test
    fun `键抬起不触发`() {
        val calls = mutableListOf<Int>()
        armed(calls)
        assertFalse(ColdStartResume.consume(actionDown = false, repeatCount = 0, isEnter = true))
        assertTrue(calls.isEmpty())
        assertNotNull("抬起不该摘掉兜底", ColdStartResume.action)
    }

    @Test
    fun `非确定键不触发`() {
        val calls = mutableListOf<Int>()
        armed(calls)
        assertFalse(ColdStartResume.consume(actionDown = true, repeatCount = 0, isEnter = false))
        assertTrue(calls.isEmpty())
        assertNotNull(ColdStartResume.action)
    }

    @Test
    fun `首次按下只调一次并摘掉兜底`() {
        val calls = mutableListOf<Int>()
        armed(calls)
        assertTrue(ColdStartResume.consume(actionDown = true, repeatCount = 0, isEnter = true))
        assertEquals(1, calls.size)
        assertNull("一次性消费：再按不该续播第二次", ColdStartResume.action)
        assertFalse(ColdStartResume.consume(actionDown = true, repeatCount = 0, isEnter = true))
        assertEquals(1, calls.size)
    }

    /** 长按的重复键要吞掉（否则会漏给下层），但不能调用、也不能提前摘掉兜底 */
    @Test
    fun `长按重复键吞掉但不调用也不摘兜底`() {
        val calls = mutableListOf<Int>()
        armed(calls)
        assertTrue(ColdStartResume.consume(actionDown = true, repeatCount = 3, isEnter = true))
        assertTrue(calls.isEmpty())
        assertNotNull(ColdStartResume.action)
        // 重复键之后真的那一次按下（repeatCount 归零）仍然要能触发
        assertTrue(ColdStartResume.consume(actionDown = true, repeatCount = 0, isEnter = true))
        assertEquals(1, calls.size)
        assertNull(ColdStartResume.action)
    }

    /** 先摘再调：动作内部若再读一次兜底，不能读到已被消费的旧值 */
    @Test
    fun `动作执行时兜底已经摘掉`() {
        var seenInside: (() -> Unit)? = null
        ColdStartResume.action = { seenInside = ColdStartResume.action }
        assertTrue(ColdStartResume.consume(actionDown = true, repeatCount = 0, isEnter = true))
        assertNull(seenInside)
    }
}
