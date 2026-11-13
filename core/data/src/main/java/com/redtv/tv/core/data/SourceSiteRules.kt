package com.redtv.tv.core.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 设置页「添加影视接口」的入参校验。纯函数是为了让所有拒绝路径都能 JVM 单测覆盖，
 * 也为了校验口径只有一份——UI 提示和数据层守卫共用同一个答案。
 *
 * L4 阶段 C 起本对象被拆到 :core:data：采集侧（CollectorService/TargetBackfillService）
 * 也要在发请求前走同一份地址校验，跨模块必须可见，故由 internal 升 public。
 */
object SourceSiteRules {

    /**
     * 通过返回 null，否则返回给老人看的那句提示。
     *
     * 只校地址格式，不做连通性探测：用户口径是"存下来，不自动采集"，
     * 一次探测就是一次外部请求，等于违背这条口径，也会让保存按钮变成转圈。
     */
    fun validate(name: String, apiUrl: String, existingUrls: Set<String>): String? {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return "接口名称不能为空"
        val url = apiUrl.trim()
        if (url.isEmpty()) return "接口地址不能为空"
        addressRejectReason(url)?.let { return it }
        // 域名大小写不敏感：同一个源被存成两行就会在一轮采集里被拉两遍
        if (existingUrls.any { it.trim().equals(url, ignoreCase = true) }) return "这个地址已经添加过了"
        return null
    }

    /**
     * 地址本身够不够格发请求：存进去之前、每轮采集发请求之前都走这一份。
     *
     * 老地址（http 明文、或写坏了但当年存进去的）现在也在这里被拦下——
     * 库里可能已经躺着历史条目，采集侧据此报"地址不合规"，而不是发一次注定失败的请求。
     */
    fun addressRejectReason(rawUrl: String): String? {
        val url = rawUrl.trim()
        if (url.isEmpty()) return "接口地址不能为空"
        if (url.any { it.isWhitespace() }) return "接口地址不能有空格"
        // 只收 https：targetSdk 34 且没有配 cleartext 白名单，http 请求会被系统直接拒，
        // 存下来只会得到一个永远采不到的源。实测五个内置源与全部播放地址都是 https，收口零回归。
        if (!url.startsWith("https://")) return "接口地址要用 https:// 开头"
        if (url.length <= "https://".length) return "接口地址不完整，请检查后重试"
        // 只填了主机名一段（https://abc）多半是粘贴被截断
        if (!url.contains('.')) return "接口地址不完整，请检查后重试"
        // 交给 okhttp 的地址解析器兜底：主机名带下划线、端口越界这类串自己看着像地址，
        // 真发请求时却会当场抛异常，拦在存库前比拦在日志里划算
        if (url.toHttpUrlOrNull() == null) return "接口地址格式不对，请检查后重试"
        return null
    }
}
