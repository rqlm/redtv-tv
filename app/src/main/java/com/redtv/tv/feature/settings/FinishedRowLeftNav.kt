package com.redtv.tv.feature.settings

/**
 * 设置页右栏【左】的落点判据（需求#7，2026-11-01）。
 *
 * 现状缺陷：右栏那颗 onPreviewKeyEvent 把【左】一律交回左列当前分组（那是 BUG-1 的修法，
 * 治的是"采后复查那一行按左跳了组"），但它顺带把已看完栏里的卡片也一起接管了——
 * 焦点在第 3 张海报上按【左】，左边明明还有两张，却直接跳回左列「已看完」那一格。
 *
 * 卡片高度对齐、几何搜索也靠不住：栏内卡片和左列那格竖向正对时，默认搜索会挑中左列。
 * 所以这里只回答两个能在 JVM 里判对错的问题：焦点落在第几张卡、这一张该把键给谁。
 * 真正"焦点确实跳过去了"由雷电设备轮 uiautomator 的 focused 节点量。
 */
internal object FinishedRowLeftNav {

    /**
     * 焦点在第 [index] 张卡上按【左】该落到哪一张：非最左 → 左邻那张；
     * 最左（[index] = 0）、焦点不在卡上（-1）、位次作废（>= [size]）→ null，交回左列那一格。
     */
    fun leftTarget(index: Int, size: Int): Int? =
        if (index in 1 until size) index - 1 else null

    /**
     * 从各卡自报的焦点地图算出焦点位次；没有卡报焦点就是 -1。
     *
     * 只认 [ids] 里还在的条目：清退或刷新后地图里可能留着旧 id 的 true，那种作废的焦点不算焦点。
     */
    fun focusedIndex(ids: List<Long>, focused: Map<Long, Boolean>): Int =
        ids.indexOfFirst { focused[it] == true }
}
