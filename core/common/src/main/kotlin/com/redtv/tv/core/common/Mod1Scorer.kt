package com.redtv.tv.core.common

/**
 * 「符合度」打分器。返回 null 表示**这一次算不了**（不是 0 分）：
 * 调用方据此回落旧 n-gram，页面不挂角标，绝不把"算不出"伪装成"算了一半像红"。
 *
 * 纯 Kotlin（无 Android / ONNX 依赖）：`:tools:trainer` 与 app 共用这同一份签名，
 * 电脑上复核与盒子上拦截走的是同一套「符合度」接口。
 */
fun interface Mod1Scorer {
    fun fit(cleanText: String): Double?
}
