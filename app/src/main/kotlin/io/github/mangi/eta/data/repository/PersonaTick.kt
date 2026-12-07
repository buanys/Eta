package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.persona.PersonaLifeClient
import io.github.mangi.eta.agent.persona.life.PersonaLife
import io.github.mangi.eta.agent.runtime.AgentRunController

/**
 * 一次后台推进：**一次只做一件慢事**。
 *
 * 顺序固定：整理（到点才做）→ 读点东西（有话题、有预算才做）。
 * 开口那一步在 S4 接进来，排在这两者之后。
 *
 * 预算按天记：超了当天只做纯代码的事，不再花模型调用。
 */
internal class PersonaTick(
    private val persona: PersonaRepository,
    private val consolidator: PersonaConsolidator,
    private val growth: PersonaGrowthService,
    private val explore: PersonaExploreService,
    private val outreach: PersonaOutreachService,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Outcome(val did: String, val detail: String = "")

    suspend fun run(): Outcome {
        val life = persona.life()
        if (!life.settings.enabled) return Outcome("关闭")
        val now = clock()

        if (consolidator.due(now)) {
            val wrote = runCatching { consolidator.run(now) }.getOrDefault(false)
            return if (wrote) Outcome("写了一天的卡片") else Outcome("整理过了")
        }

        if (runCatching { growth.due(now) }.getOrDefault(false)) {
            val changed = runCatching { growth.run(now) }.getOrDefault(0)
            return Outcome(if (changed > 0) "性格动了 $changed 处" else "成长看过了")
        }

        if (life.settings.explore && budgetLeft(life, now) > 0 && now - life.schedule.explore >= EXPLORE_INTERVAL_MS) {
            spend(now)
            persona.updateLife { current, _ ->
                current.copy(schedule = current.schedule.copy(explore = now))
            }
            val outcome = runCatching { explore.run() }.getOrNull() ?: return Outcome("读失败")
            val note = outcome.note ?: return Outcome("没读到", outcome.skipped)
            return if (note.ok == 1) {
                Outcome("读了：${note.title}", note.feeling)
            } else {
                Outcome("没读到", note.feeling)
            }
        }
        return runCatching { outreach.run(now) }.getOrNull()?.let { result ->
            when {
                result.spoke -> Outcome("开口了", result.text)
                else -> Outcome("没说", result.reason)
            }
        } ?: Outcome("没事")
    }
    private fun budgetLeft(life: PersonaLife, now: Long): Int {
        val today = dayKey(now)
        val used = if (life.budget.day == today) life.budget.calls else 0
        return life.settings.dailyBudgetCalls - used
    }

    private suspend fun spend(now: Long) {
        val today = dayKey(now)
        persona.updateLife { life, _ ->
            val used = if (life.budget.day == today) life.budget.calls + 1 else 1
            life.copy(budget = life.budget.copy(day = today, calls = used))
        }
    }

    private fun dayKey(now: Long): String {
        val calendar = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            if (get(java.util.Calendar.HOUR_OF_DAY) < 5) add(java.util.Calendar.DAY_OF_YEAR, -1)
        }
        return "%04d-%02d-%02d".format(
            calendar.get(java.util.Calendar.YEAR),
            calendar.get(java.util.Calendar.MONTH) + 1,
            calendar.get(java.util.Calendar.DAY_OF_MONTH),
        )
    }

    companion object {
        /** 两次「读点东西」至少隔三小时：一天读五六次就够了，读太勤会变得吵。 */
        private const val EXPLORE_INTERVAL_MS = 3L * 60 * 60 * 1000

        /** 后台推进的统一入口：调用方把当前的模型配置交给它，它自己决定做哪一件。 */
        fun create(
            config: AgentModelClient.ModelConfig,
            dao: io.github.mangi.eta.data.db.PersonaDao,
            appContext: android.content.Context,
        ): PersonaTick {
            val persona = PersonaRepository(dao)
            val client = PersonaLifeClient(config, controller = AgentRunController())
            val memory = MemoryRepository.forScope(appContext, "assistant")
            val web = io.github.mangi.eta.agent.web.AgentWebTools(
                transport = io.github.mangi.eta.agent.web.WebHttpTransport(
                    io.github.mangi.eta.agent.model.provider.AgentHttpClient.client,
                ),
                localNetworkAccess = {
                    io.github.mangi.eta.agent.device.LocalNetworkPermission.accessState(appContext)
                        .name.lowercase(java.util.Locale.ROOT)
                },
                runtimeConfig = {
                    kotlinx.coroutines.runBlocking {
                        io.github.mangi.eta.data.repository.WebToolsSettingsRepository
                            .resolveRuntimeConfig(appContext)
                    }
                },
            )
            return PersonaTick(
                persona = persona,
                consolidator = PersonaConsolidator(dao, persona, client),
                growth = PersonaGrowthService(dao, persona, client),
                explore = PersonaExploreService(
                    dao = dao,
                    web = web,
                    client = client,
                    memories = PersonaMemoryBridge(memory),
                ),
                outreach = PersonaOutreachService(
                    dao = dao,
                    persona = persona,
                    client = client,
                    deliver = { text ->
                        io.github.mangi.eta.agent.persona.PersonaOutreachNotifier.notify(appContext, text)
                    },
                ),
            )
        }
    }
}
