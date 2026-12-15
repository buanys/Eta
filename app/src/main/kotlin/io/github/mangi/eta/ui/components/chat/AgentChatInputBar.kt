package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.ChatChromeStyle
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import io.github.mangi.eta.agent.overlay.ui.rememberAgentOverlaySurfaceStyle
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.markdown.EditorialLineHeightStyle
import io.github.mangi.eta.ui.model.AgentContextUsageUi
import io.github.mangi.eta.ui.model.PendingFileReferenceUi
import io.github.mangi.eta.ui.model.PendingImageUi
import io.github.mangi.eta.ui.model.QueuedMessageUi
import io.github.mangi.eta.ui.model.QuotedMessageUi
import io.github.mangi.eta.ui.components.SpeechDictationButton
import io.github.mangi.eta.ui.components.SpeechInputFeedback
import io.github.mangi.eta.ui.components.rememberSpeechInput
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Send
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.LocalChatImagePreviewer
import io.github.mangi.eta.ui.components.LocalRoleplayChat
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.TopLayer
import io.github.mangi.eta.ui.components.color
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.label
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

private val SendButtonVisualSize = ChatInputActionIconSize
private val SendIconSize = 16.dp
private val StopIconSize = 13.dp

/**
 * Agent 输入器始终保持同一空间结构，聚焦、输入和执行过程只改变状态，不搬动操作入口。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AgentChatInputBar(
    input: String,
    isCompacting: Boolean,
    contextUsage: AgentContextUsageUi,
    showContextUsage: Boolean,
    isStreaming: Boolean,
    reasoningEffort: ReasoningEffort,
    availableReasoningEfforts: List<ReasoningEffort>,
    pendingImages: List<PendingImageUi>,
    pendingFileReferences: List<PendingFileReferenceUi>,
    queuedMessages: List<QueuedMessageUi> = emptyList(),
    inputSyncVersion: Int = 0,
    focusInputOnSync: Boolean = true,
    quotedMessage: QuotedMessageUi? = null,
    onClearQuotedMessage: () -> Unit = {},
    isEditingMessage: Boolean,
    editHasLaterTurns: Boolean,
    preserveFollowingMessages: Boolean,
    onReasoningEffortChange: (ReasoningEffort) -> Unit,
    onCompactContext: () -> Unit,
    canCompactContext: Boolean,
    onSubmit: (String) -> Unit,
    onInterruptAndSubmit: (String) -> Unit = onSubmit,
    onSteerQueuedMessage: (String) -> Unit = {},
    onRecallQueuedMessage: (String, String) -> Unit = { _, _ -> },
    onRemoveQueuedMessage: (String) -> Unit = {},
    onStop: () -> Unit,
    onAttachImage: (String) -> Unit,
    onRemoveImage: (String) -> Unit,
    onAttachFiles: (List<String>) -> Unit,
    onAttachFolder: (String) -> Unit,
    onAttachFilePath: (String) -> Unit,
    onRemoveFileReference: (String) -> Unit,
    onCancelMessageEdit: () -> Unit,
    glassBackdrop: Backdrop? = null,
    placeholderOverride: String? = null,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val hapticFeedback = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    val textFieldState = rememberTextFieldState(initialText = input)
    val speechSettings by remember { SpeechSettingsRepository.settingsFlow() }.collectAsStateWithLifecycle(initialValue = null)
    val recognitionEnabled = speechSettings?.recognitionEnabled == true
    val dictation = rememberSpeechInput(
        onHoldResult = { recognized ->
            val spoken = recognized.trim()
            if (spoken.isEmpty()) return@rememberSpeechInput
            val draft = textFieldState.text.toString()
            val toSubmit = if (draft.isBlank()) {
                spoken
            } else {
                textFieldState.edit {
                    val range = selection
                    replace(range.min, range.max, spoken)
                    selection = TextRange(range.min + spoken.length)
                }
                textFieldState.text.toString().trim()
            }
            textFieldState.clearText()
            onSubmit(toSubmit)
        },
        onResult = { recognized ->
            textFieldState.edit {
                val range = selection
                replace(range.min, range.max, recognized)
                selection = TextRange(range.min + recognized.length)
            }
        },
    )
    val dictationState by dictation.state.collectAsStateWithLifecycle()
    var holdCancelling by remember { mutableStateOf(false) }
    val isHoldingSpeech =
        dictationState.active && dictationState.holdToTalk &&
            dictationState.phase != io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase.RECOGNIZING
    LaunchedEffect(isHoldingSpeech) {
        if (!isHoldingSpeech) holdCancelling = false
    }
    LaunchedEffect(isEditingMessage, recognitionEnabled) { dictation.cancel() }
    var wasEditingMessage by remember { mutableStateOf(isEditingMessage) }
    var syncedVersion by remember { mutableIntStateOf(inputSyncVersion) }
    val canSend = textFieldState.text.isNotBlank() ||
        pendingImages.isNotEmpty() ||
        pendingFileReferences.isNotEmpty()
    val appearance = LocalAppearanceSettings.current
    val enterToSend = appearance.enterToSendEnabled
    val isLiquidGlass = appearance.chatChromeStyle == ChatChromeStyle.LIQUID_GLASS
    val overlaySurfaceStyle = rememberAgentOverlaySurfaceStyle()
    val submitDraftFromKeyboard: () -> Unit = {
        if (canSend && !isCompacting) {
            dictation.cancel()
            val submittedText = textFieldState.text.toString()
            textFieldState.clearText()
            if (isStreaming) {
                onInterruptAndSubmit(submittedText)
            } else {
                onSubmit(submittedText)
            }
        }
    }

    /** 思考强度面板是否浮在输入框上方。只浮一层，输入框本身不动。 */
    var thinkingSliderOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isStreaming, isEditingMessage, availableReasoningEfforts) {
        if (isStreaming || isEditingMessage || availableReasoningEfforts.size < 2) {
            thinkingSliderOpen = false
        }
    }

    LaunchedEffect(isEditingMessage, inputSyncVersion) {
        // 编辑态与排队消息撤回由外部业务状态驱动；普通输入只保留在本地，避免每个字符把聊天舞台
        // 的消息流、滚动和 Markdown 一起带入重组。
        val versionChanged = inputSyncVersion != syncedVersion
        if (isEditingMessage || wasEditingMessage || versionChanged) {
            textFieldState.setTextAndPlaceCursorAtEnd(input)
        }
        if (isEditingMessage || (versionChanged && focusInputOnSync && (input.isNotEmpty() || quotedMessage != null))) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
        wasEditingMessage = isEditingMessage
        syncedVersion = inputSyncVersion
    }

    Column(
        modifier = modifier
            .fillMaxWidth(),
    ) {
        if (recognitionEnabled) SpeechInputFeedback(dictation, holdCancelling = holdCancelling)
        AnimatedVisibility(
            visible = quotedMessage != null && !isEditingMessage,
            enter = fadeIn(tween(160)) + expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                expandFrom = Alignment.Bottom,
            ),
            exit = fadeOut(tween(100)) + shrinkVertically(tween(140)),
        ) {
            quotedMessage?.let { quote ->
                QuotedMessageBar(
                    quote = quote,
                    onClear = onClearQuotedMessage,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = queuedMessages.isNotEmpty(),
            enter = fadeIn(tween(160)) + expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                expandFrom = Alignment.Bottom,
            ),
            exit = fadeOut(tween(100)) + shrinkVertically(tween(150)),
        ) {
            AgentChatQueueStrip(
                queuedMessages = queuedMessages,
                isStreaming = isStreaming,
                onSteer = onSteerQueuedMessage,
                onRecall = { id -> onRecallQueuedMessage(id, textFieldState.text.toString()) },
                onRemove = onRemoveQueuedMessage,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        AnimatedVisibility(
            visible = pendingFileReferences.isNotEmpty(),
            enter = fadeIn(tween(180)) + expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                expandFrom = Alignment.Bottom,
            ),
            exit = fadeOut(tween(120)) + shrinkVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
                shrinkTowards = Alignment.Bottom,
            ),
        ) {
            PendingFileReferenceStrip(
                references = pendingFileReferences,
                onRemoveReference = onRemoveFileReference,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = pendingImages.isNotEmpty(),
            enter = fadeIn(tween(180)) + expandVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                expandFrom = Alignment.Bottom,
            ),
            exit = fadeOut(tween(120)) + shrinkVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
                shrinkTowards = Alignment.Bottom,
            ),
        ) {
            PendingImageStrip(
                images = pendingImages,
                onRemoveImage = onRemoveImage,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = isEditingMessage,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(100)) + shrinkVertically(tween(140)),
        ) {
            Text(
                text = if (preserveFollowingMessages) {
                    stringResource(R.string.chat_edit_preserve_following)
                } else if (editHasLaterTurns) {
                    stringResource(R.string.chat_edit_replace_later)
                } else {
                    stringResource(R.string.chat_edit_replace_message)
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                // 与输入框内正文同一起点（容器 10dp + 文本 8dp）。
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
            )
        }

        val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
        val inputBg = if (!isDark && MiuixTheme.colorScheme.surfaceContainer == MiuixTheme.colorScheme.surface) {
            Color(0xFFF5F6F8)
        } else {
            MiuixTheme.colorScheme.surfaceContainer
        }
        val defaultInputBorderColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.5f)
        val inputBorderColor by animateColorAsState(
            targetValue = when {
                isHoldingSpeech && holdCancelling -> StatusError.copy(alpha = 0.45f)
                isHoldingSpeech -> MiuixTheme.colorScheme.primary.copy(alpha = 0.38f)
                else -> defaultInputBorderColor
            },
            animationSpec = tween(durationMillis = 180),
            label = "input_container_border",
        )
        val inputBorderWidth by animateDpAsState(
            targetValue = if (isHoldingSpeech) 1.dp else 0.5.dp,
            animationSpec = tween(durationMillis = 160),
            label = "input_container_border_width",
        )
        val inputShape = remember { GlassShape(24.dp) }
        var inputContainerTopPx by remember { mutableFloatStateOf(0f) }
        var inputContainerHeightPx by remember { mutableFloatStateOf(0f) }
        var inputContainerWidthPx by remember { mutableFloatStateOf(0f) }
        val density = LocalDensity.current
        val windowWidthDp = with(density) {
            LocalWindowInfo.current.containerSize.width.toDp()
        }
        // 面板本该和输入框同尺寸，但实测值在重启、切页、侧栏伸缩这些时刻可能是 0 或旧值——
        // 那种值一旦用上去，弹窗会被压成一条缝，看着就像点了没反应。所以下面都带最小值兜底。
        val thinkingPanelHeight = remember(inputContainerHeightPx) {
            with(density) {
                if (inputContainerHeightPx > 0f) inputContainerHeightPx.toDp() else 86.dp
            }.coerceIn(84.dp, 140.dp)
        }
        val thinkingPanelWidth = remember(inputContainerWidthPx, windowWidthDp) {
            with(density) {
                if (inputContainerWidthPx > 0f) inputContainerWidthPx.toDp() else 340.dp
            }.coerceIn(240.dp, (windowWidthDp - 20.dp).coerceAtLeast(240.dp))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow()
                    inputContainerTopPx = bounds.top
                    inputContainerHeightPx = bounds.height
                    inputContainerWidthPx = bounds.width
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassPanel(
                        backdrop = glassBackdrop,
                        shape = inputShape,
                        style = GlassDefaults.style(isDark),
                        material = GlassMaterials.puredThinGlass(isDark),
                        stroke = GlassEdgeStrokes.forTheme(
                            isDark = isDark,
                            light = GlassEdgeStrokes.SmallLight,
                            dark = GlassEdgeStrokes.SmallDark,
                        ),
                        shadow = GlassShadows.Regular,
                        shading = false,
                        fallback = Modifier
                            .squircleSurface(
                                color = inputBg,
                                cornerRadius = 24.dp,
                            )
                            .squircleBorder(
                                width = inputBorderWidth,
                                color = inputBorderColor,
                                cornerRadius = 24.dp,
                            ),
                    )
                    .then(
                        if (isLiquidGlass) {
                            Modifier.border(
                                width = overlaySurfaceStyle.capsuleBorderWidth,
                                brush = overlaySurfaceStyle.capsuleBorderBrush,
                                shape = inputShape,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        if (isHoldingSpeech && glassBackdrop != null && isRuntimeShaderSupported()) {
                            Modifier.border(inputBorderWidth, inputBorderColor, inputShape)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 36.dp)
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                        // 滑块面板开着时点输入区就收起：只旁观不消费，光标和键盘照常
                        .pointerInput(thinkingSliderOpen) {
                            if (!thinkingSliderOpen) return@pointerInput
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.type == PointerEventType.Press) {
                                        thinkingSliderOpen = false
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.TopStart,
                ) {
                    // 占位文字与输入正文共用同一行高，首字输入时基线不跳动。
                    val inputTextStyle = MiuixTheme.textStyles.body1.copy(
                        lineHeight = 22.sp,
                        lineHeightStyle = EditorialLineHeightStyle,
                    )
                    val character = LocalRoleplayChat.current
                    if (textFieldState.text.isBlank()) {
                        val hintColor by animateColorAsState(
                            targetValue = when {
                                isHoldingSpeech && holdCancelling -> StatusError
                                isHoldingSpeech -> MiuixTheme.colorScheme.primary
                                else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                            },
                            animationSpec = tween(durationMillis = 150),
                            label = "input_hint_color",
                        )
                        Text(
                            text = when {
                                isHoldingSpeech && holdCancelling ->
                                    stringResource(R.string.speech_hold_release_to_cancel)
                                isHoldingSpeech -> stringResource(R.string.voice_release_to_send)
                                // 角色对话的占位文字跟随角色，避免“交给 Eta”打断沉浸感。
                                character != null && isStreaming ->
                                    stringResource(R.string.chat_character_typing, character.characterName)
                                character != null -> stringResource(R.string.chat_character_input_hint, character.characterName)
                                isStreaming -> stringResource(R.string.chat_eta_working)
                                !placeholderOverride.isNullOrBlank() -> placeholderOverride
                                else -> stringResource(R.string.chat_input_hint)
                            },
                            style = inputTextStyle,
                            color = hintColor,
                        )
                    }
                    BasicTextField(
                        state = textFieldState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onPreviewKeyEvent { keyEvent ->
                                if (enterToSend &&
                                    keyEvent.type == KeyEventType.KeyDown &&
                                    (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) &&
                                    !keyEvent.isShiftPressed &&
                                    !keyEvent.isCtrlPressed &&
                                    !keyEvent.isAltPressed
                                ) {
                                    submitDraftFromKeyboard()
                                    true
                                } else {
                                    false
                                }
                            },
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (enterToSend) ImeAction.Send else ImeAction.Default,
                        ),
                        onKeyboardAction = if (enterToSend) {
                            KeyboardActionHandler { submitDraftFromKeyboard() }
                        } else {
                            null
                        },
                        textStyle = inputTextStyle.copy(color = MiuixTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                        lineLimits = TextFieldLineLimits.MultiLine(
                            minHeightInLines = 1,
                            maxHeightInLines = 6,
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                        if (isEditingMessage) {
                            IconButton(
                                onClick = onCancelMessageEdit,
                                minWidth = ChatInputActionSize,
                                minHeight = ChatInputActionSize,
                            ) {
                                Icon(
                                    painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1),
                                    contentDescription = stringResource(R.string.ui_cancel_edit_c698df),
                                    modifier = Modifier.size(ChatInputActionIconSize),
                                    tint = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                        } else {
                            AgentAttachmentPickerButton(
                                glassBackdrop = glassBackdrop,
                                inputContainerTopPx = inputContainerTopPx,
                                onAttachImage = onAttachImage,
                                onAttachFiles = onAttachFiles,
                                onAttachFolder = onAttachFolder,
                                onAttachFilePath = onAttachFilePath,
                            )

                            Spacer(modifier = Modifier.width(2.dp))

                            if (availableReasoningEfforts.isNotEmpty()) {
                                ThinkingEffortSelector(
                                    effort = reasoningEffort,
                                    options = availableReasoningEfforts,
                                    enabled = !isStreaming && availableReasoningEfforts.size > 1,
                                    open = thinkingSliderOpen,
                                    width = thinkingPanelWidth,
                                    height = thinkingPanelHeight,
                                    inputContainerTopPx = inputContainerTopPx,
                                    glassBackdrop = glassBackdrop,
                                    onOpenChange = { thinkingSliderOpen = it },
                                    onEffortChange = onReasoningEffortChange,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        if (showContextUsage && contextUsage.contextTokens != null) {
                            AgentContextUsageButton(
                                usage = contextUsage,
                                inputContainerTopPx = inputContainerTopPx,
                                onCompact = onCompactContext,
                                canCompact = canCompactContext && !isStreaming,
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                        }

                        if (recognitionEnabled) {
                            SpeechDictationButton(
                                controller = dictation,
                                enabled = !isCompacting,
                                holdCancelling = holdCancelling,
                                onHoldCancellingChange = { holdCancelling = it },
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                        }

                        val showStreamingSend = isStreaming && !isCompacting && canSend
                        val submitCurrentDraft: (Boolean) -> Unit = { interrupt ->
                            if (canSend) {
                                dictation.cancel()
                                val submittedText = textFieldState.text.toString()
                                textFieldState.clearText()
                                if (interrupt) {
                                    onInterruptAndSubmit(submittedText)
                                } else {
                                    onSubmit(submittedText)
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showStreamingSend,
                            enter = fadeIn(tween(140)) + scaleIn(tween(160), initialScale = 0.78f) + expandHorizontally(tween(160)),
                            exit = fadeOut(tween(100)) + scaleOut(tween(120), targetScale = 0.78f) + shrinkHorizontally(tween(140)),
                        ) {
                            IconButton(
                                onClick = onStop,
                                minWidth = ChatInputActionSize,
                                minHeight = ChatInputActionSize,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(SendButtonVisualSize)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1),
                                        contentDescription = stringResource(R.string.chat_stop),
                                        modifier = Modifier.size(StopIconSize),
                                        tint = MiuixTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        val showPrimaryStop = isStreaming && !showStreamingSend
                        val sendCircleSize = 32.dp
                        val ink = MiuixTheme.colorScheme.onSurface.copy(alpha = 1f)
                        val sendButtonColor by animateColorAsState(
                            targetValue = when {
                                showPrimaryStop -> MiuixTheme.colorScheme.onSurface
                                canSend -> MiuixTheme.colorScheme.primary
                                else -> ink.copy(alpha = if (isDark) 0.10f else 0.06f)
                            },
                            animationSpec = tween(durationMillis = 160),
                            label = "send_button_color",
                        )
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    enabled = isStreaming || canSend,
                                    onClick = {
                                        if (showPrimaryStop) {
                                            onStop()
                                        } else {
                                            submitCurrentDraft(false)
                                        }
                                    },
                                    onLongClick = if (showStreamingSend) {
                                        {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                            submitCurrentDraft(true)
                                        }
                                    } else {
                                        null
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(sendCircleSize)
                                    .clip(CircleShape)
                                    .background(sendButtonColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                AnimatedContent(
                                    targetState = showPrimaryStop,
                                    transitionSpec = {
                                        (fadeIn(tween(130)) + scaleIn(tween(160), initialScale = 0.72f))
                                            .togetherWith(
                                                fadeOut(tween(90)) +
                                                    scaleOut(tween(110), targetScale = 0.72f)
                                            )
                                    },
                                    label = "send_stop_icon",
                                ) { stopIcon ->
                                    Icon(
                                        painter = rememberSymbolPainter(
                                            if (stopIcon) {
                                                MiuixIcons.Symbol.Close1
                                            } else {
                                                MiuixIcons.Symbol.Send
                                            },
                                        ),
                                        contentDescription = when {
                                            stopIcon -> stringResource(R.string.chat_stop)
                                            isEditingMessage && preserveFollowingMessages -> stringResource(R.string.chat_save_message)
                                            else -> stringResource(R.string.chat_send)
                                        },
                                        modifier = Modifier.size(if (stopIcon) 15.dp else 17.dp),
                                        tint = when {
                                            stopIcon -> MiuixTheme.colorScheme.surface
                                            canSend -> MiuixTheme.colorScheme.onPrimary
                                            else -> MiuixTheme.colorScheme.disabledOnSurface
                                        },
                                    )
                                }
                            }
                        }
                }
            }
        }
    }

}

/**
 * 工具栏上的思考强度入口 + 展开出来的滑块面板。
 *
 * 展开走 `GlassTransformPopup`：胶囊原地升上去、拉成一块面板，
 * 和模型选择、用量统计同一套动效——不是面板凭空淡入。
 * 面板尺寸取输入框的实测边界，所以跟输入框齐边同高。
 */
@Composable
private fun ThinkingEffortSelector(
    effort: ReasoningEffort,
    options: List<ReasoningEffort>,
    enabled: Boolean,
    open: Boolean,
    width: Dp,
    height: Dp,
    inputContainerTopPx: Float,
    glassBackdrop: Backdrop?,
    onOpenChange: (Boolean) -> Unit,
    onEffortChange: (ReasoningEffort) -> Unit,
) {
    val anchor = rememberGlassPopupAnchor()
    val overlayBackdrop = currentGlassOverlayBackdrop() ?: glassBackdrop
    val density = LocalDensity.current
    var chipTopPx by remember { mutableFloatStateOf(0f) }
    var chipBottomPx by remember { mutableFloatStateOf(0f) }
    // 初值不能是 0：按 0 算出来的 gap 会把弹窗摆到错的位置，内容是能组合，
    // 但整块跑到屏幕外，看着就是「点了没反应」。面板高度本来就是我们给的定值，直接用。
    var measuredPopupHeightPx by remember(height) {
        mutableFloatStateOf(with(density) { height.toPx() })
    }
    // 供 TopLayer 宿主读取的可观察值，见下方 TopLayer 内的说明
    val openState = rememberUpdatedState(open)
    val enabledState = rememberUpdatedState(enabled)
    // 当前档位在色阶上的位置 -> 胶囊用的颜色与浓度
    val levelHeat = remember(options, effort) {
        val last = (options.size - 1).coerceAtLeast(1)
        val position = options.indexOf(effort).takeIf { it >= 0 } ?: 0
        position.toFloat() / last
    }
    val levelColor = remember(levelHeat) { thinkColor(levelHeat) }
    // 弹窗自己按「无 ime 的窗口底边」决定向上还是向下展开，底部这一排会算错方向，
    // 所以照输入栏其它弹窗的老办法：先把 gap 反推出来，让它停在输入框上方。
    val popupLayout = rememberInputBarPopupLayout(
        inputContainerTopPx = inputContainerTopPx,
        anchorTopPx = chipTopPx,
        anchorBottomPx = chipBottomPx,
        measuredHeightPx = measuredPopupHeightPx,
    )
    Box {
        ThinkingEffortChip(
            effort = effort,
            levelColor = levelColor,
            levelHeat = levelHeat,
            enabled = enabled,
            active = open,
            onClick = {
                // 再点一次收起：只认「打开」的话，一旦开着就再也关不掉
                onOpenChange(!open)
            },
            modifier = Modifier
                .glassPopupAnchor(anchor = anchor, cornerRadius = 15.dp)
                .onGloballyPositioned {
                    val bounds = it.boundsInWindow()
                    chipTopPx = bounds.top
                    chipBottomPx = bounds.bottom
                },
        )
        TopLayer {
            // 关键：open/enabled 必须在宿主作用域里读。
            // TopLayer 是把内容塞进条目的，宿主不会因为调用点的参数变化而失效，
            // 直接在 lambda 里捕获普通值的话，内容会一直停在旧值——表现就是「点了没反应」，
            // 直到别的原因（滚动、切页）碰巧让宿主重组一次才补上。
            val isOpen = openState.value
            val canOpen = enabledState.value
            LaunchedEffect(isOpen) {
            }
            GlassTransformPopup(
                show = isOpen && canOpen,
                onDismissRequest = { onOpenChange(false) },
                anchor = anchor,
                backdrop = overlayBackdrop,
                gap = popupLayout.gap,
                // 只设上限、不锁宽：宽度由内容自己决定（内容已经是定宽）。
                // 上限取「上方可用空间」和面板高度里大的那个，免得被压扁。
                sizing = GlassPopupSizing(
                    // 宽度必须锁成输入框那一条：弹窗默认有 maxWidth，不锁就只能拿到一个窄条。
                    minWidth = width,
                    maxWidth = width,
                    maxHeight = maxOf(popupLayout.maxHeight, height),
                ),
                // 内边距必须清零：弹窗默认会缩进一圈，粒子层就贴不到边缘，上下看出一截空白
                contentPadding = PaddingValues(0.dp),
                onMeasured = { measuredPopupHeightPx = it.height },
                anchorContent = {
                    ThinkingEffortChip(
                        effort = effort,
                        levelColor = levelColor,
                        levelHeat = levelHeat,
                        enabled = enabled,
                        active = true,
                        onClick = {},
                    )
                },
            ) {
                ThinkingSliderContent(
                    effort = effort,
                    options = options,
                    width = width,
                    height = height,
                    onEffortChange = onEffortChange,
                )
            }
        }
    }
}

/**
 * 工具栏上的思考强度入口：只显示当前档位，点开把滑块面板浮到输入框上方。
 *
 * 选择不在胶囊里做——档位要独占一排、要粗轨道，胶囊装不下。
 */
@Composable
private fun ThinkingEffortChip(
    effort: ReasoningEffort,
    levelColor: Color,
    levelHeat: Float,
    enabled: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val ink = colors.onSurface.copy(alpha = 1f)
    val on = effort != ReasoningEffort.OFF
    val strength = levelHeat.coerceIn(0f, 1f)

    // 图标吃满档位色，文字只带轻微色偏的近白，避免灌成实心彩色贴纸
    val iconColor by animateColorAsState(
        targetValue = if (on) {
            levelColor
        } else {
            ink.copy(alpha = if (isDark) 0.58f else 0.54f)
        },
        animationSpec = tween(durationMillis = 160),
        label = "thinking_icon",
    )
    val textColor by animateColorAsState(
        targetValue = if (on) {
            val neutralText = if (isDark) Color(0xFFF2F2F7) else colors.onSurface
            androidx.compose.ui.graphics.lerp(neutralText, levelColor, 0.22f + 0.18f * strength)
        } else {
            ink.copy(alpha = if (isDark) 0.58f else 0.54f)
        },
        animationSpec = tween(durationMillis = 160),
        label = "thinking_text",
    )
    // 底色压在 10% 以内，保持和旁边控件同一层暗半透玻璃质感
    val bgColor by animateColorAsState(
        targetValue = if (on) {
            if (isDark) {
                val base = Color(0xFF141418).copy(alpha = 0.55f)
                androidx.compose.ui.graphics.lerp(
                    base,
                    levelColor.copy(alpha = if (active) 0.14f else 0.09f),
                    0.35f + 0.45f * strength,
                )
            } else {
                levelColor.copy(alpha = if (active) 0.10f else 0.06f)
            }
        } else {
            ink.copy(alpha = if (isDark) 0.055f else 0.038f)
        },
        animationSpec = tween(durationMillis = 160),
        label = "thinking_bg",
    )
    // 边框不做均匀一圈：左上角受光最亮，往右下角自然隐进玻璃底色里
    val borderBrush = if (on) {
        val boost = if (active) 0.12f else 0f
        Brush.linearGradient(
            colors = listOf(
                levelColor.copy(alpha = (0.36f + 0.52f * strength + boost).coerceAtMost(0.95f)),
                levelColor.copy(alpha = (0.14f + 0.20f * strength + boost * 0.5f).coerceAtMost(0.55f)),
                ink.copy(alpha = if (isDark) 0.06f else 0.045f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                ink.copy(alpha = if (isDark) 0.12f else 0.075f),
                ink.copy(alpha = if (isDark) 0.06f else 0.04f),
            ),
        )
    }
    val label = effortLabel(effort)
    val accessibilityLabel = stringResource(R.string.chat_reasoning_effort, effort.displayName)

    // 最高档：一缕细高光沿着上边缘玻璃棱边滑过
    var sheenPhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(strength) {
        if (strength < 0.999f) return@LaunchedEffect
        val periodNanos = 2_800_000_000L
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            sheenPhase = ((now - start) % periodNanos) / periodNanos.toFloat()
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(30.dp)
            .alpha(if (enabled) 1f else 0.55f)
            .clip(CircleShape)
            .background(bgColor)
            .border(0.85.dp, borderBrush, CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = accessibilityLabel },
    ) {
        if (on) {
            Canvas(modifier = Modifier.matchParentSize()) {
                // 图标背后的同色径向光晕：只散到文字一带就收住，不把胶囊灌满
                val iconCenterX = 17.25.dp.toPx()
                val centerY = size.height / 2f
                val glowRadius = 22.dp.toPx() + 8.dp.toPx() * strength
                val glowAlpha = if (active) {
                    0.26f + 0.28f * strength
                } else {
                    0.18f + 0.24f * strength
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            levelColor.copy(alpha = glowAlpha),
                            levelColor.copy(alpha = glowAlpha * 0.25f),
                            Color.Transparent,
                        ),
                        center = Offset(iconCenterX, centerY),
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = Offset(iconCenterX, centerY),
                )
                // Max 档：一缕细高光沿上半圈棱边滑过
                if (strength >= 0.999f) {
                    val bandWidth = size.width * 0.55f
                    val sweepX = -bandWidth * 0.5f + (size.width + bandWidth) * ((sheenPhase * 1.35f) % 1f)
                    val corner = CornerRadius(size.height / 2f, size.height / 2f)
                    val strokePx = 1.2.dp.toPx()
                    clipRect(bottom = size.height * 0.52f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    levelColor.copy(alpha = 0.25f),
                                    Color.White.copy(alpha = 0.80f),
                                    levelColor.copy(alpha = 0.25f),
                                    Color.Transparent,
                                ),
                                startX = sweepX - bandWidth / 2f,
                                endX = sweepX + bandWidth / 2f,
                            ),
                            topLeft = Offset(strokePx / 2f, strokePx / 2f),
                            size = Size(size.width - strokePx, size.height - strokePx),
                            cornerRadius = corner,
                            style = Stroke(width = strokePx),
                            blendMode = BlendMode.Plus,
                        )
                    }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp),
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_atom),
                contentDescription = null,
                modifier = Modifier.size(14.5.dp),
                tint = iconColor,
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MiuixTheme.textStyles.footnote1.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = textColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun effortLabel(effort: ReasoningEffort): String = when (effort) {
    ReasoningEffort.OFF -> stringResource(R.string.reasoning_chip_off)
    ReasoningEffort.DEFAULT -> stringResource(R.string.reasoning_chip_default)
    else -> effort.displayName
}

/** 轨道画布高：轨道居中，上下都要留出空间——上面是粒子往上飘的行程，下面是推子探出的边。 */
private val ThinkingTrackCanvasHeight = 52.dp
private val ThinkingTrackHeight = 22.dp
/** 面板外那套点阵的格距：轨道内是 4~6dp，外面用 8dp，粗一档才看得出是两层。 */
private val ThinkingOuterStep = 8.dp

/** 方形推子边长；行程 = 轨道宽 - 它，所以推子越大，两端的档位越往里收。 */
private val ThinkingThumbSize = 24.dp


/**
 * 思考强度面板的内容：一条粗轨道、一根推子、每个档位名压在节点下面。
 *
 * 面板的毛玻璃由 `GlassTransformPopup` 提供——它能让胶囊原地展开成这块面板，
 * 所以这里只画内容，不再自带背景，否则会套两层。
 * 档位多于四个时只标首、尾、当前，其余留空——字挤在一起谁也不好看。
 */
@Composable
private fun ThinkingSliderContent(
    effort: ReasoningEffort,
    options: List<ReasoningEffort>,
    width: Dp,
    height: Dp,
    onEffortChange: (ReasoningEffort) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val ink = colors.onSurface.copy(alpha = 1f)
    val isDark = colors.surface.luminance() < 0.5f
    val density = LocalDensity.current
    val count = options.size.coerceAtLeast(1)
    val lastIndex = (count - 1).coerceAtLeast(1)
    val index = remember(options, effort) {
        options.indexOf(effort).takeIf { it >= 0 } ?: 0
    }
    val targetFraction = if (count > 1) index.toFloat() / lastIndex else 0f

    // 推子位置只有一个来源：拖动值 → 松手落点 → 已确定档位，按优先级取第一个可用的。
    // 之前是三条状态互相写，松手瞬间会先被旧的 targetFraction 拉回去，再跳回来，就是那个「弹」。
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // 松手落点：等父状态更新到同一档位后再释放，中间不闪回旧位置
    var pendingFraction by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(targetFraction, pendingFraction) {
        val pending = pendingFraction
        if (pending != null && abs(pending - targetFraction) < 0.001f) {
            pendingFraction = null
        }
    }

    val displayFraction = dragFraction ?: pendingFraction ?: targetFraction
    val displayIndex = remember(displayFraction, lastIndex) {
        (displayFraction * lastIndex).roundToInt().coerceIn(0, lastIndex)
    }

    val haptic = LocalHapticFeedback.current
    val accessibilityLabel = stringResource(R.string.chat_reasoning_effort, effort.displayName)
    // 每档一个色阶色，标签直接用它，和轨道/推子同一套配色
    val levelColors = remember(count, lastIndex) {
        options.indices.map { thinkColor(it.toFloat() / lastIndex) }
    }
    val latestOptions = rememberUpdatedState(options)
    val latestIndex = rememberUpdatedState(index)
    val latestChange = rememberUpdatedState(onEffortChange)
    val gesture = remember { SliderGesture() }

    fun fractionAt(x: Float, trackWidth: Float): Float {
        // 推子中心在 [thumb/2, width - thumb/2] 之间跑，按这条行程归一化，
        // 否则两端的档位永远够不到底（参考实现在这里都留了 thumb 半径的偏移）
        val thumbPx = with(density) { ThinkingThumbSize.toPx() }
        val travel = trackWidth - thumbPx
        if (travel <= 0f) return 0f
        return ((x - thumbPx / 2f) / travel).coerceIn(0f, 1f)
    }

    fun magnetize(f: Float): Float {
        if (count < 2) return 0f
        val nearest = (f * lastIndex).roundToInt()
        val snap = nearest.toFloat() / lastIndex
        // 只在离刻度一格 12% 以内才吸：远了仍然连续跟手，手感才不「一格一格跳」
        return if (abs(f - snap) * lastIndex <= 0.12f) snap else f
    }

    /** 落点必须取整到刻度——留原始值的话，它永远等不到和档位相等，推子就卡在半路。 */
    fun tickFraction(f: Float): Float {
        if (count < 2) return 0f
        val nearest = (f * lastIndex).roundToInt().coerceIn(0, lastIndex)
        return nearest.toFloat() / lastIndex
    }

    fun commit(f: Float) {
        if (count < 2) return
        val target = (f * lastIndex).roundToInt().coerceIn(0, lastIndex)
        if (target == latestIndex.value) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        latestChange.value(latestOptions.value[target])
    }
    // 亮度不按「是不是最高档」开关，而是随档位连续递增：
    // 0 档完全安静，越往上点阵越密、光晕越大、蓝紫越浓，像积液一样堆起来
    val heat = if (count > 1) displayIndex.toFloat() / lastIndex else 0f
    val hot = displayIndex > 0
    var sparkPhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(hot) {
        if (!hot) return@LaunchedEffect
        val periodNanos = 4_000_000_000L
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            sparkPhase = ((now - start) % periodNanos) / periodNanos.toFloat()
        }
    }

    // 每次落到新档位，从那个节点炸开一圈涟漪铺满整个面板；
    // 点节点也一样——落点就是被点的那个节点，所以只有它会律动
    val ripple = remember { Animatable(1f) }
    var rippleStarted by remember { mutableStateOf(false) }
    LaunchedEffect(displayIndex) {
        if (!rippleStarted) {
            rippleStarted = true
            return@LaunchedEffect
        }
        ripple.snapTo(0f)
        ripple.animateTo(1f, tween(durationMillis = 1150, easing = LinearEasing))
    }

    Box(
        // 弹窗在测量内容时给的是无界宽度，这里必须写死宽度，否则 fillMaxWidth 会撑成 Int.MAX
        modifier = modifier
            .width(width)
            .height(height),
    ) {
        // 底色光雾 + 面板点阵 + 落档爆发，画在同一层
        Canvas(modifier = Modifier.matchParentSize()) {
            val padPx = 24.dp.toPx()
            val thumbPx = ThinkingThumbSize.toPx()
            val travel = (size.width - padPx * 2f - thumbPx).coerceAtLeast(1f)
            val sourceX = padPx + thumbPx / 2f + travel * displayFraction
            val contentHeight = ThinkingTrackCanvasHeight.toPx() + 4.dp.toPx() + 14.dp.toPx()
            val trackCenterY = (size.height - contentHeight) / 2f +
                ThinkingTrackCanvasHeight.toPx() / 2f
            val trackHeightPx = ThinkingTrackHeight.toPx()
            val trackTopY = trackCenterY - trackHeightPx / 2f
            val trackBottomY = trackCenterY + trackHeightPx / 2f
            val trackLeft = padPx
            val trackRight = size.width - padPx
            if (heat > 0f) {
                // 只有一层极淡的底色光雾，推子周围那圈光晕已经去掉了
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF9B6BFF).copy(alpha = 0.15f * heat),
                            Color.Transparent,
                        ),
                        center = Offset(sourceX, trackCenterY),
                        radius = size.width * (0.85f + 0.45f * heat),
                    ),
                )
            }
            // 最高档：面板外框一圈缓慢流动的紫光，跟轨道里的扫光同步
            if (heat >= 0.999f) {
                val edgePhase = sparkPhase
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        0f to Color(0xFFA66BFF).copy(alpha = 0.10f),
                        0.5f to Color(0xFFDFC8FF).copy(alpha = 0.75f),
                        1f to Color(0xFFA66BFF).copy(alpha = 0.10f),
                        startX = -size.width + size.width * 2f * edgePhase,
                        endX = size.width * 2f * edgePhase,
                    ),
                    topLeft = Offset(1.2f, 1.2f),
                    size = Size(size.width - 2.4f, size.height - 2.4f),
                    cornerRadius = CornerRadius(23.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
            // 落档：整片格子阵以落点为源荡出几圈波，一圈比一圈弱，慢慢趋于平静
            val progress = ripple.value
            if (progress < 1f) {
                val tint = thinkColor(if (heat > 0f) heat else 0.45f)
                val outerStep = ThinkingOuterStep.toPx()
                val dotRadius = 0.6.dp.toPx() + 0.35.dp.toPx() * heat
                val maxReach = size.width * 0.78f + size.height * 0.75f
                val minCol = floor((0f - trackLeft) / outerStep).toInt()
                val maxCol = ceil((size.width - trackLeft) / outerStep).toInt()
                val minRow = floor((0f - trackCenterY) / outerStep).toInt()
                val maxRow = ceil((size.height - trackCenterY) / outerStep).toInt()
                for (col in minCol..maxCol) {
                    val x = trackLeft + col * outerStep
                    if (x < 0f || x > size.width) continue
                    for (row in minRow..maxRow) {
                        val y = trackCenterY + row * outerStep
                        if (y < 0f || y > size.height) continue
                        // 轨道那一条留给轨道自己
                        if (x >= trackLeft && x <= trackRight && y >= trackTopY && y <= trackBottomY) {
                            continue
                        }
                        val dx = x - sourceX
                        // 面板是扁的：纵向压缩一点，波面才不会是个正圆
                        val dy = (y - trackCenterY) * 1.7f
                        val distance = sqrt(dx * dx + dy * dy)
                        var alpha = 0f
                        // 三圈波错开出发，一圈比一圈弱、比一圈薄——像水荡开后慢慢平掉
                        for (k in 0 until 3) {
                            val offset = k * 0.20f
                            val local = ((progress - offset) / (1f - offset)).coerceIn(0f, 1f)
                            if (local <= 0f || local >= 1f) continue
                            val expand = 1f - (1f - local) * (1f - local)
                            val front = maxReach * expand
                            val band = (30.dp.toPx() - k * 6.dp.toPx()).coerceAtLeast(10.dp.toPx())
                            val delta = abs(distance - front)
                            if (delta > band) continue
                            val edge = 1f - delta / band
                            val amp = (1f - local) * (1f - local) * (1f - k * 0.32f)
                            val candidate = edge * edge * amp
                            if (candidate > alpha) alpha = candidate
                        }
                        if (alpha <= 0.01f) continue
                        drawCircle(
                            color = tint.copy(alpha = alpha * 0.85f),
                            radius = dotRadius,
                            center = Offset(x, y),
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(ThinkingTrackCanvasHeight)
                .pointerInput(count) {
                    if (count < 2) return@pointerInput
                    val trackWidth = size.width.toFloat()
                    detectTapGestures { offset ->
                        val f = fractionAt(offset.x, trackWidth)
                        dragFraction = null
                        pendingFraction = tickFraction(f)
                        commit(f)
                    }
                }
                .pointerInput(count) {
                    if (count < 2) return@pointerInput
                    val trackWidth = size.width.toFloat()
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            // 按下不画：先记住起点，等越过阈值再算拖拽（按下就跳是硬闪的来源）
                            gesture.pressFraction = fractionAt(offset.x, trackWidth)
                            gesture.engaged = false
                        },
                        onDragEnd = {
                            val f = dragFraction ?: gesture.pressFraction
                            dragFraction = null
                            // 落点取整到刻度，等父状态更新到这一档再释放
                            pendingFraction = tickFraction(f)
                            commit(f)
                            gesture.engaged = false
                        },
                        onDragCancel = {
                            dragFraction = null
                            gesture.engaged = false
                        },
                    ) { change, _ ->
                        val raw = fractionAt(change.position.x, trackWidth)
                        if (!gesture.engaged) {
                            // 0.02 的行程才算拖拽，手指的细微抖动不会把推子拽走
                            if (abs(raw - gesture.pressFraction) < 0.02f) return@detectHorizontalDragGestures
                            gesture.engaged = true
                        }
                        val shown = magnetize(raw)
                        val nearest = (raw * lastIndex).roundToInt().coerceIn(0, lastIndex)
                        if (nearest != displayIndex) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        dragFraction = shown
                        change.consume()
                    }
                }
                .semantics { contentDescription = accessibilityLabel },
        ) {
            val centerY = size.height / 2f
            val trackHeightPx = ThinkingTrackHeight.toPx()
            val thumbPx = ThinkingThumbSize.toPx()
            val travel = (size.width - thumbPx).coerceAtLeast(1f)
            val half = thumbPx / 2f
            fun xAt(f: Float): Float = half + travel * f
            val thumbX = xAt(displayFraction)

            // 轨道是一条完整药丸：填充、点阵都裁进这个形状，右端才能和方块推子齐边
            val pillPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = 0f,
                        top = centerY - trackHeightPx / 2f,
                        right = size.width,
                        bottom = centerY + trackHeightPx / 2f,
                        radiusX = trackHeightPx / 2f,
                        radiusY = trackHeightPx / 2f,
                    ),
                )
            }
            drawPath(
                path = pillPath,
                color = ink.copy(alpha = if (isDark) 0.12f else 0.09f),
            )
            clipPath(pillPath) {
                // 已选那一段：越往上越偏紫。右端是直边，压在推子中心下面
                if (thumbX > 0f) {
                    drawRect(
                        brush = thinkFillBrush(heat, colors.primary),
                        topLeft = Offset(0f, centerY - trackHeightPx / 2f),
                        size = Size(thumbX, trackHeightPx),
                    )
                    // 高光随档位变亮，轨道看起来是「被充能」而不是「被选中」
                    if (heat > 0f) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.20f * heat),
                                    Color.Transparent,
                                ),
                                startY = centerY - trackHeightPx / 2f,
                                endY = centerY,
                            ),
                            topLeft = Offset(0f, centerY - trackHeightPx / 2f),
                            size = Size(thumbX, trackHeightPx),
                        )
                    }
                }
                // 点阵：从起点一直到推子，整体向左流动，越往左越淡越稀
                if (heat > 0f) {
                    val step = (6.dp.toPx() + (4.dp.toPx() - 6.dp.toPx()) * heat)
                    val dotRadius = (0.7.dp.toPx() + 0.45.dp.toPx() * heat)
                    val gain = heat * heat
                    // 档位越高流得越快
                    val flow = sparkPhase * (1.4f + 2.8f * heat)
                    val trackTop = centerY - trackHeightPx / 2f
                    // 行数取整后余数要上下均分，否则整片会朝一边偏
                    val rows = floor(trackHeightPx / step).toInt().coerceAtLeast(1)
                    val rowPad = (trackHeightPx - rows * step) / 2f + step / 2f
                    var row = 0
                    var y = trackTop + rowPad
                    while (row < rows) {
                        val rowShift = ((row % 4) * 0.25f)
                        // 向左：位移取负再归正
                        val shift = (1f - ((flow + rowShift) % 1f)) % 1f * step
                        var col = -1
                        var x = col * step + step / 2f + shift
                        while (x < thumbX) {
                            // 强度不再掉到 0：最左端保留 15% 的底子，整条轨道都有颗粒，
                            // 否则会从中间硬生生断出一条分界
                            val span = thumbX.coerceAtLeast(step)
                            val near = (1f - (thumbX - x) / span).coerceIn(0f, 1f)
                            val strength = 0.15f + 0.85f * near
                            val phase = ((col * 73 + row * 41) % 17) / 17f
                            // 越远越稀：格子按 strength 的概率跳过，密度和亮度一起衰减
                            if (x >= 0f && phase <= strength * 1.15f) {
                                val breathe = 0.72f + 0.28f * sin(sparkPhase * 6.2831855f + phase * 6.2831855f)
                                drawCircle(
                                    color = Color.White.copy(
                                        alpha = strength * (0.35f + 0.65f * strength) * gain * breathe,
                                    ),
                                    radius = dotRadius,
                                    center = Offset(x, y),
                                )
                            }
                            col++
                            x = col * step + step / 2f + shift
                        }
                        y += step
                        row++
                    }
                }
                // 最高档常驻扫光：一道斜的亮带沿轨道从左往右扫，和点阵的向左流动对着走。
                // 只画一层、亮度压低：两层叠加会加到纯白，变成一块白斑
                if (heat >= 0.999f) {
                    val sweepPhase = (sparkPhase * 2f) % 1f
                    val bandWidth = 130.dp.toPx()
                    val sweepX = -bandWidth + (size.width + bandWidth * 2f) * sweepPhase
                    rotate(degrees = -12f, pivot = Offset(sweepX, centerY)) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.10f),
                                    Color.White.copy(alpha = 0.20f),
                                    Color.White.copy(alpha = 0.10f),
                                    Color.Transparent,
                                ),
                                startX = sweepX - bandWidth / 2f,
                                endX = sweepX + bandWidth / 2f,
                            ),
                            topLeft = Offset(sweepX - bandWidth / 2f, centerY - trackHeightPx),
                            size = Size(bandWidth, trackHeightPx * 2f),
                            blendMode = BlendMode.Plus,
                        )
                    }
                }
            }
            // 节点：画成比点阵更亮的白点，作为刻度标记；深色小孔在亮轨道上像脏点
            if (count > 1) {
                for (i in 0 until count) {
                    if (i == displayIndex) continue
                    drawCircle(
                        color = Color.White.copy(alpha = if (isDark) 0.72f else 0.62f),
                        radius = 2.2.dp.toPx(),
                        center = Offset(xAt(i.toFloat() / lastIndex), centerY),
                    )
                }
            }
            // 推子：方形，外圈光晕用当前档位的色阶色，别用主题蓝——和推子撞色
            drawRoundRect(
                color = thinkColor(if (heat > 0f) heat else 0.35f).copy(alpha = 0.55f),
                topLeft = Offset(thumbX - half - 2.dp.toPx(), centerY - half - 2.dp.toPx()),
                size = Size(thumbPx + 4.dp.toPx(), thumbPx + 4.dp.toPx()),
                cornerRadius = CornerRadius(8.dp.toPx()),
            )
            drawRoundRect(
                brush = if (heat > 0f) {
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.White,
                            androidx.compose.ui.graphics.lerp(
                                Color.White,
                                thinkColor(heat).copy(alpha = 1f),
                                0.55f + 0.35f * heat,
                            ),
                        ),
                    )
                } else {
                    SolidColor(if (isDark) Color.White else colors.primary)
                },
                topLeft = Offset(thumbX - half, centerY - half),
                size = Size(thumbPx, thumbPx),
                cornerRadius = CornerRadius(6.dp.toPx()),
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        val levelLabels = ArrayList<String>(count)
        for (i in options.indices) {
            // 档位超过六个就只留首、尾、当前，剩下的留空让位
            val keep = count <= 6 || i == 0 || i == count - 1 || i == displayIndex
            levelLabels += if (keep) effortLabel(options[i]) else ""
        }
        ThinkingLevelLabels(
            labels = levelLabels,
            levelColors = levelColors,
            currentIndex = displayIndex,
            // 档位名要和节点对齐：节点的行程是「轨道宽 - 推子宽」，所以标签也缩进半个推子
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ThinkingThumbSize / 2),
        )
        }
    }
}

