package io.github.mangi.eta.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.model.ChatChromeStyle
import io.github.mangi.eta.data.model.CustomQuickPrompt
import io.github.mangi.eta.data.model.EmptyStateSuggestionMode
import io.github.mangi.eta.data.model.MAX_APPEARANCE_DENSITY_SCALE
import io.github.mangi.eta.data.model.MIN_APPEARANCE_DENSITY_SCALE
import io.github.mangi.eta.data.model.normalizeAppearanceDensityScale
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.app.LocalResolvedDarkMode
import io.github.mangi.eta.ui.app.rememberAppearanceThemeColors
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import java.util.UUID
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val MIN_DENSITY_PERCENT = (MIN_APPEARANCE_DENSITY_SCALE * 100f)
private const val MAX_DENSITY_PERCENT = (MAX_APPEARANCE_DENSITY_SCALE * 100f)
private val DENSITY_KEY_POINTS = listOf(75f, 85f, 95f, 100f, 110f, 120f)
private val DEFAULT_ILLUSTRATION_GRADIENT = listOf(Color(0xFF406EFF), Color(0xFF55B9FA))
private val PREVIEW_WIDE_MIN_WIDTH = 560.dp

@Composable
internal fun AppearanceSettingsScreen(
    onBack: () -> Unit,
    onOpenAppIconSettings: () -> Unit = {},
) {
    val appearance = LocalAppearanceSettings.current
    val isDark = LocalResolvedDarkMode.current
    val isBlurSupported = isRuntimeShaderSupported()
    val coroutineScope = rememberCoroutineScope()

    var densityScaleDraft by remember {
        mutableFloatStateOf((appearance.densityScale * 100f).roundToInt().toFloat())
    }
    var showDensityScaleDialog by remember { mutableStateOf(false) }
    var showPromptEditor by remember { mutableStateOf(false) }
    var editingPrompt by remember { mutableStateOf<CustomQuickPrompt?>(null) }
    val densityScaleTextState = rememberTextFieldState()

    LaunchedEffect(appearance.densityScale) {
        densityScaleDraft = (appearance.densityScale * 100f).roundToInt().toFloat()
    }

    fun update(transform: (AppearanceSettings) -> AppearanceSettings) {
        coroutineScope.launch {
            AppearanceSettingsRepository.update(transform)
        }
    }

    fun commitDensityScale(percent: Float) {
        val clampedPercent = percent.roundToInt().coerceIn(
            MIN_DENSITY_PERCENT.roundToInt(),
            MAX_DENSITY_PERCENT.roundToInt(),
        )
        val normalizedScale = normalizeAppearanceDensityScale(clampedPercent / 100f)
        densityScaleDraft = (normalizedScale * 100f).roundToInt().toFloat()
        update { current -> current.copy(densityScale = normalizedScale) }
    }

    fun openDensityScaleDialog() {
        densityScaleTextState.setTextAndPlaceCursorAtEnd(densityScaleDraft.roundToInt().toString())
        showDensityScaleDialog = true
    }

    val paletteStyles = AppearancePaletteStyle.entries
    val paletteLabels = listOf(
        stringResource(R.string.appearance_palette_tonal_spot),
        stringResource(R.string.appearance_palette_neutral),
        stringResource(R.string.appearance_palette_vibrant),
        stringResource(R.string.appearance_palette_expressive),
        stringResource(R.string.appearance_palette_rainbow),
        stringResource(R.string.appearance_palette_fruit_salad),
        stringResource(R.string.appearance_palette_monochrome),
        stringResource(R.string.appearance_palette_fidelity),
        stringResource(R.string.appearance_palette_content),
        stringResource(R.string.appearance_palette_cmf),
    )
    val accentColors = AppearanceAccentColor.entries
    val accentLabels = listOf(
        stringResource(R.string.appearance_accent_system),
        stringResource(R.string.appearance_accent_blue),
        stringResource(R.string.appearance_accent_purple),
        stringResource(R.string.appearance_accent_pink),
        stringResource(R.string.appearance_accent_red),
        stringResource(R.string.appearance_accent_orange),
        stringResource(R.string.appearance_accent_yellow),
        stringResource(R.string.appearance_accent_green),
        stringResource(R.string.appearance_accent_teal),
    )

    ScaffoldPage(
        title = stringResource(R.string.appearance_title),
        onBack = onBack,
        overlay = {
            DensityScaleDialog(
                show = showDensityScaleDialog,
                textState = densityScaleTextState,
                currentPercent = { densityScaleDraft },
                onDismiss = { showDensityScaleDialog = false },
                onConfirm = { percent ->
                    commitDensityScale(percent)
                    showDensityScaleDialog = false
                },
            )
            EmptyStatePromptEditorDialog(
                show = showPromptEditor,
                editingPrompt = editingPrompt,
                onDismiss = { showPromptEditor = false },
                onSave = { title, promptText, sendImmediately ->
                    val existing = editingPrompt
                    update { current ->
                        val nextList = if (existing == null) {
                            current.customQuickPrompts + CustomQuickPrompt(
                                id = UUID.randomUUID().toString(),
                                title = title,
                                prompt = promptText,
                                sendImmediately = sendImmediately,
                            )
                        } else {
                            current.customQuickPrompts.map {
                                if (it.id == existing.id) {
                                    it.copy(title = title, prompt = promptText, sendImmediately = sendImmediately)
                                } else {
                                    it
                                }
                            }
                        }
                        current.copy(customQuickPrompts = nextList)
                    }
                    showPromptEditor = false
                },
            )
        },
    ) {
        item(key = "appearance_preview") {
            // 双栏设置右侧详情窗格在中等平板上可能窄于 560.dp，按实际容器宽度决定插画比例而非全局窗口宽度。
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isWideContainer = maxWidth >= PREVIEW_WIDE_MIN_WIDTH
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ThemeModePreview(
                        title = stringResource(R.string.appearance_theme_light),
                        appearance = appearance,
                        dark = false,
                        wide = isWideContainer,
                        isSelected = !isDark,
                        onClick = { update { current -> current.copy(themeMode = AppearanceThemeMode.LIGHT) } },
                        modifier = Modifier.weight(1f),
                    )
                    ThemeModePreview(
                        title = stringResource(R.string.appearance_theme_dark),
                        appearance = appearance,
                        dark = true,
                        wide = isWideContainer,
                        isSelected = isDark,
                        onClick = { update { current -> current.copy(themeMode = AppearanceThemeMode.DARK) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item(key = "appearance_color") {
            val backdrop = currentGlassOverlayBackdrop()
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.appearance_theme_system),
                    checked = appearance.themeMode == AppearanceThemeMode.SYSTEM,
                    onCheckedChange = { followSystem ->
                        val nextMode = when {
                            followSystem -> AppearanceThemeMode.SYSTEM
                            isDark -> AppearanceThemeMode.DARK
                            else -> AppearanceThemeMode.LIGHT
                        }
                        update { current -> current.copy(themeMode = nextMode) }
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.appearance_monet),
                    checked = appearance.monetEnabled,
                    onCheckedChange = { enabled ->
                        update { current -> current.copy(monetEnabled = enabled) }
                    },
                )
                AnimatedVisibility(
                    visible = appearance.monetEnabled,
                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                ) {
                    Column {
                        GlassDropdownPreference(
                            title = stringResource(R.string.appearance_palette_style),
                            items = paletteLabels,
                            selectedIndex = appearance.paletteStyle.ordinal,
                            backdrop = backdrop,
                            onSelectedIndexChange = { index ->
                                paletteStyles.getOrNull(index)?.let { style ->
                                    update { current -> current.copy(paletteStyle = style) }
                                }
                            },
                        )
                        GlassDropdownPreference(
                            title = stringResource(R.string.appearance_accent_color),
                            items = accentLabels,
                            selectedIndex = appearance.accentColor.ordinal,
                            backdrop = backdrop,
                            onSelectedIndexChange = { index ->
                                accentColors.getOrNull(index)?.let { accent ->
                                    update { current -> current.copy(accentColor = accent) }
                                }
                            },
                        )
                        SwitchPreference(
                            title = stringResource(R.string.appearance_pure_black),
                            summary = stringResource(R.string.appearance_pure_black_summary),
                            checked = appearance.pureBlackEnabled,
                            onCheckedChange = { enabled ->
                                update { current -> current.copy(pureBlackEnabled = enabled) }
                            },
                        )
                    }
                }
            }
        }

        item(key = "appearance_interface") {
            SmallTitle(text = stringResource(R.string.appearance_group_interface))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.appearance_blur),
                    summary = stringResource(R.string.appearance_blur_summary),
                    checked = appearance.progressiveBlurEnabled && isBlurSupported,
                    enabled = isBlurSupported,
                    onCheckedChange = { enabled ->
                        update { current -> current.copy(progressiveBlurEnabled = enabled) }
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.appearance_density_scale),
                    summary = stringResource(R.string.appearance_density_scale_summary),
                    endActions = {
                        Text(
                            text = formatDensityScalePercent(densityScaleDraft),
                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    },
                    bottomAction = {
                        // 拖动中只更新页内草稿，松手后再提交持久化，避免滑动期间高频触发全局密度重组。
                        Slider(
                            value = densityScaleDraft.coerceIn(MIN_DENSITY_PERCENT, MAX_DENSITY_PERCENT),
                            onValueChange = { value -> densityScaleDraft = value },
                            modifier = Modifier.fillMaxWidth(),
                            valueRange = MIN_DENSITY_PERCENT..MAX_DENSITY_PERCENT,
                            onValueChangeFinished = { commitDensityScale(densityScaleDraft) },
                            showKeyPoints = true,
                            keyPoints = DENSITY_KEY_POINTS,
                            magnetThreshold = 0.01f,
                            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                        )
                    },
                    onClick = ::openDensityScaleDialog,
                    holdDownState = showDensityScaleDialog,
                )
                ArrowPreference(
                    title = stringResource(R.string.app_icon_settings_title),
                    summary = stringResource(R.string.app_icon_entry_summary),
                    onClick = onOpenAppIconSettings,
                )
                SwitchPreference(
                    title = stringResource(R.string.appearance_liquid_glass_chrome),
                    summary = stringResource(R.string.appearance_liquid_glass_chrome_summary),
                    checked = appearance.chatChromeStyle == ChatChromeStyle.LIQUID_GLASS,
                    onCheckedChange = { enabled ->
                        update { current ->
                            current.copy(
                                chatChromeStyle = if (enabled) ChatChromeStyle.LIQUID_GLASS else ChatChromeStyle.FLAT_MINIMAL,
                            )
                        }
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.appearance_enter_to_send),
                    summary = stringResource(R.string.appearance_enter_to_send_summary),
                    checked = appearance.enterToSendEnabled,
                    onCheckedChange = { enabled -> update { current -> current.copy(enterToSendEnabled = enabled) } },
                )
                SwitchPreference(
                    title = stringResource(R.string.appearance_show_message_timestamp),
                    summary = stringResource(R.string.appearance_show_message_timestamp_summary),
                    checked = appearance.showMessageTimestamp,
                    onCheckedChange = { enabled -> update { current -> current.copy(showMessageTimestamp = enabled) } },
                )
            }
        }

        item(key = "appearance_empty_suggestions") {
            SmallTitle(text = stringResource(R.string.appearance_group_empty_suggestions))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                val backdrop = currentGlassOverlayBackdrop()
                val suggestionModes = EmptyStateSuggestionMode.entries
                val suggestionModeLabels = listOf(
                    stringResource(R.string.appearance_empty_suggestions_smart),
                    stringResource(R.string.appearance_empty_suggestions_custom),
                    stringResource(R.string.appearance_empty_suggestions_hidden),
                )
                GlassDropdownPreference(
                    title = stringResource(R.string.appearance_empty_suggestions_mode),
                    summary = stringResource(R.string.appearance_empty_suggestions_mode_summary),
                    items = suggestionModeLabels,
                    selectedIndex = appearance.emptyStateSuggestionMode.ordinal,
                    backdrop = backdrop,
                    onSelectedIndexChange = { idx ->
                        suggestionModes.getOrNull(idx)?.let { mode ->
                            update { current -> current.copy(emptyStateSuggestionMode = mode) }
                        }
                    },
                )
                if (appearance.emptyStateSuggestionMode == EmptyStateSuggestionMode.HIDDEN) {
                    SwitchPreference(
                        title = stringResource(R.string.appearance_hide_empty_greeting),
                        summary = stringResource(R.string.appearance_hide_empty_greeting_summary),
                        checked = appearance.hideEmptyStateGreeting,
                        onCheckedChange = { enabled ->
                            update { current -> current.copy(hideEmptyStateGreeting = enabled) }
                        },
                    )
                }
                if (appearance.emptyStateSuggestionMode == EmptyStateSuggestionMode.CUSTOM) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        appearance.customQuickPrompts.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                                    .clickable {
                                        editingPrompt = item
                                        showPromptEditor = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Medium),
                                        color = MiuixTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = item.prompt,
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            update { current ->
                                                current.copy(
                                                    customQuickPrompts = current.customQuickPrompts.filterNot { it.id == item.id },
                                                )
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = stringResource(R.string.action_delete),
                                        modifier = Modifier.size(18.dp),
                                        tint = MiuixTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        if (appearance.customQuickPrompts.size < 6) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.10f))
                                    .clickable {
                                        editingPrompt = null
                                        showPromptEditor = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        R.string.appearance_custom_prompt_add,
                                        appearance.customQuickPrompts.size,
                                    ),
                                    style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Medium),
                                    color = MiuixTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "appearance_navigation") {
            SmallTitle(text = stringResource(R.string.appearance_group_navigation))
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SwitchPreference(
                    title = stringResource(R.string.appearance_swipe_dismiss),
                    summary = stringResource(R.string.appearance_swipe_dismiss_summary),
                    checked = appearance.swipeDismissEnabled,
                    onCheckedChange = { enabled ->
                        update { current -> current.copy(swipeDismissEnabled = enabled) }
                    },
                )
                SwitchPreference(
                    title = stringResource(R.string.appearance_predictive_back),
                    summary = stringResource(R.string.appearance_predictive_back_summary),
                    checked = appearance.predictiveBackEnabled,
                    onCheckedChange = { enabled ->
                        update { current -> current.copy(predictiveBackEnabled = enabled) }
                    },
                )
            }
        }
    }
}

