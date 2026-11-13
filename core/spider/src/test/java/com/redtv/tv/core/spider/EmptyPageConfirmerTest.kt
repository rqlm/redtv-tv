package com.redtv.tv.core.spider

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C-B：单次空页可能只是限流或瞬断。直接当"到头"会把 bottomLaid 落成 deepDone=true，
 * 这个分类以后只做增量，缺的那一截再也不会补。
 */
class EmptyPageConfirmerTest {

    @Test
    fun `第一次空页不判底`() {
        val confirmer = EmptyPageConfirmer()

        assertFalse(confirmer.onEmptyPage())
    }

    @Test
    fun `连续两次空页才判底`() {
        val confirmer = EmptyPageConfirmer()

        assertFalse(confirmer.onEmptyPage())
        assertTrue(confirmer.onEmptyPage())
    }

    @Test
    fun `中间拿到内容后重新计数`() {
        val confirmer = EmptyPageConfirmer()

        assertFalse(confirmer.onEmptyPage())
        confirmer.onItems()
        assertFalse(confirmer.onEmptyPage())
        assertTrue(confirmer.onEmptyPage())
    }
}
