package io.github.mangi.eta.agent.context

import android.content.Context
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.ContextArchiveRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 温层归档的维护入口。
 *
 * 现在只在主进程启动时跑一次：本机没有可靠的后台宿主（没有 WorkManager，唯一的周期闹钟只服务
 * 定时任务），硬塞一个周期任务会跟它抢 Doze 配额，还可能触发模型费用。衰减本身是软降级且幂等，
 * 漏跑几次最多是条目多留一会儿，不会丢正文。
 */
internal object ContextArchiveMaintenance {

    suspend fun run(
        context: Context,
        policy: ContextArchiveDecay.Policy,
    ): ContextArchiveRepository.DecayReport = withContext(Dispatchers.IO) {
        ContextArchiveRepository(
            EtaDatabase.get(context.applicationContext).contextArchiveDao(),
        ).applyDecay(policy)
    }
}
