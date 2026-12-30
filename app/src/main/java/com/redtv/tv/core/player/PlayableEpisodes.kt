package com.redtv.tv.core.player

import com.redtv.tv.core.common.EpisodeNaming
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto

/** 详情选集与播放共用。选中线路的集名优先，序号相同只显示一格。 */
internal fun List<LineDto>.playableEpisodes(selected: Int): List<EpisodeDto> =
    (getOrNull(selected)?.episodes.orEmpty() + flatMap { it.episodes })
        .distinctBy { it.episodeIndex }
        .sortedBy { it.episodeIndex }

private val explicitNumber = Regex("""^(?:第\s*(\d+)\s*集|(?:EP\s*)?(\d+)(?:\s*集)?$)""", RegexOption.IGNORE_CASE)

/** 普通线路按行号入库。集名明确标了另一个集号时，行号不能作为连播依据。 */
private fun EpisodeDto.span(): IntRange {
    EpisodeNaming.rangeOf(episodeName)?.let { return it }
    val match = explicitNumber.find(episodeName.orEmpty().trim())
    val number = match?.let { it.groupValues[1].ifEmpty { it.groupValues[2] }.toIntOrNull() } ?: episodeIndex
    return number..number
}

/** 一条视频可能覆盖多集，互补线路的范围也可能重叠。按区间合并，避免逐集展开。 */
internal fun EpisodeDto.coverage(): IntRange =
    EpisodeNaming.rangeOf(episodeName)?.takeIf { it.first > 0 && it.first <= it.last && it.last == episodeIndex }
        ?: (episodeIndex..episodeIndex)

internal fun List<EpisodeDto>.coveredCount(): Int {
    var count = 0
    var end = 0
    for (range in map { it.coverage() }.sortedBy { it.first }) {
        if (range.last <= end) continue
        count += range.last - maxOf(end, range.first - 1)
        end = range.last
    }
    return count
}

internal sealed interface EpisodeStep {
    data class Target(val index: Int, val line: LineDto) : EpisodeStep
    object Edge : EpisodeStep
    object Gap : EpisodeStep
    object Conflict : EpisodeStep
}

/** 只自动接连续且无歧义的两段。不能先去重再判断重复编号或跨线范围冲突。 */
internal fun List<LineDto>.adjacentEpisode(current: Int, lineKey: String?, forward: Boolean): EpisodeStep {
    val selected = indexOfFirst { it.lineKey == lineKey }
    val episodes = playableEpisodes(selected)
    val index = episodes.indexOfFirst { it.episodeIndex == current }
    if (index < 0 || selected < 0 || this[selected].episodes.none { it.episodeIndex == current }) {
        return EpisodeStep.Conflict
    }
    // 完结时需要核对整份目录。一次扫描标记冲突，避免每一集都重扫全部线路。
    val ranges = mutableMapOf<Int, IntRange>()
    val conflicts = mutableSetOf<Int>()
    for (line in this) {
        val seen = mutableSetOf<Int>()
        for (row in line.episodes) {
            val id = row.episodeIndex
            val span = row.span()
            val previous = ranges.put(id, span)
            if (!seen.add(id) || span.first <= 0 || span.isEmpty() || span.last != id ||
                (previous != null && previous != span)
            ) conflicts.add(id)
        }
    }
    val here = episodes[index]
    if (current in conflicts) return EpisodeStep.Conflict
    val target = episodes.getOrNull(index + if (forward) 1 else -1)
    if (target == null) {
        if (!forward) return if (ranges.getValue(current).first == 1) EpisodeStep.Edge else EpisodeStep.Gap
        // 有缺口的目录无法证明全剧完整，不能补报 100%。
        if (conflicts.isNotEmpty()) return EpisodeStep.Conflict
        var end = 0
        for (row in episodes) {
            if (ranges.getValue(row.episodeIndex).first != end + 1) return EpisodeStep.Gap
            end = row.episodeIndex
        }
        return EpisodeStep.Edge
    }
    if (target.episodeIndex in conflicts) return EpisodeStep.Conflict
    val before = if (forward) here else target
    val after = if (forward) target else here
    if (before.episodeIndex + 1 != ranges.getValue(after.episodeIndex).first) return EpisodeStep.Gap
    fun LineDto.containsTarget() = this.episodes.any { it.episodeIndex == target.episodeIndex }
    val destination = this[selected].takeIf { it.containsTarget() } ?: first { it.containsTarget() }
    return EpisodeStep.Target(target.episodeIndex, destination)
}