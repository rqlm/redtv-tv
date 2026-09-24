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
     * 获取详情 ac=detail&ids=xxx
     */
    suspend fun detail(apiUrl: String, vodId: String): CmsVideoItem? {
        val response = fetchJson(appendParam(apiUrl, "ac=detail&ids=$vodId"))
        return response.items.firstOrNull()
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
                ?.replace(Regex("<[^>]+>"), "")
                ?.trim()

            CmsVideoItem(
                vodId = j["vod_id"]?.jsonPrimitive?.content ?: "",
                name = name,
                typeName = j["type_1"]?.jsonPrimitive?.content ?: "",
                year = j["vod_year"]?.jsonPrimitive?.content ?: "",
                area = j["vod_area"]?.jsonPrimitive?.content ?: "",
                pic = j["vod_pic"]?.jsonPrimitive?.content ?: "",
                remarks = j["vod_remarks"]?.jsonPrimitive?.content ?: "",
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
    val remarks: String = "",
    val playFrom: String = "",
    val playUrl: String = "",
    val desc: String? = null
)
