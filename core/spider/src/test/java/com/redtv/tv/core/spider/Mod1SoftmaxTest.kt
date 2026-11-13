package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 只测 [Mod1Model.softmaxPositive] 这一个纯函数：JVM 上没有 Android 版 ONNX native，
 * 这里**不构造** `Mod1Model`（构造即建会话，会去加载 `.so`）。真机加载在 B13 验。
 */
class Mod1SoftmaxTest {

    @Test fun `两分类 softmax 取正类`() {
        assertEquals(0.5, Mod1Model.softmaxPositive(floatArrayOf(0f, 0f)), 1e-9)
        assertEquals(0.880797, Mod1Model.softmaxPositive(floatArrayOf(0f, 2f)), 1e-6)
        assertEquals(0.119203, Mod1Model.softmaxPositive(floatArrayOf(2f, 0f)), 1e-6)
    }

    @Test fun `极大值不溢出`() {
        assertEquals(1.0, Mod1Model.softmaxPositive(floatArrayOf(-1e30f, 1e30f)), 1e-12)
    }
}
