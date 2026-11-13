package com.redtv.tv.core.data

/**
 * 内置源名册：19 站的单一常量源。
 *
 * [DataInitializer.DEFAULT_SOURCES] 与 [SiteRoleMigration.BACKUP_URLS] 都从此处派生，
 * 加新源只需在此追加一行，两个文件自动同步。
 *
 * 名册依据 cms-direct.json（2026-10-11 14:47 逐站实测）与本机同日串行复测：
 * 19 站里 5 站与在册源同后端——火狐/电影天堂/百度三站地址原样一致；量子(lzizy1)与非凡(api.ffzyapi)
 * 复测与在册的 cj.lziapi / cj.ffzyapi 同族页 pagecount/total/首条标题全同，判同一后端不重复接入；
 * 其余 14 站新增。搜索可用性（其中 6 站 wd= 不可用）不参与收不收的判定：不以"不支持搜索"失败接口。
 *
 * 主/备按 SRC-6（SRC-5 四维重排裁定）：主源=极速/暴风/樱花（各守一个内容圈），
 * 其余 16 站 role=1 备用——线路只在主源无覆盖时才顶上。老设备存量行由 SiteRoleMigration 补标。
 */

/** 内置源条目：名册的单一常量形式 */
data class BuiltinSource(
    val name: String,
    val apiUrl: String,
    /** 0=主源，1=备用源 */
    val role: Int
)

object BuiltinSources {
    internal val BUILTIN_SOURCES = listOf(
        BuiltinSource("百度资源", "https://api.apibdzy.com/api.php/provide/vod/", role = 1),
        BuiltinSource("火狐资源", "https://hhzyapi.com/api.php/provide/vod/", role = 1),
        BuiltinSource("至臻非凡", "https://cj.ffzyapi.com/api.php/provide/vod/", role = 1),
        // 2026-09-23 覆盖率评估接入：片单未命中 241 部中两源合计可回 101 部（https 实测可用）
        BuiltinSource("天堂资源", "https://caiji.dyttzyapi.com/api.php/provide/vod/", role = 1),
        BuiltinSource("量子资源", "https://cj.lziapi.com/api.php/provide/vod/", role = 1),
        // 2026-10-11 cms-direct.json 接入的 14 站（全 https、ac=list 与族分类 videolist 逐一复测过）
        BuiltinSource("暴风资源", "https://bfzyapi.com/api.php/provide/vod/", role = 0),
        BuiltinSource("茅台资源", "https://caiji.maotaizy.cc/api.php/provide/vod/", role = 1),
        BuiltinSource("索尼资源", "https://suoniapi.com/api.php/provide/vod/", role = 1),
        BuiltinSource("最大资源", "https://api.zuidapi.com/api.php/provide/vod/", role = 1),
        BuiltinSource("闪电资源", "https://sdzyapi.com/api.php/provide/vod/", role = 1),
        BuiltinSource("无尽资源", "https://api.wujinapi.me/api.php/provide/vod/", role = 1),
        BuiltinSource("金鹰资源", "https://jinyingzy.com/api.php/provide/vod/", role = 1),
        BuiltinSource("光速资源", "https://api.guangsuapi.com/api.php/provide/vod/", role = 1),
        BuiltinSource("红牛资源", "https://hongniuzy2.com/api.php/provide/vod/", role = 1),
        BuiltinSource("虎牙资源", "https://www.huyaapi.com/api.php/provide/vod/from/hym3u8", role = 1),
        BuiltinSource("极速资源", "https://jszyapi.com/api.php/provide/vod/", role = 0),
        BuiltinSource("樱花资源", "https://m3u8.apiyhzy.com/api.php/provide/vod/", role = 0),
        BuiltinSource("魔都资源", "https://www.mdzyapi.com/api.php/provide/vod/", role = 1),
        BuiltinSource("天涯资源", "https://tyyszy.com/api.php/provide/vod/", role = 1)
    )
}