/** 档位色阶：清亮蓝 → 靛蓝 → 蓝紫 → 带粉的亮紫，两端拉开，中间档才分得清。 */
private val ThinkRamp = listOf(
    0f to Color(0xFF2F7BFF),
    0.34f to Color(0xFF4E63FF),
    0.67f to Color(0xFF8E5BFF),
    1f to Color(0xFFC866FF),
)

private fun thinkColor(heat: Float): Color {
    val h = heat.coerceIn(0f, 1f)
    for (i in 0 until ThinkRamp.lastIndex) {
        val (a, from) = ThinkRamp[i]
        val (b, to) = ThinkRamp[i + 1]
        if (h <= b) {
            val t = if (b - a <= 0f) 0f else (h - a) / (b - a)
            return androidx.compose.ui.graphics.lerp(from, to, t)
        }
    }
    return ThinkRamp.last().second
}

/** 已选轨道的填充：整条按档位色阶走，末端再往后推一点，形成一段可读的渐变。 */
private fun thinkFillBrush(heat: Float, base: Color): Brush =
    if (heat <= 0f) {
        SolidColor(base.copy(alpha = 0.9f))
    } else {
        Brush.horizontalGradient(
            colors = listOf(
                thinkColor(heat * 0.62f),
                thinkColor(heat),
            ),
        )
    }

