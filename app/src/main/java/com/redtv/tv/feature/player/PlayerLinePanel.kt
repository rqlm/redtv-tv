package com.redtv.tv.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 线路面板：自动换线的提示层。
 *
 * 播放页刻意不提供选线/选集交互——换线路、换集、重选都在详情页做（判死退回详情页那段
 * 注释有说明），所以本页面里与「线路/选集」有关的可见元素只有这一句自动换线提示。
 * 单独成区的理由是把这层浮层从主 Composable 里拿出去，后续若把线路切换做进播放页，
 * 这里就是唯一的落点。
 */
@Composable
internal fun PlayerLinePanel(notice: String?) {
    if (notice == null) return
    Box(modifier = Modifier.fillMaxSize()) {
        Text(
            text = notice,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 120.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(com.redtv.tv.ui.theme.RedtvTokens.Scrim)
                .padding(horizontal = 32.dp, vertical = 14.dp)
        )
    }
}
