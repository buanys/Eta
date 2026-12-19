package io.github.mangi.eta.ui.screens.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.project.ProjectInstructionLoader
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.state.GuideFileSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 编辑项目根目录的提示词文件（AGENTS.md / CLAUDE.md）。
 * 保存内容原样写回；超过注入上限（16000 字）时不允许保存。
 */
@Composable
internal fun ProjectGuideEditorSheet(
    show: Boolean,
    snapshot: GuideFileSnapshot,
    onDismiss: () -> Unit,
    onSave: suspend (content: String) -> Unit,
    onSaved: () -> Unit,
) {
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.project_guide_editor_title),
        onDismissRequest = onDismiss,
    ) { innerPadding ->
        if (!show) return@GlassBottomSheet
        val state = remember(snapshot) { TextFieldState(snapshot.content) }
        val scope = rememberCoroutineScope()
        var busy by remember(snapshot) { mutableStateOf(false) }
        var saveFailed by remember(snapshot) { mutableStateOf(false) }
        val colors = MiuixTheme.colorScheme
        val content = state.text.toString()
        val length = content.length
        val limit = ProjectInstructionLoader.MAX_GUIDE_CHARS
        val tooLong = length > limit

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.project_guide_editor_file, snapshot.fileName),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
            )
            GlassTextField(
                state = state,
                label = stringResource(R.string.project_guide_editor_title),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 8, maxHeightInLines = 14),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.project_guide_editor_counter, length, limit),
                style = MiuixTheme.textStyles.footnote1,
                color = if (tooLong) colors.error else colors.onSurfaceVariantSummary,
            )
            if (tooLong) {
                Text(
                    text = stringResource(R.string.project_guide_editor_too_long, limit),
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.error,
                )
            }
            if (snapshot.truncated) {
                Text(
                    text = stringResource(R.string.project_guide_editor_truncated, limit),
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.error,
                )
            }
            if (saveFailed) {
                Text(
                    text = stringResource(R.string.project_guide_save_failed),
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = stringResource(R.string.action_save),
                    enabled = !busy && !tooLong,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = {
                        if (!snapshot.exists && content.isBlank()) {
                            onDismiss()
                            return@TextButton
                        }
                        busy = true
                        saveFailed = false
                        scope.launch {
                            val saved = try {
                                onSave(content)
                                true
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                false
                            }
                            busy = false
                            if (saved) onSaved() else saveFailed = true
                        }

                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
