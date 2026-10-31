package com.redtv.tv.feature.detail

/**
 * 详情页线路区唯一剩下的那句计数（用户 2026-10-31 需求④：线路「上移和开始播放按钮同一行靠最右，
 * 只展示有多少条播放线路」）。
 *
 * 逐条列出来手动换线的那排胶囊删掉了：选线由测速选优与播放失败自动换线在选线层完成，
 * 页面上关于线路只剩这一句，所以措辞收在一处离线钉住。
 */
internal object DetailLineCount {

    /** 没有线路时返回 null：那一行本来就不渲染，摆一句「0 条播放线路」是给老人看的死胡同 */
    fun label(lineCount: Int): String? = if (lineCount <= 0) null else "$lineCount 条播放线路"
}
