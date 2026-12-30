package com.redtv.tv.core.data

import android.content.SharedPreferences

/** 复查按入库时间升序，同一毫秒按影片主键升序。 */
data class ReviewPosition(val timeMs: Long, val videoId: Long) : Comparable<ReviewPosition> {
    override fun compareTo(other: ReviewPosition): Int =
        compareValuesBy(this, other, ReviewPosition::timeMs, ReviewPosition::videoId)
}

/** 游标只属于当前片库。两列一起读写，不能把新时间和旧 ID 拼在一起。 */
internal object ReviewCursor {
    private const val KEY = "review_mark"
    private const val ID_KEY = "review_mark_id"

    @Synchronized
    fun read(prefs: SharedPreferences, installTimeMs: () -> Long): ReviewPosition {
        val time = prefs.getLong(KEY, 0L)
        // 首装维持原有的严格晚于安装时刻。旧版只存时间，回看边界毫秒的所有自增 ID。
        if (time <= 0L) return ReviewPosition(installTimeMs(), Long.MAX_VALUE)
        return ReviewPosition(time, prefs.getLong(ID_KEY, 0L))
    }

    @Synchronized
    fun write(prefs: SharedPreferences, mark: ReviewPosition) {
        check(prefs.edit().putLong(KEY, mark.timeMs).putLong(ID_KEY, mark.videoId).commit()) {
            "复查位置未能落盘"
        }
    }

    @Synchronized
    fun clear(prefs: SharedPreferences) {
        prefs.edit().remove(KEY).remove(ID_KEY).commit()
    }
}
