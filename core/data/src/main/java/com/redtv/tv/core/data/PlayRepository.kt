package com.redtv.tv.core.data

/**
 * 播放请求（P2-1 拆分）：直连上游、无 token，从线路表选一条播放地址。
 * 返回 [LocalRepository.PlayUrlInfo]，保持对外类型不变。
 */
internal class PlayRepository(context: android.content.Context) : RepositorySupport(context) {

    suspend fun requestPlay(videoId: Long, episodeIndex: Int, lineKey: String?): Result<LocalRepository.PlayUrlInfo> =
        ioResult("requestPlay") {
            val candidates = if (lineKey != null) {
                // 指定线路：按 key 整体比对，NULL 线路名也能命中
                db.playLineDao().getByEpisode(videoId, episodeIndex)
                    .filter { LineKey.matches(lineKey, it.sourceSiteId, it.lineName) }
            } else {
                db.playLineDao().getCandidates(videoId, episodeIndex)
            }

            if (candidates.isEmpty()) throw NoSuchElementException("无可用线路: video=$videoId ep=$episodeIndex")

            val selected = candidates.first()
            LocalRepository.PlayUrlInfo(
                playUrl = selected.playUrl,
                episodeIndex = selected.episodeIndex,
                episodeName = selected.episodeName,
                lineKey = LineKey.format(selected.sourceSiteId, selected.lineName)
            )
        }
}