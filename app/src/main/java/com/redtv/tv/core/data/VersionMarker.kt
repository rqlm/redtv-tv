package com.redtv.tv.core.data

import android.content.Context

/**
 * 开机迁移的「跑过了」记号：五条整型版本迁移共用这一份读/写/抹语义。
 *
 * 为什么收拢：原先每条迁移各抄一遍 `getInt(KEY_DONE, 0) >= VERSION` / `putInt(KEY_DONE, VERSION)`
 * 的样板（站点角色、片库合并、红线清退、分类校正、封面替换）。这类样板抄错一个字符是**静默事故**——
 * `>=` 抄成 `>` 会让这条迁移每次开机重跑，key 抄错会让它永远不跑，两种都不报错、都不崩。
 *
 * 记号存在 SharedPreferences 里、**不跟库文件走**：从 U 盘换进一份外来片库时，本机这份
 * 「已经跑过 v$version」的记号还留着，新库里的老问题就会原样留着没人管——所以恢复片库要配套
 * 调 [resetMarker] 抹记号，那一侧的唯一入口是 [CatalogMigrations]。
 *
 * 第六条迁移（[ReviewPurgeMigration]）的记号是清单内容的 sha256 而不是版本号，语义不同，
 * 不套本类，硬套会把「清单变了要重跑」压成「版本号没变就不跑」。
 */
internal class VersionMarker(
    private val prefsName: String,
    private val key: String,
    private val version: Int,
) {

    private fun prefs(context: Context) = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    /** 记号缺失或低于当前版本都要重跑；等于或高于（例如回滚到旧包）则跳过 */
    fun isDone(context: Context): Boolean = prefs(context).getInt(key, 0) >= version

    /** 迁移成功后才写；写在事务与日志之外，失败路径由调用方的 `?: return` 拦住 */
    fun markDone(context: Context) {
        prefs(context).edit().putInt(key, version).apply()
    }

    /** 抹掉记号，让下一次开机在这份库上重跑一遍（从 U 盘恢复片库时用） */
    fun reset(context: Context) {
        prefs(context).edit().remove(key).apply()
    }
}
