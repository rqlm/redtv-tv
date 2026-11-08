package com.redtv.tv.feature.player

import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 线路退避策略单测：失败线路的指数冷却窗口、候选池过滤、手动重试/切集清零、全部判死。
 */
class PlayerLinePolicyTest {
    private val baselineTime = 1_000_000L

    private fun line(lineKey: String, episodeIndices: List<Int> = listOf(1)) =
        LineDto(
            lineKey = lineKey,
            episodes = episodeIndices.map { EpisodeDto(episodeIndex = it) }
        )

    @Test
    fun `recordFailure on null key returns false and keeps no state`() {
        val policy = PlayerLinePolicy()
        assertFalse(policy.recordFailure(null, baselineTime))
        assertTrue(policy.currentFailedLines().isEmpty())
    }

    @Test
    fun `recordFailure marks line failed and sets cooldown window`() {
        val policy = PlayerLinePolicy(lineFailBackoffBaseMs = 30_000L)
        policy.recordFailure("1#", baselineTime)
        assertTrue(policy.currentFailedLines().contains("1#"))
        assertTrue(policy.isLineInCooldown("1#", baselineTime + 29_999))
        assertFalse(policy.isLineInCooldown("1#", baselineTime + 30_000))
    }

    @Test
    fun `getNextAvailableLine skips failed and in-cooldown lines`() {
        val policy = PlayerLinePolicy(lineFailBackoffBaseMs = 30_000L)
        val lines = listOf(line("1#"), line("2#"), line("3#"))
        policy.recordFailure("1#", baselineTime)
        assertEquals("2#", policy.getNextAvailableLine(lines, 1, baselineTime)?.lineKey)
    }

    @Test
    fun `getNextAvailableLine picks first line whose episodes include the target index`() {
        val policy = PlayerLinePolicy()
        val lines = listOf(line("1#", listOf(5)), line("2#", listOf(5, 7)))
        assertEquals("2#", policy.getNextAvailableLine(lines, 7, baselineTime)?.lineKey)
    }

    @Test
    fun `getNextAvailableLine returns null when all matching lines are dead or in cooldown`() {
        val policy = PlayerLinePolicy(lineFailBackoffBaseMs = 30_000L)
        val lines = listOf(line("1#"), line("2#"))
        policy.recordFailure("1#", baselineTime)
        policy.recordFailure("2#", baselineTime)
        assertNull(policy.getNextAvailableLine(lines, 1, baselineTime + 1_000))
    }

    @Test
    fun `cooldown expiry releases a line back to the candidate pool`() {
        val policy = PlayerLinePolicy(lineFailBackoffBaseMs = 30_000L)
        val lines = listOf(line("1#"))
        policy.recordFailure("1#", baselineTime)
        assertNull(policy.getNextAvailableLine(lines, 1, baselineTime + 29_999))
        assertEquals("1#", policy.getNextAvailableLine(lines, 1, baselineTime + 30_001)?.lineKey)
    }

    @Test
    fun `resetForManualRetry clears failed and cooldown state`() {
        val policy = PlayerLinePolicy(lineFailBackoffBaseMs = 30_000L)
        val lines = listOf(line("1#"))
        policy.recordFailure("1#", baselineTime)
        assertNull(policy.getNextAvailableLine(lines, 1, baselineTime + 1_000))
        policy.resetForManualRetry()
        assertTrue(policy.currentFailedLines().isEmpty())
        assertEquals("1#", policy.getNextAvailableLine(lines, 1, baselineTime + 1_000)?.lineKey)
    }

    @Test
    fun `resetForEpisodeChange clears failed and cooldown state`() {
        val policy = PlayerLinePolicy(lineFailBackoffBaseMs = 30_000L)
        val lines = listOf(line("1#"))
        policy.recordFailure("1#", baselineTime)
        policy.resetForEpisodeChange()
        assertTrue(policy.currentFailedLines().isEmpty())
        assertEquals("1#", policy.getNextAvailableLine(lines, 1, baselineTime + 1)?.lineKey)
    }

    @Test
    fun `shouldStopAllRetry only true when failed count reaches total`() {
        val policy = PlayerLinePolicy()
        assertFalse(policy.shouldStopAllRetry(2))
        policy.recordFailure("1#", baselineTime)
        assertFalse(policy.shouldStopAllRetry(2))
        policy.recordFailure("2#", baselineTime)
        assertTrue(policy.shouldStopAllRetry(2))
    }

    @Test
    fun `backoff grows exponentially and caps at max`() {
        val policy = PlayerLinePolicy(lineFailBackoffBaseMs = 30_000L, lineFailBackoffMaxMs = 300_000L)
        // 5 次失败：1->30s 2->60s 3->120s 4->240s 5->480s 封顶 300s
        for (i in 1..5) policy.recordFailure("1#", baselineTime)
        assertTrue(policy.isLineInCooldown("1#", baselineTime + 300_000 - 1))
        assertFalse(policy.isLineInCooldown("1#", baselineTime + 300_000))
    }
}
