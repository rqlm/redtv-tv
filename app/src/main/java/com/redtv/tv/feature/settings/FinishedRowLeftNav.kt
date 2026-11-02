package com.redtv.tv.feature.settings

/** 每张卡自己声明【左】那条边给谁：左邻那张卡，还是左列当前这一格 */
internal enum class FinishedCardLeft { Rail, PreviousCard }

/**
 * 设置页右栏【左】的落点判据（需求#7，2026-11-01）。
 *
 * 现状缺陷：右栏那颗 onPreviewKeyEvent 把【左】一律接管——焦点在第 3 张海报上按【左】，
 * 左边明明还有两张，却直接跳回左列「已看完」那一格。
 *
 * 2026-11-01 设备轮 r4 判 FAIL 后换了做法：抢焦（`requestFocus()`）交给每张卡自己声明
 * [androidx.compose.ui.focus.focusProperties]，处理器只在"焦点根本不在这栏卡上"时才接管。
 * r4 的读数是：位次算对了、index 0 那条【左】也正确回到左列，失败只在 index≥1 那颗
 * `card.requestFocus()`——它在按键派发里既不抛异常也不移动焦点，所以吞掉键之后原地不动。
 *
 * 这里只回答几个能在 JVM 里判对错的问题：每张卡该把【左】声明给谁、处理器在什么情况下才接管、
 * 跨 Tab 时焦点地图要不要作数。
 * 真正"焦点确实跳到左邻那一张"由雷电设备轮 uiautomator 的 focused 节点量。
 */
internal object FinishedRowLeftNav {

    /**
     * 焦点在第 [index] 张卡上时，这张卡把【左】声明给谁：
     * 最左（[index] = 0）→ 左列那一格；其余 → 左邻那张卡。
     */
    fun cardLeft(index: Int): FinishedCardLeft =
        if (index == 0) FinishedCardLeft.Rail else FinishedCardLeft.PreviousCard

    /**
     * 右栏那颗处理器要不要接管【左】：只有焦点[不在]本栏任意一张卡上时才接管并交回左列
     * （BUG-1 的出口——焦点在同组按钮/提示行上，或其他分组根本没有卡）。
     *
     * 焦点在卡上时必须放行：此时往左走归每张卡自己的 `focusProperties` 管，
     * 处理器再抢焦就把左邻那条路堵死了（r4 量的正是这个）。
     * [index] = -1 是没卡报焦点；[index] >= [size] 是名单变短、地图上那位发作废。
     */
    fun shouldInterceptLeft(index: Int, size: Int): Boolean = index !in 0 until size

    /**
     * 从各卡自报的焦点地图算出焦点位次；没有卡报焦点就是 -1。
     *
     * 只认 [ids] 里还在的条目：清退或刷新后地图里可能留着旧 id 的 true，那种作废的焦点不算焦点。
     */
    fun focusedIndex(ids: List<Long>, focused: Map<Long, Boolean>): Int =
        ids.indexOfFirst { focused[it] == true }

    /**
     * 跨 Tab 陈旧焦点防护：右栏那颗处理器是所有 Tab 共用的，而各卡自报的 [focused] 地图
     * 不随切 Tab 清空——离开「已看完」Tab 时若某卡 `onFocusChanged(false)` 没可靠触发，
     * 残留的 true 会让 [focusedIndex] 在别的 Tab 上也算出 >=0，[shouldInterceptLeft] 于是
     * 返回 false、别的 Tab 按【左】回不到左列（BUG-1 复发）。
     *
     * 判据：不在「已看完」Tab（[onFinishedTab]=false）时位次一律 -1——那些 Tab 本就没有本栏卡，
     * 按【左】就该一律交回左列。在「已看完」Tab 时照 [focusedIndex] 原样，栏内放行给每张卡
     * 自己的 `focusProperties`。
     */
    fun effectiveFocusedIndex(onFinishedTab: Boolean, ids: List<Long>, focused: Map<Long, Boolean>): Int =
        if (onFinishedTab) focusedIndex(ids, focused) else -1
}
