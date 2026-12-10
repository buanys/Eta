package io.github.mangi.eta.agent.voice.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.withTimeoutOrNull
import io.github.mangi.eta.core.AndroidAgentLogger
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.graphics.TransformOrigin

private val ComposerModeEasing = CubicBezierEasing(0.20f, 0f, 0f, 1f)

@Composable
internal fun AssistantComposer(
    state: EtaVoiceUiState,
    input: TextFieldState,
    speech: EtaSpeechState,
    speechLevel: () -> Float,
    recognitionEnabled: Boolean,
    inputFocusRequestKey: Int,
    onInputFocus: () -> Unit,
    onMicrophone: (holdToTalk: Boolean) -> Unit,
    onCancelSpeech: () -> Unit,
    onFinishSpeech: () -> Unit,
    onOpenSpeechSettings: () -> Unit,
    onKeyboard: () -> Unit,
    keyboardVisible: Boolean,
    colors: EtaVoicePanelColors,
    onInputEdited: () -> Unit,
    onSubmit: () -> Unit,
    onStop: () -> Unit,
    onEditorMenuVisibilityChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 按住说话期间保持输入栏：切换布局会移除正被按住的按钮，松手事件随之丢失。
    val voiceMode = recognitionEnabled && speech.active && !speech.holdToTalk && state.messages.isEmpty()

    Column(modifier = modifier) {
        if (recognitionEnabled) EtaSpeechFeedback(speech, colors, onOpenSpeechSettings)
        AnimatedContent(
            targetState = voiceMode,
            transitionSpec = {
                val enter = fadeIn(tween(200, easing = ComposerModeEasing)) +
                    scaleIn(tween(220, easing = ComposerModeEasing), initialScale = 0.96f)
                val exit = fadeOut(tween(130, easing = FastOutSlowInEasing)) +
                    scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.96f)
                enter togetherWith exit using SizeTransform(
                    clip = false,
                    sizeAnimationSpec = { _, _ -> spring(dampingRatio = 0.92f, stiffness = 500f) },
                )
            },
            contentAlignment = Alignment.BottomCenter,
            label = "assistant_input_mode",
        ) { isVoiceMode ->
            if (isVoiceMode) {
                AssistantVoiceEntry(
                    speech = speech,
                    speechLevel = speechLevel,
                    input = input,
                    colors = colors,
                    onKeyboard = onKeyboard,
                    onFinishSpeech = onFinishSpeech,
                )
            } else {
                AssistantInputBar(
                    state = state,
                    input = input,
                    speech = speech,
                    speechLevel = speechLevel,
                    recognitionEnabled = recognitionEnabled,
                    inputFocusRequestKey = inputFocusRequestKey,
                    onInputFocus = onInputFocus,
                    keyboardVisible = keyboardVisible,
                    onMicrophone = onMicrophone,
                    onCancelSpeech = onCancelSpeech,
                    onFinishSpeech = onFinishSpeech,
                    colors = colors,
                    onInputEdited = onInputEdited,
                    onSubmit = onSubmit,
                    onStop = onStop,
                            onEditorMenuVisibilityChanged = onEditorMenuVisibilityChanged,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun AssistantInputBar(
    state: EtaVoiceUiState,
    input: TextFieldState,
    speech: EtaSpeechState,
    speechLevel: () -> Float,
    recognitionEnabled: Boolean,
    inputFocusRequestKey: Int,
    onInputFocus: () -> Unit,
    keyboardVisible: Boolean,
    onMicrophone: (holdToTalk: Boolean) -> Unit,
    onCancelSpeech: () -> Unit,
    onFinishSpeech: () -> Unit,
    colors: EtaVoicePanelColors,
    onInputEdited: () -> Unit,
    onSubmit: () -> Unit,
    onStop: () -> Unit,
    onEditorMenuVisibilityChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!speech.active && speech.hasFeedback) {
        LaunchedEffect(input) {
            val previous = input.text.toString()
            snapshotFlow { input.text.toString() }.first { it != previous }
            onInputEdited()
        }
    }
    val canSubmit = input.text.isNotBlank() && state.phase != EtaVoicePhase.PROCESSING
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val windowInfo = LocalWindowInfo.current
    val inputEnabled = state.phase != EtaVoicePhase.PROCESSING && !speech.active
    LaunchedEffect(inputFocusRequestKey, inputEnabled) {
        if (inputFocusRequestKey < 0 || !inputEnabled) return@LaunchedEffect
        // 输入栏挂载且浮窗取得焦点后再连接 IME，避免动画切换时请求落在尚不存在的输入框上。
        withFrameNanos { }
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        focusRequester.requestFocus()
        withFrameNanos { }
        keyboard?.show()
    }
    var textFocused by remember { mutableStateOf(false) }
    val inputHighlighted = textFocused || keyboardVisible || speech.holdToTalk
    val inputBackground by animateColorAsState(
        targetValue = if (inputHighlighted) colors.focusedInput else colors.input,
        animationSpec = tween(190, easing = LinearOutSlowInEasing),
        label = "assistant_input_background",
    )
    val highlightProgress by animateFloatAsState(
        targetValue = if (inputHighlighted) 1f else 0f,
        animationSpec = tween(210, easing = FastOutSlowInEasing),
        label = "assistant_input_highlight",
    )
    val contentColor = colors.inputPrimary
    val hintColor = if (speech.holdToTalk) colors.accent else colors.inputTertiary
    val glyphKind = when {
        speech.active && !speech.holdToTalk -> AssistantGlyphKind.Stop
        state.phase == EtaVoicePhase.PROCESSING -> AssistantGlyphKind.Stop
        speech.holdToTalk -> AssistantGlyphKind.Voice
        canSubmit || !recognitionEnabled -> AssistantGlyphKind.Send
        else -> AssistantGlyphKind.Voice
    }
    val trailingDescription = when {
        speech.active -> R.string.voice_finish_speech
        state.phase == EtaVoicePhase.PROCESSING -> R.string.action_stop
        canSubmit || !recognitionEnabled -> R.string.voice_send
        else -> R.string.voice_tap_to_speak
    }
    val trailingAction = when {
        speech.active -> onFinishSpeech
        state.phase == EtaVoicePhase.PROCESSING -> onStop
        canSubmit || !recognitionEnabled -> onSubmit
        else -> { { onMicrophone(false) } }
    }
    val trailingEnabled = speech.phase != EtaSpeechPhase.RECOGNIZING &&
        (recognitionEnabled || canSubmit || state.phase == EtaVoicePhase.PROCESSING)
    val trailingContainerColor by animateColorAsState(
        targetValue = when {
            speech.holdToTalk -> colors.accent
            speech.active || state.phase == EtaVoicePhase.PROCESSING -> colors.inputPrimary
            canSubmit -> colors.accent
            else -> colors.controlSurface
        },
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "assistant_trailing_bg",
    )
    val trailingIconTint by animateColorAsState(
        targetValue = when {
            speech.holdToTalk || canSubmit -> colors.onAccent
            speech.active || state.phase == EtaVoicePhase.PROCESSING ->
                if (colors.dark) Color(0xFF17191E) else Color.White
            !trailingEnabled -> colors.inputTertiary.copy(alpha = 0.42f)
            else -> colors.inputPrimary
        },
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "assistant_trailing_tint",
    )

    // 浮层是 TYPE_APPLICATION_OVERLAY，起不了系统 ActionMode，选区菜单只能自己画。
    val appContext = LocalContext.current
    val clipboard = remember(appContext) {
        appContext.getSystemService(ClipboardManager::class.java)
    }
    var editorMenuVisible by remember { mutableStateOf(false) }
    var clipboardHasText by remember { mutableStateOf(false) }
    val showEditorMenu by rememberUpdatedState {
        clipboardHasText = clipboard?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.text
            ?.isNotEmpty() == true
        editorMenuVisible = true
    }
    LaunchedEffect(textFocused) {
        if (!textFocused) editorMenuVisible = false
    }
    LaunchedEffect(speech.active) {
        if (speech.active) editorMenuVisible = false
    }
    // 菜单会占住建议条那一行，必须让上面知道，否则两行文字叠在一起。
    LaunchedEffect(editorMenuVisible) {
        onEditorMenuVisibilityChanged(editorMenuVisible)
    }
    val editorMenuShowing by rememberUpdatedState(editorMenuVisible)
    val hideEditorMenu by rememberUpdatedState { editorMenuVisible = false }

    // 长按输入框说话。
    // textFocused 放进 key 是安全的：它只会因为用户点输入框而变，录音过程中不会变，
    // 所以不会像 inputEnabled 那样在开麦瞬间把等抬手的协程打断。
    val inputHoldEnabled by rememberUpdatedState(inputEnabled && recognitionEnabled)
    val currentMicrophone by rememberUpdatedState(onMicrophone)
    val currentFinish by rememberUpdatedState(onFinishSpeech)
    val currentCancel by rememberUpdatedState(onCancelSpeech)
    Box(modifier = modifier) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            // 双状态：按住输入框说话，点一下打字。
            // 只在输入框还没拿到焦点时生效——已经聚焦说明用户在编辑文字，长按该是选词。
            .pointerInput(textFocused) {
                // 一条铁律：每个手势都要跟到抬手。中途 return 而把 DOWN 留队列里，
                // awaitEachGesture 下一轮会拿到同一个 DOWN，主线程就此空转（实测会 ANR）。
                val trailingZonePx = 56.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    )
                    if (textFocused) {
                        // 已聚焦：长按弹自绘选区菜单，别拿去录音。
                        val releasedInTime = withTimeoutOrNull(INPUT_HOLD_MS) {
                            waitForUpOrCancellation(PointerEventPass.Initial)
                        }
                        if (releasedInTime == null) {
                            showEditorMenu()
                            waitForUpOrCancellation(PointerEventPass.Initial)
                        } else if (editorMenuShowing) {
                            // 菜单开着时再点一下就是收起，不用去够别的地方。
                            hideEditorMenu()
                        }
                        return@awaitEachGesture
                    }
                    // 尾部按钮有自己的长按说话，按在它身上就别抢；但仍要把手势跟完。
                    if (!inputHoldEnabled || down.position.x > size.width - trailingZonePx) {
                        waitForUpOrCancellation(PointerEventPass.Initial)
                        return@awaitEachGesture
                    }
                    val releasedInTime = withTimeoutOrNull(INPUT_HOLD_MS) {
                        waitForUpOrCancellation(PointerEventPass.Initial)
                    }
                    if (releasedInTime != null) return@awaitEachGesture
                    // 300ms 还没抬手：当成要说话。之后的抬手就是「说完」。
                    currentMicrophone(true)
                    val finished = waitForUpOrCancellation(PointerEventPass.Initial)
                    if (finished != null) currentFinish() else currentCancel()
                }
            }
            .assistantCapsule(
                surfaceColor = inputBackground,
                strokeColor = colors.chipStroke,
                dark = colors.dark,
                elevation = AssistantCapsuleElevation.Composer,
                highlightProgress = highlightProgress,
                highlightColor = colors.accent.copy(alpha = if (colors.dark) 0.44f else 0.30f),
                interactive = true,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            state = input,
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp, top = 9.dp, bottom = 9.dp)
                .onFocusChanged {
                    if (it.isFocused && !textFocused) onInputFocus()
                    if (it.isFocused != textFocused) {
                        AndroidAgentLogger.info("输入框焦点 isFocused=${it.isFocused}")
                    }
                    textFocused = it.isFocused
                }
                .focusRequester(focusRequester),
            enabled = inputEnabled,
            textStyle = TextStyle(
                color = contentColor,
                fontSize = 15.5.sp,
                lineHeight = 22.sp,
            ),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { if (canSubmit) onSubmit() },
            decorator = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (input.text.isEmpty()) {
                        Text(
                            text = stringResource(
                                if (speech.holdToTalk) R.string.voice_release_to_send else R.string.voice_input_hint,
                            ),
                            color = hintColor,
                            fontSize = 15.5.sp,
                            lineHeight = 22.sp,
                            fontWeight = if (speech.holdToTalk) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )
        AssistantTrailingButton(
            glyphKind = glyphKind,
            contentDescription = stringResource(trailingDescription),
            containerColor = trailingContainerColor,
            iconTint = trailingIconTint,
            accentColor = colors.accent,
            holdingSpeech = speech.holdToTalk,
            speechLevel = speechLevel,
            enabled = trailingEnabled,
            holdToTalkAvailable = recognitionEnabled && !speech.active && !canSubmit && state.phase != EtaVoicePhase.PROCESSING,
            onClick = trailingAction,
            onHoldStart = { onMicrophone(true) },
            onHoldEnd = onFinishSpeech,
            onHoldCancel = onCancelSpeech,
        )
    }
    AnimatedVisibility(
        visible = editorMenuVisible,
        enter = fadeIn(tween(durationMillis = 110, easing = LinearOutSlowInEasing)) +
            scaleIn(
                initialScale = 0.82f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
                transformOrigin = TransformOrigin(0f, 1f),
            ),
        exit = fadeOut(tween(durationMillis = 90, easing = FastOutSlowInEasing)) +
            scaleOut(targetScale = 0.9f, animationSpec = tween(durationMillis = 90)),
        modifier = Modifier
            .align(Alignment.TopStart)
            .offset(y = EDITOR_MENU_OFFSET),
    ) {
        val selection = input.selection
        AssistantEditorMenu(
            canCopy = !selection.collapsed,
            canPaste = clipboardHasText,
            canClear = input.text.isNotEmpty(),
            onCopy = {
                val start = minOf(selection.start, selection.end)
                val end = maxOf(selection.start, selection.end)
                if (end > start) {
                    runCatching {
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("Eta", input.text.substring(start, end)),
                        )
                    }
                }
                editorMenuVisible = false
            },
            onPaste = {
                val pasted = clipboard?.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.text?.toString()
                if (!pasted.isNullOrEmpty()) {
                    input.edit {
                        replace(
                            minOf(selection.start, selection.end),
                            maxOf(selection.start, selection.end),
                            pasted,
                        )
                    }
                }
                editorMenuVisible = false
            },
            onClear = {
                input.edit { replace(0, length, "") }
                editorMenuVisible = false
            },
            colors = colors,
        )
    }
    }
}

