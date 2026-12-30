package com.redtv.tv.core.data

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 恢复旧库之后，复查游标必须归零。
 *
 * 留着旧库的时间戳（往往还在未来），这台机器以后新采的条目全部落在游标下面，
 * 复查页永远看不到——而恢复本身又把"最后一次复查"这件事的上下文换掉了。
 */
class ReviewCursorTest {

    @Test
    fun `旧游标重看边界毫秒而首次安装仍排除安装时间及之前的记录`() {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getLong("review_mark", 0L) } returns 0L
        assertEquals(ReviewPosition(900L, Long.MAX_VALUE), ReviewCursor.read(prefs) { 900L })
        every { prefs.getLong("review_mark", 0L) } returns 1000L
        every { prefs.getLong("review_mark_id", 0L) } returns 0L
        assertEquals(ReviewPosition(1000L, 0L), ReviewCursor.read(prefs) { 900L })
    }

    @Test
    fun `连续同毫秒多次保存后重进都读到最后一行`() {
        val values = mutableMapOf<String, Long>()
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { prefs.getLong(any(), any()) } answers { values[firstArg()] ?: secondArg() }
        every { prefs.edit() } returns editor
        every { editor.putLong(any(), any()) } answers {
            values[firstArg()] = secondArg()
            editor
        }
        every { editor.commit() } returns true
        for (id in listOf(100L, 200L, 235L)) {
            ReviewCursor.write(prefs, ReviewPosition(1000L, id))
            assertEquals(ReviewPosition(1000L, id), ReviewCursor.read(prefs) { 900L })
        }
        verify(exactly = 3) { editor.commit() }
    }

    @Test
    fun `恢复旧库后要清掉复查游标`() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { prefs.edit() } returns editor
        every { editor.remove(any()) } returns editor
        every { editor.commit() } returns true

        ReviewCursor.clear(prefs)

        verify(exactly = 1) { editor.remove("review_mark") }
        verify(exactly = 1) { editor.remove("review_mark_id") }
        verify(exactly = 1) { editor.commit() }
    }
}
