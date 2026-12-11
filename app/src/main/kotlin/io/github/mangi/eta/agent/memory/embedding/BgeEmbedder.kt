package io.github.mangi.eta.agent.memory.embedding

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.io.File
import java.nio.LongBuffer

/**
 * bge-small-zh-v1.5 的本地推理。
 *
 * 三个设计约束：
 * - **懒加载**：第一次 embed 才拷模型、建 session。不 embed 就一分钱不花。
 * - **维度固定 512**：和 memlocal 的 `embedding_dimensions` 对齐。这个值一旦建库就改不了。
 * - **输入输出都归一化**：mean pooling 之后做 L2，余弦相似度就是点积。
 */
internal object BgeEmbedder {

    const val DIMENSION = 512

    private const val TAG = "BgeEmbedder"
    private const val ASSET_DIR = "models/bge-small-zh-v1.5"
    private const val MODEL_FILE = "model_quantized.onnx"
    private const val VOCAB_FILE = "vocab.txt"
    private const val MAX_SEQ_LEN = 512

    private const val CLS_ID = 101
    private const val SEP_ID = 102
    private const val UNK_ID = 100

    /** BGE 中文版建议给查询加的指令前缀，让 query 和 passage 的向量落到同一空间。 */
    private const val QUERY_INSTRUCTION = "为这个句子生成表示以用于检索相关文章："

    @Volatile
    private var initialized = false

    @Volatile
    private var failed = false

    private var environment: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var vocab: Map<String, Int> = emptyMap()

    /**
     * 模型放在 `filesDir/models/...`，由外部推送。
     * 不塞 assets——23MB 每次打包都要搬一遍，Debug 迭代受不了。
     */
    fun modelDir(context: Context): File = File(context.filesDir, ASSET_DIR)

    /** 是否已就绪（含加载失败）。 */
    val state: String
        get() = when {
            session != null -> "就绪"
            failed -> "加载失败"
            else -> "未加载"
        }

    /**
     * 预热：把模型拷出来并建 session。可重复调用。
     * 返回 true 表示可用。
     */
    @Synchronized
    fun prepare(context: Context): Boolean {
        if (session != null) return true
        if (failed) return false
        return runCatching {
            val started = System.currentTimeMillis()
            val dir = modelDir(context.applicationContext)
            val modelFile = File(dir, MODEL_FILE)
            val vocabFile = File(dir, VOCAB_FILE)
            require(modelFile.isFile) { "模型缺失：${modelFile.absolutePath}" }
            require(vocabFile.isFile) { "词表缺失：${vocabFile.absolutePath}" }
            vocab = loadVocab(vocabFile)
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            val created = env.createSession(modelFile.absolutePath, options)
            environment = env
            session = created
            initialized = true
            Log.i(TAG, "模型就绪，耗时 ${System.currentTimeMillis() - started}ms，输入=${created.inputNames} 输出=${created.outputNames}")
            true
        }.onFailure {
            failed = true
            Log.e(TAG, "模型加载失败", it)
        }.getOrDefault(false)
    }

