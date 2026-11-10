package com.redtv.tv.core.spider

import com.redtv.tv.core.common.SpiderWriteGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 写闸的互斥语义：采集与回填同一时刻只能有一个在写库（tb_play_line 无唯一索引，幂等靠先查后插）
 */
class SpiderWriteGateTest {

    @Test
    fun `占用后第二次进入失败，释放后恢复`() {
        assertTrue(SpiderWriteGate.tryEnter())
        assertFalse("写闸忙时必须拒绝，让调用方让路而不是排队等 8 分钟", SpiderWriteGate.tryEnter())
        SpiderWriteGate.leave()
        assertTrue(SpiderWriteGate.tryEnter())
        SpiderWriteGate.leave()
    }

    @Test
    fun `反复占用释放不会卡死`() {
        repeat(3) {
            assertTrue(SpiderWriteGate.tryEnter())
            SpiderWriteGate.leave()
        }
        assertTrue("释放后必须能再次占用，否则一次异常就会永久锁死采集", SpiderWriteGate.tryEnter())
        SpiderWriteGate.leave()
    }
}
