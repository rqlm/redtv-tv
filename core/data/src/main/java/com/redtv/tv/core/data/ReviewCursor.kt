package com.redtv.tv.core.data

import android.content.SharedPreferences

/**
 * 采后复查游标：上一轮的边界——那一页里最新一条的入库时刻（队列按升序取最早一页）。
 *
 * 恢复旧库后必须清零：旧库的游标往往还在未来，这台机器以后新采的条目全部落在游标下面，
 * 复查页永远看不到。换库是启动期不可逆动作，这里用 commit 等落盘。
 */
internal object ReviewCursor {

    const val KEY = "review_mark"

    fun clear(prefs: SharedPreferences) {
        prefs.edit().remove(KEY).commit()
    }
}
