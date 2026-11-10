package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 训练器必须用**app 那一份**特征与归一化代码。这条测试的意义不在逻辑，在结构：
 * 它能编译并跑绿，就说明 `:tools:trainer` 的 sourceSet 真的把 app 的三个纯 Kotlin 文件编进来了，
 * 训练侧与推理侧不可能各算各的 n-gram。
 */
class SharedSourceTest {

    @Test
    fun `归一化与特征集来自 app 的同一份源`() {
        assertEquals(setOf("长征"), FilterFeatures.of(VideoNormalizer.normTitle("《长征》")))
        // 繁体也要归一：这是 VideoNormalizer 的既有口径，训练器不能只吃简体片单
        assertEquals(VideoNormalizer.normTitle("長征"), VideoNormalizer.normTitle("长征"))
    }

    @Test
    fun `模型文件读写口径也共用同一份`() {
        val text = "block_threshold=1.01\n" + FilterModel.WEIGHTS_MARKER + "\n总裁\t1.5\n"
        val m = FilterModel.parse(text)
        assertEquals(1.01, m.blockThreshold, 1e-9)
        assertFalse(m.blockingEnabled)
    }
}
