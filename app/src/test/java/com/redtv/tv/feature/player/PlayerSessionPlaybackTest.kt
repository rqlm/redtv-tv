package com.redtv.tv.feature.player

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playback control and exit-progress contracts at the PlayerSession/Media3 boundary. */
class PlayerSessionPlaybackTest {

    @Test
    fun togglePlay_pausesAndMarksUserPauseWhenPlayerIsPlaying() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.isPlaying } returns true
        val viewModel = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(initialEpisodeIndex = 1, initialLineKey = "line-a")
        val state = PlayerUiState(videoId = 10, episodeIndex = 1, streamUrl = "https://example.test/a.m3u8")
        var pokeCount = 0

        session.togglePlay(state, player, viewModel) { pokeCount++ }

        verify(exactly = 1) { player.pause() }
        verify(exactly = 0) { player.play() }
        assertTrue(session.userPaused)
        assertTrue(session.playing)
        assertTrue(pokeCount == 1)
    }

    @Test
    fun togglePlay_resumesAndClearsUserPauseWhenPlayerIsNotPlaying() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.isPlaying } returns false
        val viewModel = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(initialEpisodeIndex = 1, initialLineKey = "line-a").apply {
            userPaused = true
        }
        val state = PlayerUiState(videoId = 10, episodeIndex = 1, streamUrl = "https://example.test/a.m3u8")
        var pokeCount = 0

        session.togglePlay(state, player, viewModel) { pokeCount++ }

        verify(exactly = 1) { player.play() }
        verify(exactly = 0) { player.pause() }
        assertFalse(session.userPaused)
        assertTrue(pokeCount == 1)
    }

    @Test
    fun togglePlay_retriesCurrentEpisodeFromSavedPositionWhenPlaybackHasFailed() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.isPlaying } returns false
        val viewModel = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(initialEpisodeIndex = 1, initialLineKey = "line-a")
        val state = PlayerUiState(
            videoId = 10,
            episodeIndex = 3,
            resumeSec = 92,
            errorMessage = "线路无法播放"
        )
        var pokeCount = 0

        session.togglePlay(state, player, viewModel) { pokeCount++ }

        verify(exactly = 1) { viewModel.play(3, 92) }
        verify(exactly = 0) { player.play() }
        verify(exactly = 0) { player.pause() }
        assertTrue(pokeCount == 1)
    }

    @Test
    fun reportOnExit_persistsActiveStreamProgressEvenWhileBufferingAfterReady() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.playbackState } returns Player.STATE_BUFFERING
        every { player.currentPosition } returns 53_900L
        every { player.duration } returns 150_000L
        val viewModel = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(initialEpisodeIndex = 1, initialLineKey = "initial-line").apply {
            everReady = true
            activeEpisodeIndex = 2
            activeLineKey = "active-line"
        }

        session.reportOnExit(player, viewModel)

        verify(exactly = 1) {
            viewModel.reportProgress(53, 150, any(), episodeIndex = 2, lineKey = "active-line")
        }
    }

    @Test
    fun reportOnExit_doesNotPersistBeforeAnyStreamWasReady() {
        val player = mockk<ExoPlayer>(relaxed = true)
        val viewModel = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(initialEpisodeIndex = 1, initialLineKey = "line-a")

        session.reportOnExit(player, viewModel)

        verify(exactly = 0) { viewModel.reportProgress(any(), any(), any(), any(), any()) }
    }

    @Test
    fun reportOnExit_doesNotDuplicateProgressAfterPlaybackEnded() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.playbackState } returns Player.STATE_ENDED
        val viewModel = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(initialEpisodeIndex = 1, initialLineKey = "line-a").apply {
            everReady = true
        }

        session.reportOnExit(player, viewModel)

        verify(exactly = 0) { viewModel.reportProgress(any(), any(), any(), any(), any()) }
    }
}
