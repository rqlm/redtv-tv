package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mod1BackfillPlanTest {

    @Test fun `游标只前进到本批最后一条`() {
        assertEquals(120L, Mod1BackfillService.nextCursor(0L, listOf(10L, 50L, 120L)))
    }

    @Test fun `空批不推游标`() {
        assertEquals(87L, Mod1BackfillService.nextCursor(87L, emptyList()))
    }

    @Test fun `不足一批就是跑完了`() {
        assertTrue(Mod1BackfillService.isDone(rows = 7, batch = 20))
        assertFalse(Mod1BackfillService.isDone(rows = 20, batch = 20))
    }
}
