package com.redtv.tv

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.redtv.tv.core.util.PerfLog
import com.redtv.tv.feature.home.ColdStartResume
import com.redtv.tv.ui.AppNav
import com.redtv.tv.ui.theme.RedtvTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RedtvTheme {
                AppNav()
            }
        }
    }

    /**
     * 冷启动抢焦失败时，【确定】直接续播最近一部。
     *
     * 这条入口在 DecorView 把按键派发给子树之前执行，跟焦点落在哪个 view 无关：老盒子
     *（Android 9 实测）开机首启那一次，Compose 焦点树整棵不响应，卡片上的 clickable 收不到任何按键，
     * 首页"按确定接着看"这条动作链本来是断的。兜底只在首页确认抢焦失败时挂上，焦点一落地即摘除。
     *
     * ComponentActivity 上的 dispatchKeyEvent 被 androidx 标了 RestrictTo，这里必须重写它才能抢在
     * 子树之前拿到按键；super 照常调用，androidx 自己的按键处理不受影响。
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isEnter = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        if (ColdStartResume.consume(event.action == KeyEvent.ACTION_DOWN, event.repeatCount, isEnter)) {
            PerfLog.d("HomeFocus", "【确定】走冷启动兜底直接续播 repeat=${event.repeatCount}")
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
