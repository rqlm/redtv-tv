package com.redtv.tv.core.spider

/**
 * 源站特判规则:不同 CMS 站点可能有不同的 HTTP 行为(明文允许、UA 要求、分页语义等)。
 * 收敛到一个接口后,加新源只需注册一条 [SiteRule],不需要改 [CmsFetcher]/[com.redtv.tv.core.util.HttpClient]。
 *
 * 当前所有内置源都走 [DefaultSiteRule](行为与改造前完全一致),特判扩展点预留,
 * 未来加源时按需覆写接口成员即可。
 */
interface SiteRule {
    /** 是否允许 http 明文请求(当前全局只收 https,采集前由 SourceSiteRules 校验;此处预留扩展点) */
    val allowHttp1: Boolean get() = false

    /** UA 尾钩:部分源站要求 UA 后追加特定标识 */
    val uaTail: String get() = ""

    /** 分页参数名(默认 "pg") */
    val pageParam: String get() = "pg"

    /** 分类参数名(默认 "t") */
    val typeParam: String get() = "t"

    /** 列表/搜索的 ac 参数值(默认 "videolist") */
    val listAcValue: String get() = "videolist"

    /** 分类表的 ac 参数值(默认 "list") */
    val categoryAcValue: String get() = "list"
}

/** 默认规则:当前所有源站的行为(与改造前 CmsFetcher 硬编码完全一致) */
object DefaultSiteRule : SiteRule

/**
 * 源站规则注册表:按域名匹配,默认返回 [DefaultSiteRule]。
 * 加新源时,在此处注册一条 [SiteRule] 即可,不需要改 [CmsFetcher]。
 */
object SiteRuleRegistry {
    private val rules = mutableMapOf<String, SiteRule>()

    /** 按域名注册规则 */
    fun register(domain: String, rule: SiteRule) {
        rules[domain.lowercase()] = rule
    }

    /** 按 URL 查找规则:提取域名,匹配注册表,默认 [DefaultSiteRule] */
    fun forUrl(url: String): SiteRule {
        val domain = extractDomain(url) ?: return DefaultSiteRule
        return rules[domain] ?: DefaultSiteRule
    }

    private fun extractDomain(url: String): String? {
        val match = Regex("^https?://([^/]+)").find(url)
        return match?.groupValues?.get(1)?.lowercase()
    }
}
