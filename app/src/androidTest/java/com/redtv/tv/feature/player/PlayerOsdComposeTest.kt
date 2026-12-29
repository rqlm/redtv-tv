package com.redtv.tv.feature.player

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [PlayerOsd] 分区的渲染回归：控制层显隐、中部分支优先级、进度口径与集数口径。
 *
 * 全部用构造出来的 [PlayerUiState] 与显式入参驱动，不碰 ViewModel、不碰 ExoPlayer，也不使用 mockk：
 * 本机 emulator-5554 不支持设备端 mockk 的 JVMTI agent（见 HomeScreenComposeTest 的注释），
 * 纯 Composable 让这些用例不依赖任何运行环境。
 */
@RunWith(AndroidJUnit4::class)
class PlayerOsdComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val keyHintCenter = "确定　暂停 / 播放"
    private val keyHintSeek = "左 / 右　快退 / 快进 15 秒"
    private val keyHintEpisode = "上 / 下　换集"

    private fun state(
        episodes: List<EpisodeDto> = emptyList(),
        lines: List<LineDto> = emptyList(),
        episodeIndex: Int = 3
    ) = PlayerUiState(
        videoId = 1L,
        episodeIndex = episodeIndex,
        title = "测试片",
        streamUrl = "https://example.com/a.m3u8",
        episodes = episodes,
        lines = lines
    )

    private fun setOsd(
        state: PlayerUiState = state(),
        osdShown: Boolean = true,
        buffering: Boolean = false,
        seriesEnded: Boolean = false,
        userPaused: Boolean = false,
        playing: Boolean = true,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        pendingSeekMs: Long? = null,
        flashText: String = ""
    ) {
        composeRule.setContent {
            PlayerOsd(
                state = state,
                osdShown = osdShown,
                buffering = buffering,
                seriesEnded = seriesEnded,
                userPaused = userPaused,
                playing = playing,
                positionMs = positionMs,
                durationMs = durationMs,
                pendingSeekMs = pendingSeekMs,
                flashText = flashText
            )
        }
    }

    @Test
    fun lineNoticeAndSeekFeedbackDoNotOverlapWhenControlsAreHidden() {
        val line = "正在切换到线路2"
        setOsd(state = state().copy(notice = line), osdShown = false, flashText = "快进 15 秒")
        fun bounds(text: String) = composeRule.onNodeWithText(text)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertFalse(bounds(line).overlaps(bounds("快进 15 秒")))
    }

    @Test
    fun longMovieTitleLeavesRoomForEpisodeLabel() {
        val title = "很长的影片标题".repeat(16)
        setOsd(state = state().copy(title = title))
        val movie = composeRule.onNodeWithText(title).assertIsDisplayed().fetchSemanticsNode()
        val label = composeRule.onNodeWithText("第3集 · 共0集").assertIsDisplayed().fetchSemanticsNode()
        org.junit.Assert.assertTrue(movie.boundsInRoot.right < label.boundsInRoot.left)
    }

    /** OSD 可见：片名、集数、进度时间与按键说明都要在位 */
    @Test
    fun playerOsd_showsTitleEpisodeAndProgressWhenVisible() {
        setOsd(positionMs = 125_000L, durationMs = 600_000L)

        composeRule.onNodeWithText("测试片").assertIsDisplayed()
        composeRule.onNodeWithText("第3集 · 共0集").assertIsDisplayed()
        composeRule.onNodeWithText("02:05").assertIsDisplayed()
        composeRule.onNodeWithText("10:00").assertIsDisplayed()
        composeRule.onNodeWithText(keyHintCenter).assertIsDisplayed()
        composeRule.onNodeWithText(keyHintSeek).assertIsDisplayed()
        composeRule.onNodeWithText(keyHintEpisode).assertIsDisplayed()
    }

    /** 控制层收起后顶部与底部整片都不画，只剩气泡（另有一条专门守气泡） */
    @Test
    fun playerOsd_hidesTitleAndKeyHintWhenControlsHidden() {
        setOsd(osdShown = false, positionMs = 125_000L, durationMs = 600_000L)

        composeRule.onNodeWithText("测试片").assertDoesNotExist()
        composeRule.onNodeWithText(keyHintCenter).assertDoesNotExist()
        composeRule.onNodeWithText(keyHintSeek).assertDoesNotExist()
        composeRule.onNodeWithText(keyHintEpisode).assertDoesNotExist()
        composeRule.onNodeWithText("02:05").assertDoesNotExist()
    }

    /**
     * OSD 收起后按键说明必须消失，但快进气泡仍要看得见：
     * 气泡是"按下去就有反馈"的唯一线索，不能被控制层的显隐一起带走。
     */
    @Test
    fun playerOsd_keepsFlashBubbleAfterControlsHidden() {
        setOsd(osdShown = false, flashText = "快进 15 秒")

        composeRule.onNodeWithText("快进 15 秒").assertIsDisplayed()
        composeRule.onAllNodesWithText(keyHintCenter).assertCountEquals(0)
        composeRule.onAllNodesWithText(keyHintSeek).assertCountEquals(0)
        composeRule.onAllNodesWithText(keyHintEpisode).assertCountEquals(0)
    }

    /**
     * 中部分支优先级：缓冲 > 本剧看完 > 已暂停。
     * 缓冲时用户明明是"等"，不能被画成"已暂停"；看完时同理。
     */
    @Test
    fun playerOsd_bufferingWinsOverSeriesEndedAndPaused() {
        setOsd(buffering = true, seriesEnded = true, userPaused = true, playing = false)

        composeRule.onNodeWithText("加载中…").assertIsDisplayed()
        composeRule.onNodeWithText("本剧已看完").assertDoesNotExist()
        composeRule.onNodeWithText("已暂停").assertDoesNotExist()
    }

    @Test
    fun playerOsd_seriesEndedWinsOverPaused() {
        setOsd(seriesEnded = true, userPaused = true, playing = false)

        composeRule.onNodeWithText("本剧已看完").assertIsDisplayed()
        composeRule.onNodeWithText("已暂停").assertDoesNotExist()
    }

    /** 只有"用户主动暂停且确实没在播"才提示已暂停：缓冲/起播中的停顿不归它管 */
    @Test
    fun playerOsd_pausedShownOnlyWhenUserPausedAndNotPlaying() {
        setOsd(userPaused = true, playing = false)
        composeRule.onNodeWithText("已暂停").assertIsDisplayed()
    }

    @Test
    fun playerOsd_pausedHiddenWhileStillPlaying() {
        setOsd(userPaused = true, playing = true)
        composeRule.onNodeWithText("已暂停").assertDoesNotExist()
    }

    /** 连按期间进度条要指向待落地落点，不能还显示播放器当前位置 */
    @Test
    fun playerOsd_pendingSeekOverridesPositionInProgressTime() {
        setOsd(positionMs = 10_000L, durationMs = 600_000L, pendingSeekMs = 125_000L)

        composeRule.onNodeWithText("02:05").assertIsDisplayed()
        composeRule.onNodeWithText("00:10").assertDoesNotExist()
    }

    /** 超过一小时要带小时位：老人看"62:05"会以为是分的读法 */
    @Test
    fun playerOsd_formatsDurationOverOneHourWithHourField() {
        setOsd(positionMs = 3_725_000L, durationMs = 7_200_000L)

        composeRule.onNodeWithText("1:02:05").assertIsDisplayed()
        composeRule.onNodeWithText("2:00:00").assertIsDisplayed()
    }

    /**
     * 跨线口径：首页徽章按全剧最全线路计集数，播放页只能按当前线路计。
     * 两个数不等时必须把两个口径都写出来，否则会被读成"集数丢了"。
     */
    @Test
    fun playerOsd_episodeLabelSpellsOutLineAndTotalWhenTheyDiffer() {
        val episodes = List(5) { EpisodeDto(episodeIndex = it) }
        val lines = listOf(LineDto(lineKey = "a", episodes = List(10) { EpisodeDto(episodeIndex = it) }))
        setOsd(state = state(episodes = episodes, lines = lines, episodeIndex = 1))

        composeRule.onNodeWithText("第1集 · 共10集 · 本线5集").assertIsDisplayed()
    }

    /** 两个口径相同时不啰嗦，只报一个总数 */
    @Test
    fun playerOsd_episodeLabelKeepsShortFormWhenCountsMatch() {
        val episodes = List(8) { EpisodeDto(episodeIndex = it) }
        setOsd(state = state(episodes = episodes, lines = listOf(LineDto(episodes = episodes)), episodeIndex = 2))

        composeRule.onNodeWithText("第2集 · 共8集").assertIsDisplayed()
    }
}
