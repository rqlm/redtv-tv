package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogWindowTest {

    @Test
    fun `窗口上限钉在1500`() {
        // 现片库 876 部。上调=首屏一次取回更多行，下调=表头可能比真实片库少，两头都得是有意识的决定
        assertEquals(1500, CatalogWindow.LIMIT)
    }

    @Test
    fun `取回数等于上限判为截断`() {
        assertTrue(CatalogWindow.isTruncated(CatalogWindow.LIMIT))
    }

    @Test
    fun `还差一条到上限不算截断`() {
        assertFalse(CatalogWindow.isTruncated(CatalogWindow.LIMIT - 1))
    }

    @Test
    fun `当前片库规模不算截断`() {
        assertFalse(CatalogWindow.isTruncated(876))
    }

    @Test
    fun `空片库不算截断`() {
        assertFalse(CatalogWindow.isTruncated(0))
    }
}
