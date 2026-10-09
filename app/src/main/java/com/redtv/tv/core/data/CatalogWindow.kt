package com.redtv.tv.core.data

/**
 * 首页「全部影视」一次取回的窗口。单独建对象是为了让上限和触顶判据都测得到——
 * LocalRepository 要 Context，JVM 单测碰不了。
 */
internal object CatalogWindow {

    /** 取回上限：与首页网格懒加载配合，DB 层不再分片。现片库 876 部，这里留的是翻倍余量 */
    const val LIMIT = 1500

    /**
     * 取回条数 == 上限即判定被截断：网格表头显示的就是这个列表的长度，
     * 触顶后表头会比真实片库少，静默吞片不可接受，必须由调用方喊出来。
     */
    fun isTruncated(returnedCount: Int): Boolean = returnedCount >= LIMIT
}
