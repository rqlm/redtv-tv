package com.redtv.tv.feature.player

import com.redtv.tv.core.util.NetworkMonitor
import com.redtv.tv.core.util.RedLogger

object PlayerEventLogger {
    private const val TAG = "PlayerEvent"

    fun logStart(videoId: Long, episodeIndex: Int, resumeSec: Int, lineKey: String?) {
        RedLogger.event(
            TAG,
            event = "player_start",
            videoId = videoId,
            episodeIndex = episodeIndex,
            lineKey = lineKey,
            resumeSec = resumeSec,
            online = NetworkMonitor.currentOnline()
        )
    }

    fun logRetryRequested(videoId: Long, episodeIndex: Int, resumeSec: Int, lineKey: String?) {
        RedLogger.event(
            TAG,
            event = "player_retry_requested",
            videoId = videoId,
            episodeIndex = episodeIndex,
            lineKey = lineKey,
            resumeSec = resumeSec,
            online = NetworkMonitor.currentOnline()
        )
    }

    fun logLineFail(videoId: Long, episodeIndex: Int, lineKey: String?, reason: String, resumeSec: Int) {
        RedLogger.event(
            TAG,
            event = "player_line_fail",
            videoId = videoId,
            episodeIndex = episodeIndex,
            lineKey = lineKey,
            reason = reason,
            resumeSec = resumeSec,
            online = NetworkMonitor.currentOnline()
        )
    }

    fun logLineSwitch(videoId: Long, episodeIndex: Int, fromLineKey: String?, toLineKey: String?, resumeSec: Int) {
        RedLogger.event(
            TAG,
            event = "player_line_switch",
            videoId = videoId,
            episodeIndex = episodeIndex,
            lineKey = toLineKey,
            reason = "from=$fromLineKey",
            resumeSec = resumeSec,
            online = NetworkMonitor.currentOnline(),
            extra = mapOf("fromLineKey" to fromLineKey, "toLineKey" to toLineKey)
        )
    }

    fun logAllLinesFailed(videoId: Long, episodeIndex: Int, resumeSec: Int) {
        RedLogger.event(
            TAG,
            event = "player_all_lines_failed",
            videoId = videoId,
            episodeIndex = episodeIndex,
            resumeSec = resumeSec,
            online = NetworkMonitor.currentOnline()
        )
    }

    fun logNetworkOffline(videoId: Long, episodeIndex: Int, resumeSec: Int, lineKey: String?) {
        RedLogger.event(
            TAG,
            event = "player_network_offline",
            videoId = videoId,
            episodeIndex = episodeIndex,
            lineKey = lineKey,
            resumeSec = resumeSec,
            online = false
        )
    }

    fun logResumeSaved(videoId: Long, episodeIndex: Int, lineKey: String?, resumeSec: Int) {
        RedLogger.event(
            TAG,
            event = "player_resume_saved",
            videoId = videoId,
            episodeIndex = episodeIndex,
            lineKey = lineKey,
            resumeSec = resumeSec,
            online = NetworkMonitor.currentOnline()
        )
    }

    fun logReady(videoId: Long, episodeIndex: Int, lineKey: String?, resumeSec: Int) {
        RedLogger.event(
            TAG,
            event = "player_ready",
            videoId = videoId,
            episodeIndex = episodeIndex,
            lineKey = lineKey,
            resumeSec = resumeSec,
            online = NetworkMonitor.currentOnline()
        )
    }
}
