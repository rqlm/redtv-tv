package com.redtv.tv.core.data

import android.content.Context

data class SearchPageDto(val items: List<VideoBriefDto>, val hasMore: Boolean)

internal class SearchRepository(context: Context) : RepositorySupport(context) {
    suspend fun searchVideos(query: String): Result<SearchPageDto> {
        val title = query.trim()
        if (title.isEmpty()) return Result.success(SearchPageDto(emptyList(), false))

        return ioResult("searchVideos") {
            val rows = db.videoDao().searchBrief(literalTitlePattern(title), PAGE_SIZE + 1)
            SearchPageDto(
                items = rows.take(PAGE_SIZE).map { row ->
                    VideoBriefDto(
                        id = row.id,
                        title = row.title,
                        year = row.year,
                        category = row.category,
                        coverUrl = row.coverUrl,
                        episodeCount = row.episodeCount,
                    )
                },
                hasMore = rows.size > PAGE_SIZE,
            )
        }
    }

    private fun literalTitlePattern(title: String): String = buildString {
        append('%')
        for (char in title) {
            if (char == '\\' || char == '%' || char == '_') append('\\')
            append(char)
        }
        append('%')
    }

    private companion object {
        const val PAGE_SIZE = 120
    }
}
