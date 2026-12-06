package io.github.mangi.eta.ui.markdown.rich

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ChatImagePreviewer
import io.github.mangi.eta.ui.components.LocalChatImagePreviewer
import io.github.mangi.eta.ui.components.chat.ChatImageLoadState
import io.github.mangi.eta.ui.components.chat.ChatNetworkImageLoader
import io.github.mangi.eta.ui.components.chat.rememberChatImageState
import io.github.mangi.eta.ui.markdown.MarkdownStyle
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 2×2 带标题图片网格组件：
 * - 统一通过 [rememberChatImageState] 解码本地图、AI 生图、data:image 与 OkHttp 网络图；
 * - 接入 [LocalChatImagePreviewer] 原位共享边界全屏预览；
 * - 单图按原图真实宽高比自适应（高度封顶 300dp）并将图注置于图下；2~4 张采用 2×2 网格与图内角标。
 */
@Composable
internal fun EtaImageGridCard(
    spec: ImageGridSpec,
    style: MarkdownStyle,
    modifier: Modifier = Modifier,
) {
    val visibleItems = remember(spec.items) { spec.items.take(4) }
    if (visibleItems.isEmpty()) return

    val isSingle = visibleItems.size == 1
    val previewer = LocalChatImagePreviewer.current
    val itemBounds = remember(spec) { mutableStateMapOf<Int, Rect>() }
    val imageUrls = remember(visibleItems) { visibleItems.map { it.url } }

    val openPreviewAt: (Int) -> Unit = remember(previewer, imageUrls, spec, isSingle) {
        { idx ->
            previewer?.open(
                images = imageUrls,
                initialIndex = idx,
                groupKey = spec,
                sourceBoundsProvider = { page -> itemBounds[page] },
                sourceCornerRadius = if (isSingle) 16.dp else 12.dp,
            )
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!spec.title.isNullOrBlank()) {
            Text(
                text = spec.title,
                style = MiuixTheme.textStyles.footnote1.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = style.strongColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isSingle) {
            SingleImageBlock(
                item = visibleItems.first(),
                groupKey = spec,
                previewer = previewer,
                style = style,
                onBoundsChanged = { rect -> itemBounds[0] = rect },
                onClick = { openPreviewAt(0) },
            )
        } else {
            val rows = remember(visibleItems) { visibleItems.chunked(2) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEachIndexed { rowIdx, rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        rowItems.forEachIndexed { colIdx, item ->
                            val globalIdx = rowIdx * 2 + colIdx
                            key(item.url, globalIdx) {
                                GridImageTile(
                                    item = item,
                                    groupKey = spec,
                                    index = globalIdx,
                                    previewer = previewer,
                                    style = style,
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f),
                                    onBoundsChanged = { rect -> itemBounds[globalIdx] = rect },
                                    onClick = { openPreviewAt(globalIdx) },
                                )
                            }
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleImageBlock(
    item: ImageGridItemSpec,
    groupKey: Any,
    previewer: ChatImagePreviewer?,
    style: MarkdownStyle,
    onBoundsChanged: (Rect) -> Unit,
    onClick: () -> Unit,
) {
    var retryNonce by remember(item.url) { mutableIntStateOf(0) }
    val loadState = rememberChatImageState(
        source = item.url,
        maxDimensionPx = 1400,
        retryNonce = retryNonce,
    )
    val sourceHost = remember(item.url) {
        if (ChatNetworkImageLoader.isHttpUrl(item.url)) {
            item.url.toHttpUrlOrNull()?.host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
    val effectiveRatio = remember(loadState, item.aspectRatio) {
        val loadedRatio = (loadState as? ChatImageLoadState.Loaded)?.bitmap?.let { bmp ->
            bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f)
        }
        (item.aspectRatio ?: loadedRatio ?: (16f / 10f)).coerceIn(0.72f, 1.95f)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val maxW = maxWidth
            val maxH = 300.dp
            val (cardW, cardH) = if (maxW / effectiveRatio <= maxH) {
                maxW to (maxW / effectiveRatio)
            } else {
                (maxH * effectiveRatio) to maxH
            }
            ImageTileFrame(
                item = item,
                loadState = loadState,
                groupKey = groupKey,
                index = 0,
                previewer = previewer,
                style = style,
                cornerRadius = 16.dp,
                modifier = Modifier.size(width = cardW, height = cardH),
                onBoundsChanged = onBoundsChanged,
                onPreviewClick = onClick,
                onRetryClick = { retryNonce += 1 },
            ) {
                if (loadState is ChatImageLoadState.Loaded && sourceHost != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = sourceHost,
                            style = MiuixTheme.textStyles.footnote2.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        val caption = item.caption?.trim().orEmpty()
        if (caption.isNotEmpty()) {
            Text(
                text = caption,
                style = MiuixTheme.textStyles.footnote2.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                ),
                color = style.secondaryColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GridImageTile(
    item: ImageGridItemSpec,
    groupKey: Any,
    index: Int,
    previewer: ChatImagePreviewer?,
    style: MarkdownStyle,
    modifier: Modifier = Modifier,
    onBoundsChanged: (Rect) -> Unit,
    onClick: () -> Unit,
) {
    var retryNonce by remember(item.url) { mutableIntStateOf(0) }
    val loadState = rememberChatImageState(
        source = item.url,
        maxDimensionPx = 1200,
        retryNonce = retryNonce,
    )
    ImageTileFrame(
        item = item,
        loadState = loadState,
        groupKey = groupKey,
        index = index,
        previewer = previewer,
        style = style,
        cornerRadius = 12.dp,
        modifier = modifier,
        onBoundsChanged = onBoundsChanged,
        onPreviewClick = onClick,
        onRetryClick = { retryNonce += 1 },
    ) {
        val caption = item.caption?.trim().orEmpty()
        if (caption.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.62f),
                        ),
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = caption,
                    style = MiuixTheme.textStyles.footnote2.copy(
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ImageTileFrame(
    item: ImageGridItemSpec,
    loadState: ChatImageLoadState,
    groupKey: Any,
    index: Int,
    previewer: ChatImagePreviewer?,
    style: MarkdownStyle,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    onBoundsChanged: (Rect) -> Unit,
    onPreviewClick: () -> Unit,
    onRetryClick: () -> Unit,
    overlayContent: @Composable BoxScope.() -> Unit,
) {
    val canRetry = loadState is ChatImageLoadState.Failed && item.url.isNotBlank()
    val canPreview = loadState is ChatImageLoadState.Loaded && previewer != null
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                if (coords.isAttached) onBoundsChanged(coords.boundsInWindow())
            }
            .graphicsLayer {
                alpha = if (previewer?.isPresenting(groupKey, index) == true) 0f else 1f
            }
            .clip(shape)
            .background(style.codeBackground, shape)
            .border(0.5.dp, style.subtleBorderColor, shape)
            .clickable(enabled = canPreview || canRetry) {
                when {
                    canPreview -> onPreviewClick()
                    canRetry -> onRetryClick()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (loadState) {
            is ChatImageLoadState.Loaded -> {
                Image(
                    bitmap = loadState.bitmap,
                    contentDescription = item.caption ?: stringResource(R.string.rich_image_loading),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            ChatImageLoadState.Failed -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BrokenImage,
                        contentDescription = null,
                        tint = style.secondaryColor,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.rich_image_load_failed),
                        style = MiuixTheme.textStyles.footnote2.copy(fontSize = 11.sp),
                        color = style.secondaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.url.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.rich_image_tap_retry),
                            style = MiuixTheme.textStyles.footnote2.copy(fontSize = 10.sp),
                            color = style.markerColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            ChatImageLoadState.Loading -> {
                Text(
                    text = stringResource(R.string.rich_image_loading),
                    style = MiuixTheme.textStyles.footnote2.copy(fontSize = 11.sp),
                    color = style.secondaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        overlayContent()
    }
}
