package com.redtv.tv.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.redtv.tv.R
import com.redtv.tv.ui.components.ErrorHint
import com.redtv.tv.ui.theme.RedtvTokens

/**
 * 公告分区：贴顶居中的浮动提示条，不随列表滚动。
 * 具体叠放规则仍由 [HomeNoticeOverlay] 负责（片库重建常驻 + 下架一次性）。
 */
@Composable
internal fun HomeNotice(state: HomeNoticeState, modifier: Modifier) {
    HomeNoticeOverlay(state, modifier)
}

/** 空态分区：初始化中 / 加载中 / 加载失败三选一，与改造前的 when 分支同序同条件 */
@Composable
internal fun HomeEmptyState(
    loadingState: HomeLoadingState,
    isOnline: Boolean,
    onRetry: () -> Unit
) {
    val error = loadingState.errorMessage
    when {
        loadingState.isInitializing -> HomeInitializingView(isOnline)
        loadingState.isLoading -> HomeLoadingView()
        error != null -> HomeErrorView(message = error, onRetry = onRetry)
    }
}

/** 顶部提示条：断网与下架共用一套视觉语言——只告知，不拦路。暖琥珀色只表示「需要注意」 */
@Composable
internal fun NoticeBanner(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = RedtvTokens.Raised,
        border = BorderStroke(1.dp, RedtvTokens.Gold.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(RedtvTokens.Gold)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/** 首次启动采集中：整页居中，含进度指示与上下文文案（断网时提示连网后自动继续） */
@Composable
private fun HomeInitializingView(isOnline: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize()
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Text(
            text = stringResource(R.string.home_initializing),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(top = 16.dp)
        )
        Text(
            text = stringResource(
                if (isOnline) R.string.home_initializing_online else R.string.home_initializing_offline
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** 加载中：仅一个居中进度指示器 */
@Composable
private fun HomeLoadingView() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

/** 加载失败：错误文案 + 重试按钮 */
@Composable
private fun HomeErrorView(message: String, onRetry: () -> Unit) {
    ErrorHint(message = message, onRetry = onRetry)
}

/**
 * 浮动提示条覆盖层：贴顶居中，不随列表滚动。
 * 片库重建（常驻）与下架（一次性）两条叠在同一列，谁在都不会让另一条挪位。
 */
@Composable
private fun HomeNoticeOverlay(state: HomeNoticeState, modifier: Modifier) {
    Column(modifier = modifier) {
        state.libraryRecovery?.let { text ->
            NoticeBanner(
                text = text,
                modifier = Modifier.padding(start = RedtvTokens.PageHorizontal, end = RedtvTokens.PageHorizontal, top = 12.dp, bottom = 0.dp)
            )
        }
        state.notice?.let { text ->
            NoticeBanner(
                text = text,
                modifier = Modifier
                    .padding(start = RedtvTokens.PageHorizontal, end = RedtvTokens.PageHorizontal, top = 12.dp, bottom = 12.dp)
            )
        }
    }
}