/**
 * 浮层内的选区菜单。系统 ActionMode 在 overlay 窗口里出不来，这里自己画一条胶囊，
 * 位置固定在输入框上方，不跟随选区——跟随会让它在输入框边缘来回跳。
 */
@Composable
private fun AssistantEditorMenu(
    canCopy: Boolean,
    canPaste: Boolean,
    canClear: Boolean,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    colors: EtaVoicePanelColors,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(36.dp)
            .assistantCapsule(
                surfaceColor = colors.chipBackground,
                strokeColor = colors.chipStroke,
                dark = colors.dark,
                elevation = AssistantCapsuleElevation.Chip,
            )
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditorMenuItem(R.string.voice_editor_copy, canCopy, onCopy, colors)
        EditorMenuItem(R.string.voice_editor_paste, canPaste, onPaste, colors)
        EditorMenuItem(R.string.voice_editor_clear, canClear, onClear, colors)
    }
}

@Composable
private fun EditorMenuItem(
    labelRes: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    colors: EtaVoicePanelColors,
) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(labelRes),
            color = if (enabled) colors.inputPrimary else colors.inputTertiary.copy(alpha = 0.45f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * 输入栏尾部按钮。空闲时长按进入按住说话：松手发送，手指移出按钮取消；
 * 长按触发后不再派发点击，避免松手时又按旧状态开始一次新的录音。
 */
@Composable
private fun AssistantTrailingButton(
    glyphKind: AssistantGlyphKind,
    contentDescription: String,
    containerColor: Color,
    iconTint: Color,
    accentColor: Color,
    holdingSpeech: Boolean,
    speechLevel: () -> Float,
    enabled: Boolean,
    holdToTalkAvailable: Boolean,
    onClick: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onHoldCancel: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val press = rememberAssistantPressMotion()
    val currentClick by rememberUpdatedState(onClick)
    val currentHoldAvailable by rememberUpdatedState(holdToTalkAvailable)
    val currentHoldStart by rememberUpdatedState(onHoldStart)
    val currentHoldEnd by rememberUpdatedState(onHoldEnd)
    val currentHoldCancel by rememberUpdatedState(onHoldCancel)

    Box(
        modifier = Modifier
            .size(38.dp)
            .graphicsLayer {
                val scale = press.scale.value * if (holdingSpeech) 1.06f else 1f
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                if (holdingSpeech) {
                    val pulse = speechLevel().coerceIn(0f, 1f)
                    drawCircle(
                        color = accentColor.copy(alpha = 0.22f + 0.22f * pulse),
                        radius = size.minDimension * (0.56f + 0.16f * pulse),
                    )
                }
            }
            .clip(CircleShape)
            .background(containerColor, CircleShape)
            // 手势检测不产生无障碍动作；读屏用户只需要点击语义，按住说话依赖触摸时长不适合读屏。
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
                if (!enabled) disabled()
                onClick {
                    if (enabled) currentClick()
                    enabled
                }
            }
            .pointerInput(enabled, press) {
                if (!enabled) return@pointerInput
                var holding = false
                detectTapGestures(
                    onPress = {
                        press.press(size)
                        val released = tryAwaitRelease()
                        press.release()
                        if (holding) {
                            holding = false
                            if (released) currentHoldEnd() else currentHoldCancel()
                        }
                    },
                    onLongPress = {
                        if (currentHoldAvailable) {
                            holding = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentHoldStart()
                        }
                    },
                    onTap = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentClick()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = glyphKind,
            transitionSpec = {
                (fadeIn(tween(140)) + scaleIn(tween(170, easing = ComposerModeEasing), initialScale = 0.72f))
                    .togetherWith(
                        fadeOut(tween(90)) + scaleOut(tween(110), targetScale = 0.72f),
                    )
            },
            label = "assistant_trailing_glyph",
        ) { targetGlyph ->
            AssistantActionGlyph(
                kind = targetGlyph,
                tint = iconTint,
                modifier = Modifier.size(if (targetGlyph == AssistantGlyphKind.Stop) 18.dp else 19.dp),
            )
        }
    }
}

/**
 * 语音聆听态采用“左侧自适应紧凑状态胶囊 + 右侧双独立圆形悬浮按钮”布局：
 * 空闲聆听时留出中部视野供底部多彩声波舒展，识别出实时文字时胶囊随内容自然向右生长。
 */
@Composable
private fun AssistantVoiceEntry(
    speech: EtaSpeechState,
    speechLevel: () -> Float,
    input: TextFieldState,
    colors: EtaVoicePanelColors,
    onKeyboard: () -> Unit,
    onFinishSpeech: () -> Unit,
) {
    val pillProgress = remember { Animatable(0f) }
    val keyboardProgress = remember { Animatable(0f) }
    val stopProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch {
            pillProgress.animateTo(1f, tween(220, easing = ComposerModeEasing))
        }
        launch {
            delay(55)
            keyboardProgress.animateTo(1f, tween(210, easing = ComposerModeEasing))
        }
        launch {
            delay(100)
            stopProgress.animateTo(1f, tween(220, easing = ComposerModeEasing))
        }
    }

    val hasTranscript = input.text.isNotBlank()
    val statusLabel = stringResource(
        if (speech.phase == EtaSpeechPhase.RECOGNIZING) {
            R.string.voice_recognizing
        } else {
            R.string.voice_listening
        },
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .graphicsLayer {
                        val p = pillProgress.value
                        alpha = p
                        val s = 0.92f + 0.08f * p
                        scaleX = s
                        scaleY = s
                    }
                    .animateContentSize(
                        animationSpec = spring(dampingRatio = 0.92f, stiffness = 480f),
                    )
                    .assistantCapsule(
                        surfaceColor = colors.chipBackground,
                        strokeColor = colors.chipStroke,
                        dark = colors.dark,
                        elevation = AssistantCapsuleElevation.Chip,
                        interactive = false,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(start = 13.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssistantVoiceOrb(
                    phase = speech.phase,
                    level = speechLevel,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                if (hasTranscript) {
                    Text(
                        text = input.text.toString(),
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Normal,
                        color = colors.inputPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    AnimatedContent(
                        targetState = statusLabel,
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 3 })
                                .togetherWith(fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 3 })
                        },
                        label = "assistant_voice_status_label",
                    ) { text ->
                        Text(
                            text = text,
                            fontSize = 14.5.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inputPrimary.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        AssistantFloatingRoundButton(
            glyphKind = AssistantGlyphKind.Keyboard,
            contentDescription = stringResource(R.string.voice_use_keyboard),
            surfaceColor = colors.chipBackground,
            strokeColor = colors.chipStroke,
            iconTint = colors.inputPrimary,
            dark = colors.dark,
            progress = keyboardProgress.value,
            enabled = keyboardProgress.value >= 0.4f,
            onClick = onKeyboard,
        )
        Spacer(Modifier.width(10.dp))
        AssistantFloatingRoundButton(
            glyphKind = AssistantGlyphKind.Stop,
            contentDescription = stringResource(R.string.voice_finish_speech),
            surfaceColor = colors.accent,
            strokeColor = Color.Transparent,
            iconTint = colors.onAccent,
            dark = colors.dark,
            progress = stopProgress.value,
            enabled = stopProgress.value >= 0.4f && speech.phase != EtaSpeechPhase.RECOGNIZING,
            onClick = onFinishSpeech,
        )
    }
}

@Composable
private fun AssistantFloatingRoundButton(
    glyphKind: AssistantGlyphKind,
    contentDescription: String,
    surfaceColor: Color,
    strokeColor: Color,
    iconTint: Color,
    dark: Boolean,
    progress: Float,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val press = rememberAssistantPressMotion()
    Box(
        modifier = Modifier
            .size(44.dp)
            .graphicsLayer {
                val entryScale = 0.84f + progress * 0.16f
                val totalScale = entryScale * press.scale.value
                alpha = progress
                scaleX = totalScale
                scaleY = totalScale
            }
            .assistantPressMotion(press, enabled = enabled)
            .assistantCapsule(
                surfaceColor = surfaceColor,
                strokeColor = strokeColor,
                dark = dark,
                elevation = AssistantCapsuleElevation.Chip,
                interactive = enabled,
                interactionSource = interactionSource,
            )
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
                if (!enabled) disabled()
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        AssistantActionGlyph(
            kind = glyphKind,
            tint = if (enabled) iconTint else iconTint.copy(alpha = 0.42f),
            modifier = Modifier.size(if (glyphKind == AssistantGlyphKind.Stop) 19.dp else 20.dp),
        )
    }
}

/** 输入框按住多久算「要说话」而不是「想打字」。 */
private const val INPUT_HOLD_MS = 300L

/** 选区菜单浮在输入框上方的高度。 */
private val EDITOR_MENU_OFFSET = (-44).dp
