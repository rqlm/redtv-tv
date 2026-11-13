package com.redtv.tv.core.data

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

/**
 * 恢复旧库之后，复查游标必须归零。
 *
 * 留着旧库的时间戳（往往还在未来），这台机器以后新采的条目全部落在游标下面，
 * 复查页永远看不到——而恢复本身又把"最后一次复查"这件事的上下文换掉了。
 */
class ReviewCursorTest {

    @Test
    fun `恢复旧库后要清掉复查游标`() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { prefs.edit() } returns editor
        every { editor.remove(ReviewCursor.KEY) } returns editor
        every { editor.commit() } returns true

        ReviewCursor.clear(prefs)

        verify(exactly = 1) { editor.remove("review_mark") }
        verify(exactly = 1) { editor.commit() }
    }
}
