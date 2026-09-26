package com.redtv.tv.core.spider

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * CMS 采集源客户端（TVBox type 0/1）
 */
class CmsFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 获取视频列表 ac=videolist
     */
    suspend fun list(apiUrl: String, typeId: Int = 0, page: Int = 1): CmsResponse {
        val params = buildList {
            add("ac=videolist")
            if (typeId > 0) add("t=$typeId")
            add("pg=$page")
        }.joinToString("&")
        return fetchJson(appendParam(apiUrl, params))
    }

    /**
     * 获取分类表 ac=list
     */
    suspend fun categories(apiUrl: String): List<CmsType> {
        val response = fetchJson(appendParam(apiUrl, "ac=list"))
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
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val response = fetchJson(appendParam(apiUrl, "ac=videolist&wd=$encoded"))
        return response.items
    }

    private suspend fun fetchJson(url: String): CmsResponse {
        val request = Request.Builder()
            .url(url)
            // 部分CMS（如天堂dytt）拉黑自定义UA返回403，用通用移动端UA
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
            .get()
            .build()

        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("CMS 请求失败: ${response.code} $url")
            }
            val body = response.body?.string() ?: throw Exception("响应体为空: $url")
            parseResponse(body)
        }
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
                typeName = j["type_1"]?.jsonPrimitive?.content ?: "",
                year = j["vod_year"]?.jsonPrimitive?.content ?: "",
                area = j["vod_area"]?.jsonPrimitive?.content ?: "",
                pic = j["vod_pic"]?.jsonPrimitive?.content ?: "",
                playFrom = j["vod_play_from"]?.jsonPrimitive?.content ?: "",
                playUrl = j["vod_play_url"]?.jsonPrimitive?.content ?: "",
                desc = desc
            )
        } ?: emptyList()

        return CmsResponse(
            raw = root,
            pageCount = root["pagecount"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            total = root["total"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            items = items
        )
    }

    companion object {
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

data class CmsResponse(
    val raw: JsonObject,
    val pageCount: Int = 0,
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
    val year: String = "",
    val area: String = "",
    val pic: String = "",
    val playFrom: String = "",
    val playUrl: String = "",
    val desc: String? = null
)