@Composable
private fun DensityScaleDialog(
    show: Boolean,
    textState: TextFieldState,
    currentPercent: () -> Float,
    onDismiss: () -> Unit,
    onConfirm: (Float) -> Unit,
) {
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.appearance_density_scale),
        summary = stringResource(R.string.appearance_density_scale_summary),
        onDismissRequest = onDismiss,
    ) {
        GlassTextField(
            state = textState,
            modifier = Modifier.fillMaxWidth(),
            inputTransformation = DigitsOnlyTransformation.maxLengthReject(3),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            trailingIcon = {
                Text(
                    text = "%",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            },
        )
        Spacer(Modifier.height(12.dp))
        DialogActions(
            confirmText = stringResource(R.string.action_confirm),
            onCancel = onDismiss,
            onConfirm = {
                val percent = textState.text.toString().toIntOrNull()?.toFloat() ?: currentPercent()
                onConfirm(percent)
            },
        )
    }
}

@Composable
private fun ThemeModePreview(
    title: String,
    appearance: AppearanceSettings,
    dark: Boolean,
    wide: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryColor = MiuixTheme.colorScheme.primary
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) primaryColor else primaryColor.copy(alpha = 0f),
        animationSpec = tween(durationMillis = 180),
        label = "themePreviewBorder",
    )
    val labelColor by animateColorAsState(
        targetValue = if (isSelected) primaryColor else MiuixTheme.colorScheme.onSurfaceSecondary,
        animationSpec = tween(durationMillis = 180),
        label = "themePreviewLabel",
    )
    Card(
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.RadioButton
            selected = isSelected
        },
        cornerRadius = 26.dp,
        insideMargin = PaddingValues(vertical = 6.dp),
        colors = CardDefaults.defaultColors(color = Color.Transparent),
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .squircleBorder(
                    width = 3.dp,
                    color = borderColor,
                    cornerRadius = 26.dp,
                )
                .padding(6.dp),
        ) {
            val monetColors = if (appearance.monetEnabled) {
                rememberAppearanceThemeColors(appearance = appearance, isDark = dark)
            } else {
                null
            }
            ThemeModeIllustration(
                dark = dark,
                wide = wide,
                monetColors = monetColors,
            )
        }
        Text(
            text = title,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            color = labelColor,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ThemeModeIllustration(
    dark: Boolean,
    wide: Boolean,
    monetColors: Colors?,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(if (wide) 2f else 1f)
            .squircleClip(20.dp),
    ) {
        if (monetColors != null) {
            drawRect(color = monetColors.background)
        } else {
            drawRect(brush = Brush.verticalGradient(DEFAULT_ILLUSTRATION_GRADIENT))
        }
        val illustrationWidth = size.width * if (wide) 0.7f else 1f
        val start = (size.width - illustrationWidth) / 2f
        val unitX = illustrationWidth / 680f
        val unitY = size.height / 680f
        val cornerUnit = minOf(unitX, unitY)
        val defaultPanelColor = if (dark) Color.Black.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.2f)
        val defaultLineColor = if (dark) Color.White.copy(alpha = 0.35f) else Color(0xFF285ABC).copy(alpha = 0.6f)
        for (index in 0..1) {
            val top = 148f + 208f * index
            val containerColor = when {
                monetColors == null -> defaultPanelColor
                index == 0 -> monetColors.secondaryContainerVariant
                else -> monetColors.surfaceContainer
            }
            val contentColor = when {
                monetColors == null -> defaultLineColor
                index == 0 -> monetColors.onSecondaryContainerVariant
                else -> monetColors.onSurfaceContainer
            }
            drawRoundRect(
                color = containerColor,
                topLeft = Offset(start + 48f * unitX, top * unitY),
                size = Size(584f * unitX, 176f * unitY),
                cornerRadius = CornerRadius(44f * cornerUnit),
            )
            for ((offset, width) in listOf(52f to 460f, 100f to 312f)) {
                drawRoundRect(
                    color = contentColor,
                    topLeft = Offset(start + 112f * unitX, (top + offset) * unitY),
                    size = Size(width * unitX, 24f * unitY),
                    cornerRadius = CornerRadius(12f * cornerUnit),
                )
            }
        }
    }
}