    /**
     * 把一段文本变成 512 维向量。模型没准备好返回 null。
     *
     * @param instruction 是否加 BGE 的查询指令前缀（检索 query 加，被写入的 passage 不加）
     */
    fun embed(text: String, instruction: Boolean = false): FloatArray? {
        val active = session ?: return null
        val env = environment ?: return null
        return runCatching {
            val input = if (instruction) QUERY_INSTRUCTION + text else text
            val ids = tokenize(input, MAX_SEQ_LEN)
            val length = ids.size
            val mask = LongArray(length) { 1L }
            val types = LongArray(length) { 0L }

            OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, length.toLong())).use { idTensor ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(mask), longArrayOf(1, length.toLong())).use { maskTensor ->
                    OnnxTensor.createTensor(env, LongBuffer.wrap(types), longArrayOf(1, length.toLong())).use { typeTensor ->
                        val inputs = mutableMapOf(
                            "input_ids" to idTensor,
                            "attention_mask" to maskTensor,
                        )
                        if ("token_type_ids" in active.inputNames) {
                            inputs["token_type_ids"] = typeTensor
                        }
                        active.run(inputs).use { result ->
                            @Suppress("UNCHECKED_CAST")
                            val hidden = (result[0].value as Array<Array<FloatArray>>)[0]
                            meanPoolNormalized(hidden, mask)
                        }
                    }
                }
            }
        }.onFailure {
            Log.e(TAG, "推理失败", it)
        }.getOrNull()
    }

    /** 按掩码取平均，再做 L2 归一化。 */
    private fun meanPoolNormalized(hidden: Array<FloatArray>, mask: LongArray): FloatArray {
        val dim = hidden[0].size
        val pooled = FloatArray(dim)
        var counted = 0
        for (i in hidden.indices) {
            if (i >= mask.size || mask[i] == 0L) continue
            val row = hidden[i]
            for (d in 0 until dim) pooled[d] += row[d]
            counted++
        }
        if (counted > 0) {
            for (d in 0 until dim) pooled[d] /= counted.toFloat()
        }
        var norm = 0.0
        for (v in pooled) norm += v.toDouble() * v
        norm = kotlin.math.sqrt(norm)
        if (norm > 1e-8) {
            for (d in 0 until dim) pooled[d] = (pooled[d] / norm).toFloat()
        }
        return pooled
    }

    // ── 资源准备 ──

    private fun loadVocab(file: File): Map<String, Int> {
        val result = HashMap<String, Int>(22000)
        file.bufferedReader().useLines { lines ->
            lines.forEachIndexed { index, line ->
                result[line.trimEnd('\r', '\n')] = index
            }
        }
        return result
    }

    // ── 分词 ──

    /** BERT 中文版的切词：中文逐字，拉丁连续段整词，其余符号各自成词。 */
    private fun splitWords(text: String): List<String> {
        val words = ArrayList<String>(text.length)
        val latin = StringBuilder()
        fun flushLatin() {
            if (latin.isNotEmpty()) {
                words += latin.toString()
                latin.setLength(0)
            }
        }
        for (ch in text) {
            when {
                ch.isWhitespace() -> flushLatin()
                isCjk(ch) -> {
                    flushLatin()
                    words += ch.toString()
                }
                ch.isLetterOrDigit() -> latin.append(ch.lowercaseChar())
                else -> {
                    flushLatin()
                    words += ch.toString()
                }
            }
        }
        flushLatin()
        return words
    }

    private fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || code in 0xF900..0xFAFF
    }

    private fun tokenize(text: String, maxLen: Int): LongArray {
        val pieces = ArrayList<String>(maxLen)
        pieces += "[CLS]"
        for (word in splitWords(text)) {
            if (pieces.size >= maxLen - 1) break
            pieces += wordPiece(word)
        }
        pieces += "[SEP]"
        val limited = if (pieces.size > maxLen) pieces.subList(0, maxLen).toMutableList().also {
            it[maxLen - 1] = "[SEP]"
        } else {
            pieces
        }
        return LongArray(limited.size) { i -> (vocab[limited[i]] ?: UNK_ID).toLong() }
    }

    /** 贪心最长匹配，续接片段加 `##` 前缀。 */
    private fun wordPiece(word: String): List<String> {
        if (vocab.containsKey(word)) return listOf(word)
        val result = ArrayList<String>(4)
        var start = 0
        while (start < word.length) {
            var end = word.length
            var matched: String? = null
            while (end > start) {
                val piece = if (start == 0) word.substring(start, end) else "##" + word.substring(start, end)
                if (vocab.containsKey(piece)) {
                    matched = piece
                    break
                }
                end--
            }
            if (matched == null) {
                result += "[UNK]"
                return result
            }
            result += matched
            start = end
        }
        return result
    }
}
