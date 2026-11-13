package com.redtv.tv.core.spider

import com.redtv.tv.core.common.Mod1Text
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
        val vocab = listOf("src/main/assets/mod1/vocab.txt",
            "../../app/src/main/assets/mod1/vocab.txt",
            "app/src/main/assets/mod1/vocab.txt")
            .map(::File).firstOrNull { it.isFile }
            ?.readLines(Charsets.UTF_8)
            ?: error("找不到 mod1/vocab.txt，测试须从模块根或仓库根跑")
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

    /**
     * 50 条夹具最长只到 383，够不到 `maxLen - 2` 那条截断分支，这里补一条顶到上限的。
     * 500 个「中」清成 384 字 → WordPiece 得 384 片 → 正文截到 382 → 加 [CLS]/[SEP] 恰为 384。
     * 断言精确长度与位置：把 `maxLen - 2` 改成别的值会立刻变红。
     */
    @Test fun `超出上限的正文截到 384 且首尾是 CLS SEP`() {
        val ids = tokenizer.encode(Mod1Text.clean("中".repeat(500)).text)
        assertEquals(384, ids.size)
        assertEquals(101, ids[0])
        assertEquals(102, ids[383])
        // 「中」在词表里，截断只发生在 WordPiece 之后，正文不该混进 [UNK]
        assertEquals(0, ids.count { it == 100 })
    }

    /**
     * 50 条夹具里没有超长整词。HF 口径：单个词超 100 个码点 → 整词退成一个 [UNK]。
     * `[UNK]` 的真实 id 以 `vocab.txt` 为准：第 101 行（0 基 id 100），不是常见的 1002。
     * 结果必须恰为 [CLS] [UNK] [SEP] 三个 id；把 100 码点门限去掉/放宽都会变红。
     */
    @Test fun `超过 100 码点的整词退成单个 UNK`() {
        val ids = tokenizer.encode(Mod1Text.clean("a".repeat(120)).text)
        assertEquals(3, ids.size)
        assertEquals(101, ids[0])
        assertEquals(100, ids[1])
        assertEquals(102, ids[2])
    }
}
