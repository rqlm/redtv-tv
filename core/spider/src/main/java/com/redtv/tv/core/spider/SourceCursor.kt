package com.redtv.tv.core.spider

import com.redtv.tv.core.data.local.SourceCursorEntity

/**
 * 水位线与它的库表行之间的换算。单独一层是因为 `deep_done` 在库里是 INTEGER 0/1
 * （项目没给 Room 配 TypeConverter），写反了就会让一个从没铺过底的分类被当成"已经铺完"、从此只做增量。
 */
internal fun SourceCursorEntity.toWatermark(): Watermark =
    Watermark(
        siteId = siteId,
        typeId = typeId,
        categoryName = categoryName,
        newestSeenMs = newestMs,
        deepDone = deepDone != 0
    )

/**
 * 落库用的行。调用方只在"这一类确实铺到底"时写，并且要把 `deepDone` 置真——
 * [Watermark] 里那个字段读自上一轮，本轮刚铺完底时它还是 false。
 */
internal fun Watermark.toCursorEntity(): SourceCursorEntity = SourceCursorEntity(
    siteId = siteId,
    typeId = typeId,
    categoryName = categoryName,
    newestMs = newestSeenMs,
    deepDone = if (deepDone) 1 else 0
)
