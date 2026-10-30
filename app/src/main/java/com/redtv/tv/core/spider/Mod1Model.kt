package com.redtv.tv.core.spider

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.LongBuffer

/**
 * 「符合度」打分器。返回 null 表示**这一次算不了**（不是 0 分）：
 * 调用方据此回落旧 n-gram，页面不挂角标，绝不把"算不出"伪装成"算了一半像红"。
 */
fun interface Mod1Scorer {
    fun fit(cleanText: String): Double?
}

/**
 * ONNX 推理本体：会话在**构造时**创建（不是懒建），进程内单例由 [FilterModelSource] 持有（B6），
 * 因此每进程只建一次；构造失败由调用方捕获，并整体回落旧 n-gram。
 *
 * 纯 Kotlin（只有 `ai.onnxruntime` 这一个外部包）：`:tools:trainer` 编这同一份，
 * 电脑上复核与盒子上拦截走的是同一段前向与同一个 softmax。
 *
 * 熔断：首次推理抛异常就把 [broken] 置真，本进程内不再重试（spec §3.3-2）；
 * 上层只会看到 [fit] 恒返 null，于是逐条回落旧通道——不会一次失败拖慢每一条采集。
 */
class Mod1Model(
    vocab: List<String>,
    modelBytes: ByteArray,
    maxLen: Int = Mod1Text.MAX_CHARS,
    private val log: (String) -> Unit = {}
) : Mod1Scorer, AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { opts ->
        env.createSession(modelBytes, opts)
    }
    private val tokenizer = BertTokenizer(vocab, maxLen = maxLen)

    @Volatile
    private var broken = false

    @Suppress("UNCHECKED_CAST") // [1,2] 的 float 张量取出即 Array<FloatArray>；形状不符会抛并被下方熔断接住
    override fun fit(cleanText: String): Double? {
        if (broken) return null
        return try {
            val ids = tokenizer.encode(cleanText)
            val shape = longArrayOf(1, ids.size.toLong())
            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { ids[it].toLong() }), shape).use { input ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), shape).use { mask ->
                    OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size)), shape).use { types ->
                        session.run(
                            mapOf("input_ids" to input, "attention_mask" to mask, "token_type_ids" to types)
                        ).use { out ->
                            softmaxPositive((out.get(0).value as Array<FloatArray>)[0])
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            broken = true
            log("Mod1 推理失败，本进程内退回旧 n-gram：${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        /** 2 分类 logits → 正类（符合）概率，先减最大值再取指数 */
        fun softmaxPositive(logits: FloatArray): Double {
            val max = logits.max()
            val e0 = Math.exp((logits[0] - max).toDouble())
            val e1 = Math.exp((logits[1] - max).toDouble())
            return e1 / (e0 + e1)
        }
    }
}
