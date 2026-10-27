package com.redtv.tv.trainer

import java.sql.Connection

/**
 * 单测用的最小三表库：只建本轮 SQL 真会碰到的列。
 * 真 schema 还有一堆列，但我们的 UPDATE/SELECT 只写这些列名——列名漂了这里就会炸。
 */
internal object SqliteFixture {

    fun create(conn: Connection) {
        conn.createStatement().use {
            it.executeUpdate(
                "CREATE TABLE tb_video (id INTEGER PRIMARY KEY, title TEXT, year TEXT, category TEXT," +
                    " type_name TEXT, description TEXT, create_time INTEGER, source_site_id INTEGER," +
                    " deleted INTEGER, status INTEGER, update_time INTEGER)"
            )
            it.executeUpdate(
                "CREATE TABLE tb_play_line (id INTEGER PRIMARY KEY AUTOINCREMENT, video_id INTEGER," +
                    " line_name TEXT, episode_index INTEGER, update_time INTEGER, deleted INTEGER)"
            )
            it.executeUpdate(
                "CREATE TABLE tb_watch_progress (video_id INTEGER, episode_index INTEGER," +
                    " position_sec INTEGER, update_time INTEGER)"
            )
            it.executeUpdate("CREATE TABLE tb_source_site (id INTEGER PRIMARY KEY, name TEXT)")
        }
    }

    fun insertVideo(
        conn: Connection, id: Long, title: String, year: String?, deleted: Int = 0,
        status: Int = 1, description: String = "一条简介", createTime: Long = 100L
    ) {
        conn.prepareStatement(
            "INSERT INTO tb_video (id, title, year, category, type_name, description, create_time," +
                " source_site_id, deleted, status, update_time) VALUES (?,?,?,?,?,?,?,?,?,?,?)"
        ).use { ps ->
            ps.setLong(1, id); ps.setString(2, title); ps.setString(3, year)
            ps.setString(4, "电视剧"); ps.setString(5, "国产剧"); ps.setString(6, description)
            ps.setLong(7, createTime); ps.setLong(8, 1L)
            ps.setInt(9, deleted); ps.setInt(10, status); ps.setLong(11, createTime)
            ps.executeUpdate()
        }
    }

    fun insertSite(conn: Connection, id: Long, name: String) {
        conn.prepareStatement("INSERT INTO tb_source_site (id, name) VALUES (?,?)").use {
            it.setLong(1, id); it.setString(2, name); it.executeUpdate()
        }
    }

    fun insertLine(conn: Connection, videoId: Long, lineName: String, episodeIndex: Int, deleted: Int = 0) {
        conn.prepareStatement(
            "INSERT INTO tb_play_line (video_id, line_name, episode_index, deleted) VALUES (?,?,?,?)"
        ).use {
            it.setLong(1, videoId); it.setString(2, lineName); it.setInt(3, episodeIndex)
            it.setInt(4, deleted); it.executeUpdate()
        }
    }

    fun insertProgress(conn: Connection, videoId: Long) {
        conn.prepareStatement(
            "INSERT INTO tb_watch_progress (video_id, episode_index, position_sec, update_time) VALUES (?,?,?,?)"
        ).use {
            it.setLong(1, videoId); it.setInt(2, 1); it.setInt(3, 10); it.setLong(4, 1L); it.executeUpdate()
        }
    }
}
