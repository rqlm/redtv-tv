package com.redtv.tv.feature.settings

import androidx.compose.runtime.Composable

/** 旧值可以是空列表或 0。是否读过、能否据此操作，只看读取结果。 */
enum class SectionRead {
    LOADING, READY, REFRESHING, FAILED, STALE;

    val hasValue: Boolean get() = this == READY || this == REFRESHING || this == STALE
    val failed: Boolean get() = this == FAILED || this == STALE

    fun start(): SectionRead = if (hasValue) REFRESHING else LOADING
    fun failure(): SectionRead = if (hasValue) STALE else FAILED

    fun summary(value: String): String = when (this) {
        LOADING -> "正在读取…"
        FAILED -> "读取失败"
        REFRESHING -> "正在刷新…"
        STALE -> "未刷新 · $value"
        READY -> value
    }
}

@Composable
internal fun ReadStatus(label: String, read: SectionRead, retry: () -> Unit) {
    when (read) {
        SectionRead.LOADING -> SettingHint("正在读取$label…")
        SectionRead.REFRESHING -> SettingHint("正在刷新$label，当前显示上次结果。")
        SectionRead.FAILED, SectionRead.STALE -> SettingGroup {
            SettingHint(if (read == SectionRead.STALE) "$label 未刷新，当前显示上次结果。" else "$label 读取失败。")
            SettingActionRow("重新读取$label", retry)
        }
        SectionRead.READY -> Unit
    }
}
