package com.redtv.tv.core.spider

import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 新通道「资产就位」判定：只看 [FilterModelSource.buildMod1] 这个纯函数。
 *
 * 四条各钉住一道判据，输入两两之间只让**一道**判据能拦：
 * - 词表为空 → 行数判据；
 * - 恰好四行且特殊符号齐全 → 只差行数，唯一钉住 `vocab.size < 5`；
 * - 五行但缺 `[SEP]` → 行数够 5，唯一钉住四符号齐全判据；
 * - 五行四符号齐全但模型字节为空 → 唯一钉住 `modelBytes.isEmpty()`。
 *
 * 成功路径必须构造真的 `Mod1Model`（会创建 ONNX Runtime 会话，需要 native 库），
 * 在 JVM 单测里跑不起来，因此不在这里覆盖；本类也**绝不**调 `FilterModelSource.mod1`：
 * 那需要 `Context`/`Assets`，而且会把 `mod1Tried` 永久置真，污染同一个 JVM 里的其他测试。
 */
class Mod1PackTest {

    @Test
    fun `词表为空时判未就位`() {
        assertNull(FilterModelSource.buildMod1(vocabText = "", modelBytes = ByteArray(4), log = {}))
    }

    @Test
    fun `词表恰好四行且符号齐全时判未就位`() {
        val vocab = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]").joinToString("\n")
        assertNull(FilterModelSource.buildMod1(vocab, ByteArray(4), log = {}))
    }

    @Test
    fun `词表五行但缺一个特殊符号时判未就位`() {
        val vocab = listOf("[PAD]", "[UNK]", "[CLS]", "抗", "战").joinToString("\n")
        assertNull(FilterModelSource.buildMod1(vocab, ByteArray(4), log = {}))
    }

    @Test
    fun `模型字节为空时判未就位`() {
        val vocab = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "抗").joinToString("\n")
        assertNull(FilterModelSource.buildMod1(vocab, ByteArray(0), log = {}))
    }
}
