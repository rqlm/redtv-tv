package com.redtv.tv.feature.player

import java.net.URLEncoder

/**
 * 播放器按【返回】该去哪儿。
 *
 * 做成纯函数是因为这条路上只有「这一部是不是从详情页推进来的」这一个判据，
 * 而接线处（AppNav）要 NavController 运行环境——真机上一轮按键取证的成本比这里高一两个数量级。
 */
internal sealed class PlayerBackTarget {

    /** 下面那一格就是这一部的详情页：照常退一页 */
    object Pop : PlayerBackTarget()

    /** 下面不是详情页（首页「继续观看」卡片直进播放器）：改开这一部的详情页 */
    data class OpenDetail(val videoId: Long) : PlayerBackTarget()
}

internal object PlayerBackPlan {

    fun detailRoute(videoId: Long): String = "detail/$videoId"

    /**
     * 进播放器的路由只有这一处出口，因为布尔参数的字面量在这里是会崩的：
     * NavType.BoolType 只认 "true"/"false"，而 NavDeepLink 解析查询参数时把它的异常吞掉、
     * 直接把该参数丢掉，defaultValue 悄悄赢——写 `fromDetail=1` 不报错，只是永远被当成「卡片直进」。
     */
    fun playerRoute(
        videoId: Long,
        episodeIndex: Int,
        resumeSec: Int,
        lineKey: String?,
        fromDetail: Boolean
    ): String = buildString {
        append("player/").append(videoId).append('/').append(episodeIndex).append('/')
            .append(resumeSec).append("?fromDetail=").append(fromDetail)
        if (lineKey != null) {
            append("&lineKey=").append(URLEncoder.encode(lineKey, "UTF-8"))
        }
    }

    /**
     * 只有两处会进播放器：详情页的播放按钮（fromDetail=true）与首页继续观看卡片（false）。
     * 老人从卡片直进是为了「一键接着看」，这一段省掉详情页是刻意的；但退出去时不能省——
     * 落在首页等于这一部凭空消失，选集、线路、简介都要靠详情页才有入口。
     */
    fun decide(videoId: Long, fromDetail: Boolean): PlayerBackTarget =
        if (fromDetail) PlayerBackTarget.Pop else PlayerBackTarget.OpenDetail(videoId)

    /**
     * OSD 这一刻是不是真的画在屏幕上。按【返回】的判定与 OSD 的渲染守卫共用这一条：
     * 错误页/加载中/下架页里 controlsVisible 即使是 true，也没有可收的控制层，
     * 第一键必须直接走 onBack，不能让用户盲按第二次。
     */
    fun osdShown(controlsVisible: Boolean, streamUrl: String?, errorMessage: String?): Boolean =
        controlsVisible && streamUrl != null && errorMessage == null
}
