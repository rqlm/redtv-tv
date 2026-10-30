package com.redtv.tv.core.spider

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分词对齐夹具：Python 侧（Hugging Face `BertTokenizer`）是唯一真值。
 * 50 条真实简介的 `input_ids` 必须逐 token 相等；清洗文本与有效字数同表互校。
 */
class Mod1TokenizerParityTest {

    private val rows: List<List<String>> by lazy {
        File("src/test/resources/mod1/parity.tsv").readLines(Charsets.UTF_8)
            .drop(1).filter { it.isNotBlank() }.map { it.split('\t') }
    }

    private val tokenizer: BertTokenizer by lazy {
        val vocab = File("src/main/assets/mod1/vocab.txt").readLines(Charsets.UTF_8)
        BertTokenizer(vocab)
    }

    @Test fun `夹具不是空的`() {
        assertEquals(50, rows.size)
    }

    @Test fun `清洗文本与有效字数逐条相等`() {
        rows.forEachIndexed { i, r ->
            val c = Mod1Text.clean(r[0])
            assertEquals("第 $i 条清洗文本", r[1], c.text)
            assertEquals("第 $i 条有效字数", r[2].toInt(), c.effectiveChars)
        }
    }

    @Test fun `input_ids 逐 token 相等`() {
        var bad = 0
        rows.forEachIndexed { i, r ->
            val expect = r[3].split(',').map { it.toInt() }
            val actual = tokenizer.encode(Mod1Text.clean(r[0]).text).toList()
            if (expect != actual) {
                bad++
                if (bad <= 3) {
                    println("第 $i 条不一致：expect=${expect.take(20)}… actual=${actual.take(20)}…")
                }
            }
        }
        assertEquals("不一致条数", 0, bad)
    }

    @Test fun `序列长度不超过 384 且首尾是 CLS SEP`() {
        rows.forEach { r ->
            val ids = tokenizer.encode(Mod1Text.clean(r[0]).text)
            assertTrue(ids.size <= 384)
            assertEquals(101, ids.first())
            assertEquals(102, ids.last())
        }
    }
}
