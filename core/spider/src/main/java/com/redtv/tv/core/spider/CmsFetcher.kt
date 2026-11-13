package com.redtv.tv.core.spider

import com.redtv.tv.core.util.HttpClient
import com.redtv.tv.core.util.LogSafe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ResponseBody
import okio.Buffer
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * CMS 采集源客户端（TVBox type 0/1）
 */
class CmsFetcher(
    /** 单次响应体的字节上限：坏源把整页塞成几百 MB 时，采集进程不能跟着一起 OOM */
    private val maxBodyBytes: Long = MAX_BODY_BYTES,
    /** 源站特判规则:默认按 URL 域名查 SiteRuleRegistry,未注册的走 DefaultSiteRule */
    private val siteRuleProvider: (String) -> SiteRule = { SiteRuleRegistry.forUrl(it) }
) {

    init {
        require(maxBodyBytes > 0) { "响应体上限必须为正数: $maxBodyBytes" }
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 获取视频列表 ac=videolist
     */
    suspend fun list(apiUrl: String, typeId: Int = 0, page: Int = 1): CmsResponse {
        val rule = siteRuleProvider(apiUrl)
        val params = buildList {
            add("ac=${rule.listAcValue}")
            if (typeId > 0) add("${rule.typeParam}=$typeId")
            add("${rule.pageParam}=$page")
        }.joinToString("&")
        return fetchJson(appendParam(apiUrl, params), rule)
    }

    /**
     * 获取分类表 ac=list
     */
    suspend fun categories(apiUrl: String): List<CmsType> {
        val rule = siteRuleProvider(apiUrl)
        val response = fetchJson(appendParam(apiUrl, "ac=${rule.categoryAcValue}"), rule)
        val typesArray = response.raw["class"] ?: response.raw["types"] ?: return emptyList()
        return typesArray.jsonArray.mapNotNull { obj ->
            val jsonObj = obj.jsonObject
            CmsType(
                id = jsonObj["type_id"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                name = jsonObj["type_name"]?.jsonPrimitive?.content ?: ""
            ).takeIf { it.name.isNotEmpty() }
        }
    }

    /**
     * 搜索 ac=videolist&wd=keyword
     */
    suspend fun search(apiUrl: String, keyword: String): List<CmsVideoItem> {
        val rule = siteRuleProvider(apiUrl)
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val response = fetchJson(appendParam(apiUrl, "ac=${rule.listAcValue}&wd=$encoded"), rule)
        return response.items
    }

    private suspend fun fetchJson(url: String, rule: SiteRule): CmsResponse {
        return HttpClient.cmsGet(url, rule.uaTail).use { response ->
            if (!response.isSuccessful) throw CmsHttpException(response.code, url)
            val body = response.body ?: throw IOException("响应体为空: ${LogSafe.url(url)}")
            parseResponse(readCapped(body))
        }
    }

    /**
     * 有界读取响应体：只多读 1 字节用来判断"是否越界"，于是**正好等于上限**的响应照常解析。
     * 解码不自己实现——把已读进 [Buffer] 的字节套一层 [ResponseBody] 再走 `string()`，
     * charset 与 BOM 处理跟原来逐字节一致。
     */
    private fun readCapped(body: ResponseBody): String {
        val source = body.source()
        val buffer = Buffer()
        var total = 0L
        while (true) {
            val read = source.read(buffer, minOf(READ_CHUNK_BYTES, maxBodyBytes - total + 1))
            if (read == -1L) break
            total += read
            if (total > maxBodyBytes) throw CmsBodyTooLargeException(maxBodyBytes)
        }
        val capped = object : ResponseBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = total
            override fun source() = buffer
        }
        return capped.string()
    }

    private fun appendParam(api: String, param: String): String {
        return if (api.contains("?")) "$api&$param" else "$api?$param"
    }

    private fun parseResponse(body: String): CmsResponse {
        val root = json.parseToJsonElement(body).jsonObject
        val items = root["list"]?.jsonArray?.mapNotNull { obj ->
            val j = obj.jsonObject
            val name = j["vod_name"]?.jsonPrimitive?.content?.trim() ?: return@mapNotNull null
            if (name.isEmpty()) return@mapNotNull null

            val desc = (j["vod_content"]?.jsonPrimitive?.content ?: j["vod_blurb"]?.jsonPrimitive?.content)
                ?.let { stripHtml(it).trim() }

            CmsVideoItem(
                vodId = j["vod_id"]?.jsonPrimitive?.content ?: "",
                name = name,
                // 源里没有 type_1 这个键（实测真实键是 type_name），所以这行恒空——分类维度今天并未参与判定。
                // 把它填上等于换红线判据（"谍战/战争片"这类标签会开始决定归类），须先经用户裁夺；
                // 现在只让真实分类名走下面的 categoryName 落库攒证据
                typeName = j["type_1"]?.jsonPrimitive?.content ?: "",
                categoryName = j["type_name"]?.jsonPrimitive?.content ?: "",
                year = j["vod_year"]?.jsonPrimitive?.content ?: "",
                area = j["vod_area"]?.jsonPrimitive?.content ?: "",
                pic = j["vod_pic"]?.jsonPrimitive?.content ?: "",
                playFrom = j["vod_play_from"]?.jsonPrimitive?.content ?: "",
                playUrl = j["vod_play_url"]?.jsonPrimitive?.content ?: "",
                desc = desc,
                updatedAt = parseCmsTime(j["vod_time"]?.jsonPrimitive?.content)
            )
        } ?: emptyList()

        return CmsResponse(
            raw = root,
            // 缺字段/脏串给 -1（"不知道有多少页"），自报 0 留 0（"这个分类是空的"）：
            // 采集深度按接口自报走，这两个数走的是完全不同的分支
            pageCount = root["pagecount"]?.jsonPrimitive?.content?.toIntOrNull() ?: -1,
            total = root["total"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            items = items
        )
    }

    companion object {
        /** 默认单次响应体上限 8 MiB：19 站实测单页 JSON 都在 1 MiB 以内，留足余量又不至于被坏源拖垮 */
        internal const val MAX_BODY_BYTES = 8L * 1024 * 1024

        private const val READ_CHUNK_BYTES = 8L * 1024

        /**
         * 源站条目时间 `vod_time`（形如 `2026-10-11 08:00:00`）→ epoch millis。
         *
         * 读不懂一律给 0（未知），绝不猜：这个值是采集水位线的输入，猜错一次就会把一批还没采过的
         * 新片当成"已经采过"永久漏掉。非宽松模式，所以 `2026-13-45` 这种脏串是拒掉而不是滚成别的日期。
         */
        internal fun parseCmsTime(raw: String?): Long {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return 0L
            return runCatching {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                    .apply { isLenient = false }
                    .parse(text)?.time
            }.getOrNull() ?: 0L
        }


        /** &amp; 必须排在最后，否则 "&amp;quot;" 会被二次解成引号 */
        private val NAMED_ENTITIES = listOf(
            "&quot;" to "\"", "&apos;" to "'", "&lt;" to "<", "&gt;" to ">",
            "&ldquo;" to "\u201c", "&rdquo;" to "\u201d", "&mdash;" to "\u2014",
            "&hellip;" to "\u2026", "&nbsp;" to " ", "&amp;" to "&"
        )

        /** CMS 简介混排 HTML 标签与实体，实体不解码就会以 "&quot;" 字面量显示到详情页 */
        internal fun stripHtml(raw: String): String {
            val noTags = raw.replace(Regex("<[^>]+>"), "")
            val numeric = Regex("&#(x?)([0-9a-fA-F]{1,6});").replace(noTags) { m ->
                val radix = if (m.groupValues[1].isEmpty()) 10 else 16
                val cp = m.groupValues[2].toIntOrNull(radix) ?: return@replace m.value
                if (cp in 0..0x10FFFF && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else m.value
            }
            return NAMED_ENTITIES.fold(numeric) { s, (entity, ch) -> s.replace(entity, ch) }
        }
    }
}

/**
 * CMS 返回非 2xx。继承 IOException 才能被 ErrorClassifier 认成网络类异常——
 * 此前抛裸 Exception，403/404 一律落到"加载失败，请重试"的通用文案。
 *
 * message 不带地址：这个串会直接流进 UI 的错误文案（HomeViewModel/DetailViewModel 用 e.message）
 * 和回填日志，而 CMS 地址的查询串里可能夹着 token/签名。要定位就取 [url]，按主机打。
 */
class CmsHttpException(val code: Int, val url: String) : IOException("CMS 请求失败: $code")

/**
 * CMS 响应体超过字节上限。继承 IOException 才能被 ErrorClassifier 认成网络类异常；
 * message 同样不带地址——它会流进 UI 文案与采集日志。
 */
class CmsBodyTooLargeException(val limit: Long) : IOException("CMS 响应体超过 $limit 字节上限")

data class CmsResponse(
    val raw: JsonObject,
    /** 接口自报的总页数：0 = 这个分类是空的，-1 = 没报/读不懂（未知），正数 = 真实深度 */
    val pageCount: Int = -1,
    val total: Int = 0,
    val items: List<CmsVideoItem> = emptyList()
)

data class CmsType(
    val id: Int,
    val name: String
)

data class CmsVideoItem(
    val vodId: String,
    val name: String,
    val typeName: String = "",
    /** 源站给的一级分类名（真实键 type_name）。只落库留痕，不参与 classify 判定 */
    val categoryName: String = "",
    val year: String = "",
    val area: String = "",
    val pic: String = "",
    val playFrom: String = "",
    val playUrl: String = "",
    val desc: String? = null,
    /** 源站的 vod_time（epoch millis）；源没给或读不懂为 0。采集窗口按时间水位线记账要靠它 */
    val updatedAt: Long = 0L
)
