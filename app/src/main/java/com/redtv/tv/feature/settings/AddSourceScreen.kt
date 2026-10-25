package com.redtv.tv.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.ui.components.BigButton
import com.redtv.tv.ui.components.ScreenHeader
import kotlinx.coroutines.delay

/**
 * 影视接口的填写页。设置页里它只占一行「添加影视接口 ›」——
 * 一格的输入框和按钮摆在分组列表中间，整页的节奏就断了，而且老人会以为自己得当场打字。
 */
@Composable
fun AddSourceScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsState()
    // 进页先把焦点交给「接口名称」：从设置页进来时焦点还留在那一行，直接按确定会原地跳回去。
    // 首帧焦点可能被外层抢走，所以按 DetailScreen 的老办法重试几次，拿到才收手。
    val nameFocus = remember { FocusRequester() }
    var nameFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(12) { attempt ->
            runCatching { nameFocus.requestFocus() }
            if (nameFocused) return@LaunchedEffect
            delay(80L * (attempt + 1))
        }
    }

    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(NOTICE_AUTO_DISMISS_MS)
            viewModel.clearNotice()
        }
    }

    val notice = state.notice?.text.takeIf {
        state.notice?.section == SettingsNotice.Section.SOURCE
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 48.dp)
    ) {
        ScreenHeader(
            title = "添加影视接口",
            onBack = onBack,
            titleStyle = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        SettingHint(
            "填完按【保存接口】。新接口只保存，不会立刻采集，等下一轮播放稳定期的自动采集生效。",
            modifier = Modifier.padding(top = 16.dp)
        )
        SettingHint("想打字就按【确定】调出键盘，打完按【返回】收起；按【上/下】可以直接离开这一格。")

        TextField(
            value = state.sourceName,
            onValueChange = viewModel::onSourceNameChange,
            label = { Text("接口名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 16.dp)
                .focusRequester(nameFocus)
                .onFocusChanged { nameFocused = it.hasFocus }
                .dpadEscape()
        )
        TextField(
            value = state.sourceUrl,
            onValueChange = viewModel::onSourceUrlChange,
            label = { Text("接口地址（https:// 开头）") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 12.dp)
                .dpadEscape()
        )

        BigButton(
            text = "保存接口",
            // 保存成功就退回设置页：新接口立刻出现在列表里，老人不用再自己按返回去找北
            onClick = { viewModel.addSource(onSaved = onBack) },
            modifier = Modifier.padding(start = 24.dp, top = 20.dp)
        )

        NoticeLine(notice)
    }
}
