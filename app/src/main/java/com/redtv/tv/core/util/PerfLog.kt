package com.redtv.tv.core.util

import android.util.Log

/**
 * release 里必须活下来的读数通道。
 *
 * 存在的理由是一条硬冲突，不是"封装一下日志"：
 *
 * - 卫生要求：`android.util.Log` 的 v/d/i 三个级别里混着 13 处片名打印（去重合并、清退拒收、
 *   回填入库），release 一次 logcat 抓取就等于一份片单外流，必须让 R8 用
 *   `-assumenosideeffects` 整类剥掉（见 app/proguard-rules.pro）。
 * - 验收要求：设备轮那条「版本×机型×轮次×落地数」的线，落地数是从 logcat 直接读
 *   `HomeFocus`、`HomePerf`、`PlayStart`、卡顿窗口、开机阶段耗时、片库体检结论——
 *   而这些**恰好也全在 d 和 i 两个级别里**。按级别剥就会把验收线一起废掉。
 *
 * `-assumenosideeffects` 是按**被调方法签名**生效的，没法给某个调用点开口子。所以二者唯一的共存
 * 办法是让验收读数走一条不在剥离清单里的签名：[Log.println]。它不在 v/d/i 之列，R8 摘不到；
 * 而它的输出格式（`/<tag>: <msg>`）与 logcat 上既有的读数、以及历史取证脚本的比对基线逐字一致。
 *
 * 约束：只允许转发，不许加前缀、不许改级别、不许拼 tag——锚点文案一旦被改动，
 * 跨轮次的 logcat 对不上，等于把可比对的历史证据作废。
 * 异常路径（w/e）继续用 [Log]，那是"出事了"的证据，不该被剥，也不属于本通道。
 */
object PerfLog {

    fun d(tag: String, msg: String) {
        Log.println(Log.DEBUG, tag, msg)
    }

    fun i(tag: String, msg: String) {
        Log.println(Log.INFO, tag, msg)
    }
}
