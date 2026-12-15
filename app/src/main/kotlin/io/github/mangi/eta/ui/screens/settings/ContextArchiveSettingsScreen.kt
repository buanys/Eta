package io.github.mangi.eta.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.mangi.eta.R
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference

@Composable
internal fun ContextArchiveSettingsScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val agentPrefs = remember { Prefs.localAgentPreferences() }
    val enhancementHistory = remember(context.applicationContext) {
        EnhancementSettingsHistory(context)
    }
    val halfLifeOptions = listOf(7, 14, 30, 60, 90)
    val pruneIdleOptions = listOf(30, 60, 120, 180)
    val retentionOptions = listOf(0, 30, 90, 180, 365)
    val triggerOptions = listOf(60, 70, 80, 85, 90, 95)
    val retentionLabels = listOf("不按时间清理", "30 天", "90 天", "180 天", "365 天")
    var halfLifeDays by remember { mutableStateOf(Prefs.getInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_HALF_LIFE_DAYS)) }
    var pruneIdleDays by remember { mutableStateOf(Prefs.getInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_PRUNE_IDLE_DAYS)) }
    var retentionDays by remember { mutableStateOf(Prefs.getInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_RETENTION_DAYS)) }
    var triggerPercent by remember { mutableStateOf(Prefs.getInt(Prefs.Keys.AGENT_AUTO_COMPACTION_TRIGGER_PERCENT)) }

    ScaffoldPage(
        title = "上下文温层与压缩",
        onBack = onBack,
    ) {
        item(key = "context_archive_group") {
            SmallTitle("归档与压缩策略")
            SettingsGroupCard {
                SwitchPref(
                    context = context,
                    prefs = agentPrefs,
                    title = "温层衰减",
                    summary = "按闲置时间降低归档强度；关闭后只保留条目，不做降级",
                    key = Prefs.Keys.AGENT_CONTEXT_ARCHIVE_DECAY_ENABLED,
                    history = enhancementHistory,
                )
                GlassDropdownPreference(
                    title = "自动压缩触发线",
                    items = triggerOptions.map { "$it%" },
                    selectedIndex = triggerOptions.indexOf(triggerPercent).coerceAtLeast(0),
                    backdrop = currentGlassOverlayBackdrop(),
                    onSelectedIndexChange = { index ->
                        triggerPercent = triggerOptions[index]
                        Prefs.setInt(Prefs.Keys.AGENT_AUTO_COMPACTION_TRIGGER_PERCENT, triggerPercent)
                    },
                )
                GlassDropdownPreference(
                    title = "温层衰减半衰期",
                    items = halfLifeOptions.map { "$it 天" },
                    selectedIndex = halfLifeOptions.indexOf(halfLifeDays).coerceAtLeast(0),
                    backdrop = currentGlassOverlayBackdrop(),
                    onSelectedIndexChange = { index ->
                        halfLifeDays = halfLifeOptions[index]
                        Prefs.setInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_HALF_LIFE_DAYS, halfLifeDays)
                    },
                )
                GlassDropdownPreference(
                    title = "多久未命中才允许清理",
                    items = pruneIdleOptions.map { "$it 天" },
                    selectedIndex = pruneIdleOptions.indexOf(pruneIdleDays).coerceAtLeast(0),
                    backdrop = currentGlassOverlayBackdrop(),
                    onSelectedIndexChange = { index ->
                        pruneIdleDays = pruneIdleOptions[index]
                        Prefs.setInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_PRUNE_IDLE_DAYS, pruneIdleDays)
                    },
                )
                GlassDropdownPreference(
                    title = "温层条目保留期限",
                    items = retentionLabels,
                    selectedIndex = retentionOptions.indexOf(retentionDays).coerceAtLeast(0),
                    backdrop = currentGlassOverlayBackdrop(),
                    onSelectedIndexChange = { index ->
                        retentionDays = retentionOptions[index]
                        Prefs.setInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_RETENTION_DAYS, retentionDays)
                    },
                )
            }
        }
    }
}
