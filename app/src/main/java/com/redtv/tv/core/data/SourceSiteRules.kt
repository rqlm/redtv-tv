package com.redtv.tv.core.data

/**
 * 设置页「添加影视接口」的入参校验。纯函数是为了让三条拒绝路径都能 JVM 单测覆盖，
 * 也为了校验口径只有一份——UI 提示和数据层守卫共用同一个答案。
 */
internal object SourceSiteRules {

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
        if (url.any { it.isWhitespace() }) return "接口地址不能有空格"
        if (!(url.startsWith("http://") || url.startsWith("https://"))) return "接口地址要以 http:// 或 https:// 开头"
        if (url.length <= "https://".length || !url.contains('.')) return "接口地址不完整，请检查后重试"
        // 域名大小写不敏感：同一个源被存成两行就会在一轮采集里被拉两遍
        if (existingUrls.any { it.trim().equals(url, ignoreCase = true) }) return "这个地址已经添加过了"
        return null
    }
}
