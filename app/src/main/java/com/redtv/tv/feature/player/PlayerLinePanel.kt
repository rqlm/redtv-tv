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
import com.redtv.tv.ui.theme.RedtvTokens

/** 换线和快进共用一个浮层，同时发生时并排展示，保持各自的消失时机。 */
@Composable
internal fun PlayerLinePanel(notice: String?, flash: String = "", modifier: Modifier = Modifier) {
    if (notice == null && flash.isEmpty()) return
    Row(
        modifier = modifier.tvGlass().padding(horizontal = 26.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val style = MaterialTheme.typography.titleMedium
        if (flash.isNotEmpty()) Text(flash, style = style, color = RedtvTokens.Ivory)
        if (notice != null) Text(notice, style = style, color = RedtvTokens.Ivory)
    }
}
