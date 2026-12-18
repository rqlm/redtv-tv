package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SEARCH_VIDEO_BRIEF_SQL
import com.redtv.tv.core.data.local.VideoBriefRow
import com.redtv.tv.core.data.local.VideoDao
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

class SearchRepositoryTest {
    private lateinit var connection: Connection
    private lateinit var repository: LocalRepository
    private val queried = mutableListOf<Int>()

    @Before
    fun setUp() {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:")
        connection.createStatement().use { statement ->
            statement.execute(
                """CREATE TABLE tb_video (
                    id INTEGER PRIMARY KEY, title TEXT NOT NULL, year TEXT, category TEXT,
                    cover_url TEXT, status INTEGER, deleted INTEGER, mod1_state INTEGER,
                    create_time INTEGER
                )"""
            )
            statement.execute(
                """CREATE TABLE tb_play_line (
                    video_id INTEGER, episode_index INTEGER, deleted INTEGER
                )"""
            )
        }
        // Room 本身依赖 Android SQLite；只替换这一层，用 JDBC 执行原 DAO SQL。
        val dao = mockk<VideoDao>()
        coEvery { dao.searchBrief(any(), any()) } coAnswers {
            query(firstArg<String>(), secondArg<Int>()).also { queried.add(it.size) }
        }
        val db = mockk<AppDatabase>()
        every { db.videoDao() } returns dao
        mockkObject(AppDatabase.Companion)
        every { AppDatabase.getDatabase(any()) } returns db
        repository = LocalRepository(mockk<Context>())
    }

    @After
    fun tearDown() {
        unmockkObject(AppDatabase.Companion)
        connection.close()
    }

    @Test
    fun `只匹配可见片名 同时入库按 id 降序`() = runTest {
        video(1, "电视剧 潜伏", time = 100)
        video(3, "潜伏：经典", time = 100)
        video(5, "潜伏：已拦停", status = 0, time = 999)
        video(6, "潜伏：已删除", deleted = 1, time = 999)
        video(7, "潜伏：存疑", mod1 = 2, time = 999)
        video(8, "Red Spark", time = 100)
        video(9, "潜伏：未审", mod1 = 0, time = 999)

        assertEquals(listOf(3L, 1L), repository.searchVideos("  潜伏  ").getOrThrow().items.map { it.id })
        assertEquals(listOf(8L), repository.searchVideos("SpArK").getOrThrow().items.map { it.id })
    }

    @Test
    fun `百分号下划线反斜杠和引号按字面匹配`() = runTest {
        video(1, "剧名 100%")
        video(2, "剧名 1000")
        video(3, "剧名_A")
        video(4, "剧名XA")
        video(5, """片名\终章""")
        video(6, "片名终章")
        video(7, "片名 'OR'")

        val cases = mapOf("100%" to 1L, "_A" to 3L, """\终""" to 5L, "'OR'" to 7L)
        for ((query, id) in cases) {
            assertEquals(query, listOf(id), repository.searchVideos(query).getOrThrow().items.map { it.id })
        }
    }

    @Test
    fun `最多返回120张卡 第121条仅作为有更多的标记`() = runTest {
        for (id in 1L..120L) video(id, "共同片名 $id", time = 100)
        val exactly120 = repository.searchVideos("共同片名").getOrThrow()

        assertEquals(120, exactly120.items.size)
        assertFalse(exactly120.hasMore)

        video(121, "共同片名 121", time = 100)
        val exactly121 = repository.searchVideos("共同片名").getOrThrow()
        assertEquals((121L downTo 2L).toList(), exactly121.items.map { it.id })
        assertTrue(exactly121.hasMore)

        video(122, "共同片名 122", time = 50)
        val overLimit = repository.searchVideos("共同片名").getOrThrow()
        assertEquals(exactly121, overLimit)
        assertEquals(listOf(120, 121, 121), queried)
    }

    @Test
    fun `搜索卡映射既有卡面字段和有效线路的最大集数`() = runTest {
        video(10, "亮剑", year = "2005", category = "抗战", coverUrl = "cover.jpg")
        connection.createStatement().use { statement ->
            statement.execute("INSERT INTO tb_play_line VALUES (10, 10, 0), (10, 34, 0), (10, 92, 1), (99, 80, 0)")
        }
        assertEquals(
            listOf(VideoBriefDto(id = 10, title = "亮剑", year = "2005", category = "抗战", coverUrl = "cover.jpg", episodeCount = 34)),
            repository.searchVideos("亮").getOrThrow().items
        )
    }

    @Test
    fun `空白查询不读取片库`() = runTest {
        video(1, "潜伏")
        assertEquals(SearchPageDto(emptyList(), false), repository.searchVideos(" \t\n ").getOrThrow())
        assertTrue(queried.isEmpty())
    }

    private fun video(
        id: Long,
        title: String,
        time: Long = id,
        status: Int = 1,
        deleted: Int = 0,
        mod1: Int = 1,
        year: String? = null,
        category: String? = null,
        coverUrl: String? = null,
    ) {
        connection.prepareStatement("INSERT INTO tb_video VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)").use { statement ->
            statement.setLong(1, id)
            statement.setString(2, title)
            statement.setString(3, year)
            statement.setString(4, category)
            statement.setString(5, coverUrl)
            statement.setInt(6, status)
            statement.setInt(7, deleted)
            statement.setInt(8, mod1)
            statement.setLong(9, time)
            statement.executeUpdate()
        }
    }

    private fun query(pattern: String, limit: Int): List<VideoBriefRow> =
        connection.prepareStatement(SEARCH_VIDEO_BRIEF_SQL).use { statement ->
            statement.setString(1, pattern)
            statement.setInt(2, limit)
            statement.executeQuery().use { cursor ->
                buildList {
                    while (cursor.next()) {
                        add(
                            VideoBriefRow(
                                id = cursor.getLong("id"),
                                title = cursor.getString("title"),
                                year = cursor.getString("year"),
                                category = cursor.getString("category"),
                                coverUrl = cursor.getString("cover_url"),
                                episodeCount = cursor.getInt("episode_count"),
                            )
                        )
                    }
                }
            }
        }
}