private val DigitsOnlyTransformation = InputTransformation {
    if (!asCharSequence().all { it.isDigit() }) revertAllChanges()
}

private fun formatDensityScalePercent(value: Float): String = "${value.roundToInt()}%"

@Composable
private fun EmptyStatePromptEditorDialog(
    show: Boolean,
    editingPrompt: CustomQuickPrompt?,
    onDismiss: () -> Unit,
    onSave: (title: String, prompt: String, sendImmediately: Boolean) -> Unit,
) {
    val titleState = remember(show, editingPrompt?.id) {
        TextFieldState(editingPrompt?.title.orEmpty())
    }
    val promptState = remember(show, editingPrompt?.id) {
        TextFieldState(editingPrompt?.prompt.orEmpty())
    }
    var sendImmediately by remember(show, editingPrompt?.id) {
        mutableStateOf(editingPrompt?.sendImmediately ?: false)
    }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(
            if (editingPrompt == null) R.string.appearance_custom_prompt_new_title
            else R.string.appearance_custom_prompt_edit_title,
        ),
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassTextField(
                state = titleState,
                lineLimits = TextFieldLineLimits.SingleLine,
                label = stringResource(R.string.appearance_custom_prompt_title_hint),
                modifier = Modifier.fillMaxWidth(),
            )
            GlassTextField(
                state = promptState,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 5),
                label = stringResource(R.string.appearance_custom_prompt_body_hint),
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchPreference(
                title = stringResource(R.string.appearance_custom_prompt_send_immediately),
                summary = stringResource(R.string.appearance_custom_prompt_send_immediately_summary),
                checked = sendImmediately,
                onCheckedChange = { sendImmediately = it },
            )
            DialogActions(
                confirmText = stringResource(R.string.action_save),
                confirmEnabled = titleState.text.isNotBlank() && promptState.text.isNotBlank(),
                onCancel = onDismiss,
                onConfirm = {
                    val cleanTitle = titleState.text.toString().trim()
                    val cleanPrompt = promptState.text.toString().trim()
                    if (cleanTitle.isNotEmpty() && cleanPrompt.isNotEmpty()) {
                        onSave(cleanTitle, cleanPrompt, sendImmediately)
                    }
                },
            )
        }
    }
}
