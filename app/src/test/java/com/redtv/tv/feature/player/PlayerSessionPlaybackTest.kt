package com.redtv.tv.feature.player

import androidx.compose.ui.input.key.Key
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
    fun readyBeforeFirstFrame_doesNotRecordAnUnwatchedEpisode() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.playbackState } returns Player.STATE_READY
        every { player.currentPosition } returns 600_000L
        val vm = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(3, "line-a").apply { everReady = true }
        session.reportWatched(player, vm)
        session.reportOnExit(player, vm)
        verify(exactly = 0) { vm.reportProgress(any(), any(), any(), any(), any()) }
    }


    @Test
    fun togglePlay_pausesAndMarksUserPauseWhenPlayerIsPlaying() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.isPlaying } returns true
        val viewModel = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(initialEpisodeIndex = 1, initialLineKey = "line-a")
        val state = PlayerUiState(videoId = 10, episodeIndex = 1, streamUrl = "https://example.test/a.m3u8")
        var pokeCount = 0

        session.onMediaKey(Key.MediaPlayPause, state, player, viewModel) { pokeCount++ }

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

        session.onMediaKey(Key.MediaPlayPause, state, player, viewModel) { pokeCount++ }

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

        session.onMediaKey(Key.MediaPlayPause, state, player, viewModel) { pokeCount++ }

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
        val frames = mutableListOf<Int>()
        session.firstFrame { frames += it }
        session.firstFrame { frames += it }
        assertTrue(frames == listOf(2))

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
            firstFrame {}
        }

        session.reportOnExit(player, viewModel)

        verify(exactly = 0) { viewModel.reportProgress(any(), any(), any(), any(), any()) }
    }

    @Test
    fun dedicatedPauseTwiceAndForegroundNeverResumeUserPausedVideo() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.playbackState } returns Player.STATE_READY
        every { player.isPlaying } returnsMany listOf(true, false)
        val vm = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(2, "b")
        val state = PlayerUiState(10, 2, streamUrl = "https://fixture.test/2")
        repeat(2) { session.onMediaKey(Key.MediaPause, state, player, vm) {} }
        session.onStop(player, vm)
        session.onStart(player)
        assertTrue(session.userPaused)
        verify(exactly = 0) { player.play() }
        verify(exactly = 0) { player.playWhenReady = true }
    }

    @Test
    fun pauseDuringBufferingSurvivesStopAndStart() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.playbackState } returns Player.STATE_BUFFERING
        every { player.isPlaying } returns false
        val vm = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(2, "b")
        session.onMediaKey(Key.DirectionCenter, PlayerUiState(10, 2), player, vm) {}
        session.onStop(player, vm)
        session.onStart(player)
        verify(exactly = 0) { player.playWhenReady = true }
        assertTrue(session.userPaused)
    }

    @Test
    fun dedicatedPlayTwiceNeverPausesAndForegroundResumesActivePlayback() {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.playbackState } returns Player.STATE_READY
        every { player.isPlaying } returns true
        val vm = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(2, "b")
        repeat(2) { session.onMediaKey(Key.MediaPlay, PlayerUiState(10, 2), player, vm) {} }
        verify(exactly = 0) { player.pause() }
        session.onStop(player, vm)
        verify { player.pause() }
        session.onStart(player)
        verify { player.playWhenReady = true }
    }

    @Test
    fun backgroundSwitchRetainsPauseUntilPlayAndEndedNeverAutoResumes() {
        val player = mockk<ExoPlayer>(relaxed = true)
        val vm = mockk<PlayerViewModel>(relaxed = true)
        val session = PlayerSession(2, "a")
        val state = PlayerUiState(10, 2, lineKey = "b")
        session.onMediaKey(Key.MediaPause, state, player, vm) {}
        session.onStop(player, vm)
        session.bindStream(state, player)
        assertTrue(session.userPaused)
        session.onStart(player)
        verify(exactly = 0) { player.playWhenReady = true }
        session.onMediaKey(Key.MediaPlay, state, player, vm) {}
        assertFalse(session.userPaused)
        verify { player.play() }
        session.onStop(player, vm)
        session.bindStream(state.copy(episodeIndex = 3), player)
        every { player.playbackState } returns Player.STATE_ENDED
        session.onStart(player)
        verify(exactly = 0) { player.playWhenReady = true }
    }

    @Test
    fun pauseKeyOnErrorCannotLaunchRetry() {
        val player = mockk<ExoPlayer>(relaxed = true)
        val vm = mockk<PlayerViewModel>(relaxed = true)
        PlayerSession(2, "b").onMediaKey(
            Key.MediaPause, PlayerUiState(10, 2, errorMessage = "离线"), player, vm
        ) {}
        verify(exactly = 0) { vm.play(any(), any()) }
    }
}
