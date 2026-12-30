package com.redtv.tv.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.redtv.tv.R
import com.redtv.tv.ui.components.ErrorHint
import com.redtv.tv.ui.components.tvGlass
import com.redtv.tv.ui.theme.LoadingIndicator
import com.redtv.tv.ui.theme.MotionOverlay
import com.redtv.tv.ui.theme.RedtvTokens
import com.redtv.tv.ui.theme.reveal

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
        error != null -> ErrorHint(message = error, onRetry = onRetry)
    }
}

/** 浮动提示不接收焦点。金色保留给遥控器落点。 */
@Composable
internal fun NoticeBanner(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = RedtvTokens.Ivory,
        modifier = modifier.fillMaxWidth().reveal(text).tvGlass(RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp, vertical = 12.dp)
    )
}

/** 首次启动采集中：整页居中，含进度指示与上下文文案（断网时提示连网后自动继续） */
@Composable
private fun HomeInitializingView(isOnline: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize()
    ) {
        LoadingIndicator(color = MaterialTheme.colorScheme.primary)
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
        LoadingIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * 浮动提示条覆盖层：贴顶居中，不随列表滚动。
 * 片库重建（常驻）与下架（一次性）两条叠在同一列，谁在都不会让另一条挪位。
 */
@Composable
internal fun HomeNotice(state: HomeNoticeState, modifier: Modifier) {
    Column(modifier = modifier) {
        MotionOverlay(state.libraryRecovery, direction = -1) { text ->
            NoticeBanner(
                text = text,
                modifier = Modifier.padding(start = RedtvTokens.PageHorizontal, end = RedtvTokens.PageHorizontal, top = 12.dp, bottom = 0.dp)
            )
        }
        MotionOverlay(state.notice, direction = -1) { text ->
            NoticeBanner(
                text = text,
                modifier = Modifier
                    .padding(start = RedtvTokens.PageHorizontal, end = RedtvTokens.PageHorizontal, top = 12.dp, bottom = 12.dp)
            )
        }
    }
}
