package com.redtv.tv.feature.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置这一脉的反馈文案与首页提示条同一节奏：老人不该为了关掉一条反馈去按遥控器。
 */
const val NOTICE_AUTO_DISMISS_MS = 10_000L

/**
 * 设置页的分组列表语言（照微信的版式，不照它的配色）：
 * 小节灰字标题 → 一块圆角面板装同类项 → 行内"左标题 / 右数值 / 最右箭头" → 行间缩进分隔线。
 *
 * 面板底色取主题 surface（比页面背景亮一档），等价于微信"白卡片压在灰底上"，
 * 但不引入第二套配色——首页、详情页、播放器仍是深色，设置页不该突然变亮。
 */
private val GroupShape = RoundedCornerShape(16.dp)
private const val RowVerticalPadding = 18
private const val RowHorizontalPadding = 20
private const val DividerInset = 20

/** 分组上方的小节标题：弱色小字，不与行抢视觉重心 */
@Composable
fun SettingHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 32.dp, top = 28.dp, bottom = 10.dp)
    )
}

/** 分组面板。focusable=true 时整块是一个焦点落点（给没有可点行的说明块用） */
@Composable
fun SettingGroup(
    modifier: Modifier = Modifier,
    focusable: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var groupModifier = modifier
        .fillMaxWidth()
        .padding(horizontal = 32.dp, vertical = 6.dp)
        .background(MaterialTheme.colorScheme.surface, GroupShape)
    if (focusable) {
        // onFocusChanged 必须挂在 focusable 之前：挂后面焦点进得去却画不出自己的框
        groupModifier = groupModifier
            .onFocusChanged { focused = it.hasFocus }
            .focusable()
    }
    Column(
        // 未聚焦时不能写成 border(0.dp, ...)：Android 画笔的 0 宽度是"发丝线"，
        // 每一块面板都会描出一圈金边，分组看着像在抢焦点。
        modifier = if (focused) {
            groupModifier.border(3.dp, MaterialTheme.colorScheme.secondary, GroupShape)
        } else {
            groupModifier
        }
    ) {
        content()
    }
}

/**
 * 一行。onClick=null 时是纯展示行（不可聚焦、无箭头），比如"关于"里的名称与版本；
 * 给了 onClick 才成为焦点落点。长列表里的展示行别用这一种，用 SettingTextRow。
 */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    showChevron: Boolean = false,
    valueIsAccent: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    // 项2：聚焦底色从瞬时跳变改为 220ms 淡入淡出（animateFloatAsState 驱动 alpha，避开本模块未直连的
    // animateColorAsState）；项1：可点行聚焦时描 3dp 金框（与左列 Rail 同款，未聚焦不写 border(0.dp)——
    // 0 宽度是发丝线会每行描一圈金边）
    val highlightAlpha by animateFloatAsState(
        targetValue = if (focused) 0.08f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "settingRowHighlight"
    )
    var rowModifier = modifier
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = highlightAlpha), GroupShape)
    if (onClick != null) {
        rowModifier = rowModifier
            .onFocusChanged { focused = it.hasFocus }
            .then(
                if (focused) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.secondary, GroupShape)
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
    }
    Row(
        modifier = rowModifier.padding(
            horizontal = RowHorizontalPadding.dp,
            vertical = RowVerticalPadding.dp
        ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
        Spacer(modifier = Modifier.weight(1f))
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = if (valueIsAccent) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                modifier = Modifier.padding(start = 16.dp)
            )
        }
        if (showChevron) Chevron()
    }
}

/**
 * 展示行：接口名在上、长地址在下，可停留、不可点。
 *
 * 地址塞在同一行的右侧会把标题挤到只剩几个字，两栏版式下这一栏本来就不宽，
 * 老人核对接口时读的是整串地址，不是"名称+省略号"。无箭头、不响应【确定】。
 *
 * 必须能吃焦点：这一串长列表整块滚在 verticalScroll 里，行全不可聚焦时，
 * 焦点从入口行往下走一步就跳到面板外，下面十几条接口根本到不了。
 * 高亮沿用 SettingActionRow 那一档底色，不另造一套视觉。
 */
@Composable
fun SettingTextRow(title: String, detail: String, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val highlightAlpha by animateFloatAsState(
        targetValue = if (focused) 0.08f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "settingTextRowHighlight"
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = highlightAlpha), GroupShape)
            .onFocusChanged { focused = it.hasFocus }
            .focusable()
            .then(
                if (focused) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.secondary, GroupShape)
                } else {
                    Modifier
                }
            )
            .padding(
                horizontal = RowHorizontalPadding.dp,
                vertical = RowVerticalPadding.dp
            )
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

/** 面板内的动作行：整行可点、文字居中，等价于微信"清空聊天记录"那一行 */
@Composable
fun SettingActionRow(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val highlightAlpha by animateFloatAsState(
        targetValue = if (focused) 0.08f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "settingActionRowHighlight"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = highlightAlpha), GroupShape)
            .onFocusChanged { focused = it.hasFocus }
            .then(
                if (focused) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.secondary, GroupShape)
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(vertical = (RowVerticalPadding + 2).dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.tertiary
        )
    }
}

/** 行间分隔线：从文字起点缩进，不通到面板边缘 */
@Composable
fun SettingDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = DividerInset.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outline)
    )
}

@Composable
private fun Chevron() {
    Text(
        text = "›",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 30.sp,
        modifier = Modifier.padding(start = 8.dp)
    )
}

/** 分组下的说明文字：弱一级颜色，别和可操作项抢焦点 */
@Composable
fun SettingHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp)
    )
}

/**
 * 反馈贴在触发它的那个动作下面：沉到页尾等于让老人为了看一句结果再翻半页。
 *
 * 动作正好压在屏幕下沿时，它下面这一行会落在屏幕外，所以出现后还要把自己滚进可视区，
 * 否则"贴旁边"和"沉页尾"是同一个毛病。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NoticeLine(text: String?, modifier: Modifier = Modifier) {
    if (text == null) return
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(requester) { requester.bringIntoView() }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = modifier
            .bringIntoViewRequester(requester)
            .padding(start = 32.dp, end = 32.dp, top = 14.dp)
    )
}

/**
 * 遥控器进输入框要能出得去，也要能按得到：
 * - 上下键会被单行输入框当成光标移动吃掉，按进来就出不去，下面的内容全成了死角，直接交还焦点系统；
 * - 光标一落上去系统就自动弹软键盘，把整片内容盖住，老人根本不知道自己是被键盘挡住的。
 *   所以聚焦只隐藏键盘，要输入得自己按【确定】把它叫出来。
 */
@Composable
fun Modifier.dpadEscape(): Modifier {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 接在 this 上而不是另起一条 Modifier：否则调用方已链好的尺寸/内缩进会被丢掉
    return this
        .onFocusChanged { if (it.hasFocus) keyboard?.hide() }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionDown -> {
                    focusManager.moveFocus(FocusDirection.Down)
                    true
                }
                Key.DirectionUp -> {
                    focusManager.moveFocus(FocusDirection.Up)
                    true
                }
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                    keyboard?.show()
                    true
                }
                else -> false
            }
        }
}