/** 一次拖拽的临时状态；放 class 里是为了让手势闭包能就地改，不触发重组。 */
private class SliderGesture {
    var pressFraction: Float = 0f
    var engaged: Boolean = false
}

/**
 * 节点下方的档位名：每一格以节点为中心居中，两端各自夹在边界内。
 *
 * 用 [Layout] 自己摆，是因为 Row 的等分排布会让首尾两个标签离开节点半个字宽。
 */
@Composable
private fun ThinkingLevelLabels(
    labels: List<String>,
    levelColors: List<Color>,
    currentIndex: Int,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    Layout(
        modifier = modifier,
        content = {
            labels.forEachIndexed { i, text ->
                Text(
                    text = text,
                    style = MiuixTheme.textStyles.footnote1.copy(
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = if (i == currentIndex) FontWeight.Medium else FontWeight.Normal,
                    ),
                    // 每一档用自己的色阶色；非当前档压低透明度，仍然读得出档位颜色
                    color = levelColors.getOrNull(i)?.let { levelColor ->
                        if (i == currentIndex) {
                            levelColor
                        } else {
                            levelColor.copy(alpha = if (isDark) 0.62f else 0.58f)
                        }
                    } ?: colors.onSurface.copy(alpha = 0.5f),
                    maxLines = 1,
                )
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val width = constraints.maxWidth
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            val last = (placeables.size - 1).coerceAtLeast(1)
            placeables.forEachIndexed { i, placeable ->
                val f = if (placeables.size <= 1) 0f else i.toFloat() / last
                val x = (width * f - placeable.width / 2f)
                    .roundToInt()
                    .coerceIn(0, (width - placeable.width).coerceAtLeast(0))
                placeable.place(x, 0)
            }
        }
    }
}

@Composable
private fun PendingImageStrip(
    images: List<PendingImageUi>,
    onRemoveImage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val imagePreviewer = LocalChatImagePreviewer.current
    val itemBounds = remember { HashMap<String, Rect>() }
    var previousCount by remember { mutableIntStateOf(images.size) }
    LaunchedEffect(images.size) {
        if (images.size > previousCount && images.isNotEmpty()) {
            listState.animateScrollToItem(images.lastIndex)
        }
        previousCount = images.size
    }
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(
            items = images,
            key = { _, item -> item.id },
        ) { index, image ->
            Box(
                modifier = Modifier
                    .animateItem(
                        fadeInSpec = null,
                        placementSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                        fadeOutSpec = tween(durationMillis = 120),
                    )
                    .attachmentItemEntrance()
                    .size(64.dp)
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) itemBounds[image.id] = coords.boundsInWindow()
                    }
                    .graphicsLayer {
                        alpha = if (imagePreviewer?.isPresenting(PendingImagesGroupKey, index) == true) 0f else 1f
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainer)
                    .border(
                        width = 0.5.dp,
                        color = MiuixTheme.colorScheme.outline.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    .then(
                        if (imagePreviewer != null) {
                            Modifier.clickable {
                                imagePreviewer.open(
                                    images = images.map { it.dataUrl },
                                    initialIndex = index,
                                    groupKey = PendingImagesGroupKey,
                                    sourceBoundsProvider = { page -> images.getOrNull(page)?.let { itemBounds[it.id] } },
                                    sourceCornerRadius = 12.dp,
                                )
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                rememberDataUrlBitmap(image.dataUrl)?.let { bitmap ->
                    Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(R.string.chat_view_image),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                // 可见圆点保持小巧，触控区放大到右上角 32dp，避免误触缩略图。
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(32.dp)
                        .clickable(interactionSource = null, indication = null) { onRemoveImage(image.id) },
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(4.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1),
                            contentDescription = stringResource(R.string.ui_remove_image_089db3),
                            modifier = Modifier.size(11.dp),
                            tint = Color.White,
                        )
                    }
                }
            }
        }
    }
}

private const val PendingImagesGroupKey = "pending_images_strip"

@Composable
private fun QuotedMessageBar(
    quote: QuotedMessageUi,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MiuixTheme.colorScheme.primary),
        )
        Text(
            text = quote.preview,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onClear,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1),
                contentDescription = stringResource(R.string.chat_action_cancel_quote),
                modifier = Modifier.size(16.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}
