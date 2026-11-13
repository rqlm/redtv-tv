package com.redtv.tv.core.spider

import com.redtv.tv.core.common.VideoNormalizer
import com.redtv.tv.core.util.HttpClient
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * CMS 响应解析层：HttpClient 出口被桩化，无真实网络。
 * 锁定列表解析、字段兜底、脏行过滤、URL 拼接与错误传递。
 */
class CmsFetcherTest {

    private var lastRequestUrl: String? = null

    @Before
    fun setup() {
        mockkObject(HttpClient)
    }

    @After
    fun tearDown() {
        unmockkAll()
        lastRequestUrl = null
    }

    private fun stubResponse(body: String, code: Int = 200) {
        every { HttpClient.cmsGet(any()) } answers {
            val url = firstArg<String>()
            lastRequestUrl = url
            Response.Builder()
                .request(Request.Builder().url("https://stub.local").build())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("stub")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }

    private fun stubBytes(bytes: ByteArray, contentType: String) {
        every { HttpClient.cmsGet(any()) } answers {
            val url = firstArg<String>()
            lastRequestUrl = url
            Response.Builder()
                .request(Request.Builder().url("https://stub.local").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("stub")
                .body(bytes.toResponseBody(contentType.toMediaType()))
                .build()
        }
    }

    private val feedJson = """
        {
          "code": 1, "page": 1, "pagecount": 3, "limit": 20, "total": 55,
          "list": [
            {"vod_id":"7","vod_name":" 亮剑 ","type_1":"国产剧","vod_year":"2005","vod_area":"大陆",
             "vod_pic":"https://p/1.jpg","vod_content":"<p>涉及<b>战争</b>题材</p>",
             "vod_play_from":"qq#youku","vod_play_url":"第1集""" + '$' + """https://a/1.m3u8#第2集""" + '$' + """https://a/2.m3u8"},
            {"vod_id":"8","vod_name":"","vod_play_url":"x"},
            {"vod_id":"9","vod_blurb":"短简介","vod_name":"红色电波"}
          ]
        }
    """.trimIndent()

    @Test
    fun `列表解析-计数与条目字段`() {
        stubResponse(feedJson)
        val resp = runBlocking { CmsFetcher().list("https://cms.local/api.php/provide/vod/") }

        assertEquals(3, resp.pageCount)
        assertEquals(55, resp.total)
        assertEquals(2, resp.items.size) // 空名行被过滤

        val first = resp.items[0]
        assertEquals("7", first.vodId)
        assertEquals("亮剑", first.name) // 首尾空白已 trim
        assertEquals("国产剧", first.typeName)
        assertEquals("2005", first.year)
        assertEquals("大陆", first.area)
        assertEquals("qq#youku", first.playFrom)
        assertEquals("第1集" + '$' + "https://a/1.m3u8#第2集" + '$' + "https://a/2.m3u8", first.playUrl)
        assertEquals("涉及战争题材", first.desc) // HTML 标签剥离
    }

    @Test
    fun `vod_content 缺失时回落 vod_blurb`() {
        stubResponse(feedJson)
        val resp = runBlocking { CmsFetcher().list("https://cms.local/api.php/provide/vod/") }
        assertEquals("短简介", resp.items[1].desc)
    }

    /**
     * 真实源响应的形态（2026-10-08 抓 hhzyapi 实测）：分类名的键是 type_name，源里没有 type_1，
     * 所以喂给 classify 的 typeName 恒空——分类维度今天不参与红线判定，这是现行口径的一部分。
     * 这一条钉住"只落库、不喂判定"：categoryName 拿到真值，typeName 仍然为空。
     */
    @Test
    fun `真实源形态-分类名只落库不喂判定`() {
        stubResponse(
            """{"list":[{"vod_id":"1","vod_name":"某部无关剧","type_id":"24","type_id_1":"17",
              "type_name":"战争片"}]}""".trimIndent()
        )
        val item = runBlocking { CmsFetcher().list("https://cms.local/api") }.items[0]
        assertEquals("战争片", item.categoryName)
        assertEquals("", item.typeName)
        assertNull(VideoNormalizer.classify(item.name, item.typeName, item.area, item.desc))
        // 喂上分类名，"战争"两个字就能把一部零红色信号的剧判成抗战剧——这正是它必须留在判定外的原因
        assertEquals("抗战", VideoNormalizer.classify(item.name, item.categoryName, item.area, item.desc))
    }

    @Test
    fun `简介实体随标签一并解码，不留 &quot 字面量`() {
        stubResponse(
            """{"list":[{"vod_id":"1","vod_name":"一触即发",
              "vod_content":"<p>第一部&quot;微电影&quot;&#44;主演&#39;吴彦祖&#39;</p>"}]}""".trimIndent()
        )
        val resp = runBlocking { CmsFetcher().list("https://cms.local/api.php/provide/vod/") }
        assertEquals("第一部\"微电影\",主演'吴彦祖'", resp.items[0].desc)
    }

    @Test
    fun `stripHtml-双重转义只解一层`() {
        // 源站把 &amp;quot; 存成字面量，解成 &quot; 后必须停手，否则正文凭空出现引号
        assertEquals("&quot;", CmsFetcher.stripHtml("&amp;quot;"))
    }

    @Test
    fun `stripHtml-十六进制实体与越界码点`() {
        assertEquals("剑", CmsFetcher.stripHtml("&#x5251;"))
        assertEquals("&#x110000;", CmsFetcher.stripHtml("&#x110000;")) // 超出 Unicode 码点空间，原样保留
        assertEquals("&#xD800;", CmsFetcher.stripHtml("&#xD800;"))     // 孤立代理项，toChars 会抛
        assertEquals("&", CmsFetcher.stripHtml("&amp;"))
    }

    @Test
    fun `stripHtml-常见排版实体`() {
        assertEquals("“亮剑”—… ", CmsFetcher.stripHtml("&ldquo;亮剑&rdquo;&mdash;&hellip;&nbsp;"))
    }

    @Test
    fun `list 参数拼接-ac 分页与分类`() {
        stubResponse(feedJson)
        runBlocking { CmsFetcher().list("https://cms.local/api.php/provide/vod/", typeId = 4, page = 2) }
        assertTrue(lastRequestUrl!!.contains("ac=videolist"))
        assertTrue(lastRequestUrl!!.contains("t=4"))
        assertTrue(lastRequestUrl!!.contains("pg=2"))
    }

    @Test
    fun `api 已带查询串时用 & 追加参数`() {
        stubResponse(feedJson)
        runBlocking { CmsFetcher().list("https://cms.local/vod?token=abc") }
        assertTrue(lastRequestUrl!!.startsWith("https://cms.local/vod?token=abc&ac=videolist"))
    }

    @Test
    fun `search 关键词 URL 编码`() {
        stubResponse(feedJson)
        runBlocking { CmsFetcher().search("https://cms.local/api.php/provide/vod/", "亮剑 2005") }
        // URLEncoder 空格转 '+'，整词 percent-encoded
        assertTrue("实际: $lastRequestUrl", lastRequestUrl!!.contains("wd=%E4%BA%AE%E5%89%91+2005"))
    }

    @Test
    fun `categories 兼容 class 与 types 键并过滤无名项`() {
        stubResponse("""{"class":[{"type_id":"1","type_name":"国产剧"},{"type_name":""},{"x":1}]}""")
        assertEquals(listOf(CmsType(1, "国产剧")), runBlocking { CmsFetcher().categories("https://cms.local/api") })

        stubResponse("""{"types":[{"type_id":"2","type_name":"综艺"}]}""")
        assertEquals(listOf(CmsType(2, "综艺")), runBlocking { CmsFetcher().categories("https://cms.local/api") })

        stubResponse("""{"code":1}""")
        assertTrue(runBlocking { CmsFetcher().categories("https://cms.local/api") }.isEmpty())
    }

    /**
     * 采集窗口改成按时间水位线记账（2026-10-11 裁定），水位线的输入就是条目上的 vod_time。
     * 只断言"同一串每次都解成同一个数"和新串比旧串大，不钉绝对毫秒——设备时区不该改变判停的方向。
     */
    @Test
    fun `vod_time 解析-同串同值且更晚的串给出更大的数`() {
        val old = CmsFetcher.parseCmsTime("2025-12-06 12:26:40")
        val newer = CmsFetcher.parseCmsTime("2026-10-11 08:00:00")
        assertTrue("old=$old 应大于 0", old > 0L)
        assertEquals(old, CmsFetcher.parseCmsTime("2025-12-06 12:26:40"))
        assertTrue("newer=$newer 应大于 old=$old", newer > old)
    }

    @Test
    fun `vod_time 读不懂一律当未知绝不猜`() {
        assertEquals(0L, CmsFetcher.parseCmsTime(null))
        assertEquals(0L, CmsFetcher.parseCmsTime(""))
        assertEquals(0L, CmsFetcher.parseCmsTime("   "))
        assertEquals(0L, CmsFetcher.parseCmsTime("2025-12-06")) // 缺时分秒：精度不够不能拿来判停
        assertEquals(0L, CmsFetcher.parseCmsTime("1765000000")) // 纯数字串：不猜它是秒还是页号
        assertEquals(0L, CmsFetcher.parseCmsTime("2026-13-45 99:00:00")) // 非法字段，非宽松模式必须拒
        assertEquals(0L, CmsFetcher.parseCmsTime("not a time"))
    }

    // ---- 响应体上限：坏源把几百 MB 塞进一页时，采集进程不能跟着一起 OOM ----

    @Test
    fun `默认响应体上限为 8 MiB`() {
        assertEquals(8L * 1024 * 1024, CmsFetcher.MAX_BODY_BYTES)
    }

    @Test
    fun `响应体超过上限时抛网络类异常而不是整段读入`() {
        stubResponse("x".repeat(65))

        val e = assertThrows(CmsBodyTooLargeException::class.java) {
            runBlocking { CmsFetcher(maxBodyBytes = 64).list("https://cms.local/api.php/provide/vod/") }
        }

        assertEquals(64L, e.limit)
        assertTrue("必须留在 IOException 家族，才能被 ErrorClassifier 认成网络类", e is IOException)
    }

    @Test
    fun `响应体恰好等于上限时照常解析`() {
        stubResponse(feedJson)
        val limit = feedJson.toByteArray(Charsets.UTF_8).size.toLong()

        val resp = runBlocking {
            CmsFetcher(maxBodyBytes = limit).list("https://cms.local/api.php/provide/vod/")
        }

        assertEquals(2, resp.items.size)
    }

    @Test
    fun `上限必须为正数`() {
        assertThrows(IllegalArgumentException::class.java) { CmsFetcher(maxBodyBytes = 0) }
    }

    @Test
    fun `按 Content-Type 的 charset 解码响应体`() {
        val json = """{"list":[{"vod_id":"1","vod_name":"亮剑"}]}"""
        stubBytes(json.toByteArray(charset("GBK")), "application/json; charset=gbk")

        val item = runBlocking { CmsFetcher().list("https://cms.local/api") }.items[0]

        assertEquals("亮剑", item.name)
    }

    @Test
    fun `UTF-8 BOM 照旧被剥掉`() {
        val json = """{"list":[{"vod_id":"1","vod_name":"亮剑"}]}"""
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        stubBytes(bom + json.toByteArray(Charsets.UTF_8), "application/json")

        val item = runBlocking { CmsFetcher().list("https://cms.local/api") }.items[0]

        assertEquals("亮剑", item.name)
    }

    @Test
    fun `条目带上源站时间`() {
        stubResponse(
            """{"pagecount":3,"total":20,"list":[{"vod_id":"7","vod_name":"亮剑",
              "vod_time":"2026-10-11 08:00:00"}]}""".trimIndent()
        )
        val item = runBlocking { CmsFetcher().list("https://cms.local/api") }.items[0]
        assertTrue("实际: ${item.updatedAt}", item.updatedAt > 0L)
        assertEquals(CmsFetcher.parseCmsTime("2026-10-11 08:00:00"), item.updatedAt)
    }

    @Test
    fun `源不给 vod_time 时条目时间为零且不影响其他字段`() {
        stubResponse("""{"list":[{"vod_id":"7","vod_name":"亮剑","vod_year":"2005"}]}""")
        val item = runBlocking { CmsFetcher().list("https://cms.local/api") }.items[0]
        assertEquals(0L, item.updatedAt)
        assertEquals("亮剑", item.name)
        assertEquals("2005", item.year)
    }

    @Test
    fun `非2xx响应抛携带状态码的异常`() {
        stubResponse("{}", code = 403)
        val e = runCatching {
            runBlocking { CmsFetcher().list("https://cms.local/api") }
        }.exceptionOrNull()
        assertTrue(e is Exception)
        assertTrue("实际: ${e?.message}", e!!.message!!.contains("403"))
        // 必须是 IOException 家族，否则 ErrorClassifier 认不出网络类失败，只能给通用文案
        assertTrue("实际: $e", e is java.io.IOException)
        assertEquals(403, (e as CmsHttpException).code)
        assertEquals("https://cms.local/api?ac=videolist&pg=1", e.url)
    }

    @Test
    fun `非法JSON响应异常上抛不静默`() {
        stubResponse("<html>not json</html>")
        val r = runCatching {
            runBlocking { CmsFetcher().list("https://cms.local/api") }
        }
        assertTrue(r.isFailure)
    }

    @Test
    fun `自报零页与没报页数不能混成同一个数`() {
        // 采集深度按接口自报走：pagecount=0 是"这个分类确实是空的"（实测 19 站的战争片全是 0），
        // 字段缺失是"不知道有多少页"。两者都落成 0，"不知道"就会被当成"没有"，整站一页都不采
        stubResponse("""{"code":1,"page":1,"pagecount":0,"total":0,"list":[]}""")
        assertEquals(0, runBlocking { CmsFetcher().list("https://cms.local/api") }.pageCount)

        stubResponse("""{"code":1,"page":1,"total":55,"list":[]}""")
        assertEquals(-1, runBlocking { CmsFetcher().list("https://cms.local/api") }.pageCount)

        // 脏串（空串/非数字）等同于没报：猜一个深度不如说"不知道"
        stubResponse("""{"code":1,"pagecount":"","list":[]}""")
        assertEquals(-1, runBlocking { CmsFetcher().list("https://cms.local/api") }.pageCount)
    }
}
