package com.redtv.tv.core.data

import android.content.Context

/**
 * 片库损坏重建之后、用户还没处置之前的那笔欠账记在哪。
 *
 * 只存一句话：非空就等于"首页要挂横幅 + 不许自动采集"。之所以不能只靠日志——上一版的失败
 * 正是喊完 Log.e 就没人再管过，横幅与采集闸门必须读同一个事实，否则界面和后台各说各话。
 *
 * 文案由 [[LibrarySelfCheck.recoveryNotice]] 生成后原样存这里：开机时算一次，首页每次渲染直接取，
 * 不必再去猜残骸文件名和进度条数（那两个数只在这一刻成立，重算出来的可能已经不是同一回事）。
 */
object LibraryRecovery {

    private const val PREFS = "library_recovery"
    private const val KEY_NOTICE = "pending_notice"

    /** 体检确认把残骸复制走了才调这里：动了文件才有欠账，没动就不该有横幅 */
    fun record(context: Context, notice: String) {
        prefs(context).edit().putString(KEY_NOTICE, notice).apply()
    }

    /** 非空即"待处置"：首页横幅的文案，同时也是下面那个闸门的开关 */
    fun pendingNotice(context: Context): String? = prefs(context).getString(KEY_NOTICE, null)

    /**
     * 采集闸门：片库刚被重建过，用户还没决定是找回进度还是就此作罢之前不往里写新东西。
     * 判据与横幅同源，避免"横幅还挂着、采集已经在改写片库"这种自相矛盾的中间态。
     */
    fun collectionBlocked(context: Context): Boolean = pendingNotice(context) != null

    /** 用户处置完毕（成功从备份恢复，或在设置页明确认领了这次重建） */
    fun acknowledge(context: Context) {
        prefs(context).edit().remove(KEY_NOTICE).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
