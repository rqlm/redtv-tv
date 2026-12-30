package com.redtv.tv.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.redtv.tv.R
import com.redtv.tv.ui.components.BigButton
import com.redtv.tv.ui.components.GoneHint
import com.redtv.tv.ui.components.tvGlass
import com.redtv.tv.ui.theme.reveal

/**
 * 整页状态面板：条目已清退、终态错误（断网/线路全挂/读详情失败）与起播前的加载提示。
 *
 * 三选一与原主 Composable 里的 if 链同序同条件；加载态折进来是为了让「盖住画面的整页分支」
 * 只有一处出口，调用方不必再抄一遍 `errorMessage == null` 的排除条件。
 * 下架页与错误页都整页铺不透明底：这两页都不再看这一路流了，透出定格帧就会被读成
 * "正常播放时弹提示"；加载态不铺底，用户还能看见上一帧。
 * 错误页一直保留到用户重试本集或按返回键选集。
 */
@Composable
internal fun PlayerErrorPanel(state: PlayerUiState, onRetry: () -> Unit) {
    val errorMessage = state.errorMessage
    when {
        state.videoGone -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            GoneHint(title = state.goneTitle)
        }

        errorMessage != null -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = errorMessage,
                    modifier = Modifier.reveal(errorMessage, enter = true),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    text = stringResource(R.string.player_error_retry_hint),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))
                BigButton(text = stringResource(R.string.player_retry), onClick = onRetry)
            }
        }

        state.isLoading -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.player_finding_source),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                modifier = Modifier.reveal(Unit, enter = true).tvGlass().padding(horizontal = 26.dp, vertical = 14.dp)
            )
        }
    }
}
