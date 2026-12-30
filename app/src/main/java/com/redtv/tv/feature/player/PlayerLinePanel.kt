package com.redtv.tv.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.redtv.tv.ui.components.tvGlass
import com.redtv.tv.ui.theme.MotionOverlay
import com.redtv.tv.ui.theme.RedtvTokens
import com.redtv.tv.ui.theme.reveal

/** 换线和快进共用一个浮层，同时发生时并排展示，保持各自的消失时机。 */
@Composable
internal fun PlayerLinePanel(notice: String?, flash: String = "", modifier: Modifier = Modifier) {
    val content = if (notice == null && flash.isEmpty()) null else notice to flash
    MotionOverlay(content, modifier, -1) { (line, action) ->
        Row(
            modifier = Modifier.tvGlass().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val style = MaterialTheme.typography.titleMedium
            if (action.isNotEmpty()) Text(action, Modifier.reveal(action), style = style, color = RedtvTokens.Ivory)
            if (line != null) Text(line, Modifier.reveal(line), style = style, color = RedtvTokens.Ivory)
        }
    }
}
