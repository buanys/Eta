package io.github.mangi.eta.agent.context

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.mangi.eta.agent.context.ContextArchiveMaintenance
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.ContextArchiveRepository
import kotlinx.coroutines.runBlocking

/** 温层衰减的周期闹钟：每半天一次，非精确、可被 Doze 推迟（软降级，漏跑不丢正文）。 */
internal object ContextArchiveDecayAlarmScheduler {
    const val ACTION = "io.github.mangi.eta.action.CONTEXT_ARCHIVE_DECAY"
    private const val REQUEST_CODE = 20402

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(appContext, ContextArchiveDecayReceiver::class.java).apply { action = ACTION }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            alarmManager.setInexactRepeating(
                AlarmManager.RTC,
                System.currentTimeMillis() + AlarmManager.INTERVAL_HALF_DAY,
                AlarmManager.INTERVAL_HALF_DAY,
                pendingIntent,
            )
        }.onFailure { failure ->
            AndroidAgentLogger.warn(
                "Context archive decay alarm scheduling failed: type=${failure.safeLogType()}",
            )
        }
    }
}

/** 周期落点：只跑一次衰减，不起模型、不碰定时任务表。 */
class ContextArchiveDecayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ContextArchiveDecayAlarmScheduler.ACTION) return
        val pending = goAsync()
        Thread {
            try {
                runBlocking {
                    ContextArchiveMaintenance.run(
                        context = context.applicationContext,
                        policy = ContextArchivePolicyPrefs.fromPrefs(),
                    )
                }
            } catch (failure: Exception) {
                AndroidAgentLogger.warn(
                    "Context archive decay alarm run failed: type=${failure.safeLogType()}",
                )
            } finally {
                pending.finish()
            }
        }.start()
    }
}
