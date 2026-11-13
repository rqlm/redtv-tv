package com.redtv.tv.core.spider

import com.redtv.tv.core.common.Mod1Text
import java.text.Normalizer

/**
 * BERT WordPiece 分词器，与 Hugging Face `BertTokenizer` 的输出逐 token 对齐。
 *
 * 为什么自己写：不想为分词背 Hugging Face tokenizers 的 Android 原生库（spec §8.4）。
 * 对齐口径由 [Mod1TokenizerParityTest] 的 50 条夹具钉住——任何"看着差不多"的偏差都会在那里变红。
 *
 * 只用 `java.lang.Character` 与 `java.text.Normalizer`：Android 与桌面同名同义，所以本文件保持纯 Kotlin。
 */
class BertTokenizer(
    vocab: List<String>,
    private val doLowerCase: Boolean = true,
    stripAccents: Boolean? = null,
    private val tokenizeChineseChars: Boolean = true,
    private val maxLen: Int = Mod1Text.MAX_CHARS
) {
    private val ids: Map<String, Int> = HashMap<String, Int>(vocab.size * 2).apply {
        vocab.forEachIndexed { i, t -> put(t, i) }
    }
    private val unkId = ids.getValue("[UNK]")
    private val clsId = ids.getValue("[CLS]")
    private val sepId = ids.getValue("[SEP]")
    private val doStripAccents = stripAccents ?: doLowerCase

    private val maxInputCharsPerWord = 100

    /** [CLS] + 正文（截到 maxLen-2）+ [SEP]，不补 padding：batch=1，序列长度本就动态 */
    fun encode(text: String): IntArray {
        val pieces = ArrayList<String>()
        for (token in basicTokenize(text)) pieces += wordPiece(token)
        val body = if (pieces.size > maxLen - 2) pieces.subList(0, maxLen - 2) else pieces
        val out = IntArray(body.size + 2)
        out[0] = clsId
        for (i in body.indices) out[i + 1] = ids[body[i]] ?: unkId
        out[out.size - 1] = sepId
        return out
    }

    private fun basicTokenize(text: String): List<String> {
        var t = cleanText(text)
        if (tokenizeChineseChars) t = padChineseChars(t)
        val out = ArrayList<String>()
        for (raw in whitespaceTokenize(t)) {
            var token = raw
            if (doLowerCase) {
                token = token.lowercase()
                if (doStripAccents) token = stripAccents(token)
            }
            out += splitOnPunctuation(token)
        }
        return whitespaceTokenize(out.joinToString(" "))
    }

    /** 删控制字符与 NUL/替换符；空白统一成半角空格 */
    private fun cleanText(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == 0 || cp == 0xFFFD || isControl(cp)) continue
            if (isWhitespace(cp)) sb.append(' ') else sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    /** 中文逐字切开，交给 WordPiece 逐字查表（ELECTRA 词表里没有中文词） */
    private fun padChineseChars(text: String): String {
        val sb = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (isChineseChar(cp)) sb.append(' ').appendCodePoint(cp).append(' ')
            else sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private fun splitOnPunctuation(token: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < token.length) {
            val cp = token.codePointAt(i)
            i += Character.charCount(cp)
            val s = String(Character.toChars(cp))
            if (isPunctuation(cp)) {
                if (cur.isNotEmpty()) {
                    out.add(cur.toString())
                    cur.setLength(0)
                }
                out.add(s)
            } else {
                cur.append(s)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    /** 贪心最长匹配；整词超 100 个码点或有一段匹配不上 → 整词退成 [UNK]（与 HF 一致） */
    private fun wordPiece(token: String): List<String> {
        // 不用 String.codePoints()：它是 Android API 24+，本项目 minSdk 21 且未开 desugaring。
        val size = Character.codePointCount(token, 0, token.length)
        if (size > maxInputCharsPerWord) return listOf("[UNK]")
        val cps = IntArray(size)
        var i = 0
        var k = 0
        while (i < token.length) {
            val cp = token.codePointAt(i)
            cps[k++] = cp
            i += Character.charCount(cp)
        }
        val out = ArrayList<String>()
        var start = 0
        while (start < cps.size) {
            var end = cps.size
            var hit: String? = null
            while (start < end) {
                val sub = String(cps, start, end - start)
                val piece = if (start > 0) "##$sub" else sub
                if (ids.containsKey(piece)) {
                    hit = piece
                    break
                }
                end--
            }
            if (hit == null) return listOf("[UNK]")
            out.add(hit)
            start = end
        }
        return out
    }

    private fun stripAccents(text: String): String {
        val nfd = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(nfd.length)
        var i = 0
        while (i < nfd.length) {
            val cp = nfd.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.getType(cp) != Character.NON_SPACING_MARK.toInt()) sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private fun whitespaceTokenize(text: String): List<String> =
        text.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }

    private fun isWhitespace(cp: Int): Boolean =
        cp == ' '.code || cp == '\t'.code || cp == '\n'.code || cp == '\r'.code ||
            Character.getType(cp) == Character.SPACE_SEPARATOR.toInt()

    private fun isControl(cp: Int): Boolean = when (cp) {
        '\t'.code, '\n'.code, '\r'.code -> false
        else -> when (Character.getType(cp)) {
            Character.CONTROL.toInt(),
            Character.FORMAT.toInt(),
            Character.SURROGATE.toInt(),
            Character.PRIVATE_USE.toInt(),
            Character.UNASSIGNED.toInt() -> true
            else -> false
        }
    }

    private fun isPunctuation(cp: Int): Boolean {
        if (cp in 33..47 || cp in 58..64 || cp in 91..96 || cp in 123..126) return true
        return when (Character.getType(cp)) {
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt() -> true
            else -> false
        }
    }

    private fun isChineseChar(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x20000..0x2A6DF ||
            cp in 0x2A700..0x2B73F || cp in 0x2B740..0x2B81F || cp in 0x2B820..0x2CEAF ||
            cp in 0xF900..0xFAFF || cp in 0x2F800..0x2FA1F
}
