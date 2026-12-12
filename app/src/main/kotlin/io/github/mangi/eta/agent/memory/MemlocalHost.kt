package io.github.mangi.eta.agent.memory

import android.content.Context
import android.util.Log
import io.github.mangi.eta.agent.memory.embedding.BgeEmbedder

/**
 * 给 memlocal 引擎回调用的宿主实现。
 *
 * Rust 侧每次要向量都会调 [embed]，**方法签名不能改**——那边写死了
 * `io/github/mangi/eta/agent/memory/MemlocalHost` 和 `(Ljava/lang/String;)[F`。
 *
 * 这个类不能是 internal：Kotlin 会给 internal 成员加模块后缀（`embed$app_debug`），
 * JNI 按名字找就找不到了。
 */
object MemlocalHost {

    private const val TAG = "MemlocalHost"

    @Volatile
    private var appContext: Context? = null

    /** 由 [MemlocalEngine.open] 设置，供懒加载模型用。 */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * 把一段文本变成向量。失败返回 null，Rust 侧会把它当成这一条记忆写失败。
     *
     * passage 和 query 共用一个函数、不加指令前缀——memlocal 两边都调这一个入口，
     * 非对称会让同一空间里的分布错位。
     */
    @JvmStatic
    fun embed(text: String): FloatArray? {
        val context = appContext ?: run {
            Log.w(TAG, "embed 被调用但还没 attach context")
            return null
        }
        if (!BgeEmbedder.prepare(context)) {
            Log.w(TAG, "模型不可用：${BgeEmbedder.stateLabel}")
            return null
        }
        return BgeEmbedder.embed(text)
    }

    /**
     * memlocal 批量抽取时要模型补全。**会在调用线程上阻塞到模型返回**，
     * 所以只能从后台线程进来——Rust 那条 `executeTool` 的调用链必须不在主线程。
     *
     * 返回 null 表示这次抽取失败，memlocal 会跳过这一批，不影响对话。
     */
    @JvmStatic
    fun complete(system: String, user: String): String? = runCatching {
        MemoryExtractionClient().completeBlocking(system, user)
    }.getOrElse {
        Log.w(TAG, "LLM 抽取失败", it)
        null
    }
}
