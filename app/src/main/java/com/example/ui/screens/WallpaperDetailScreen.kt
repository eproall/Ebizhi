package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.example.data.model.WallpaperItem
import com.example.data.model.WallpaperTarget
import com.example.ui.viewmodel.WallpaperViewerState

private val ViewerAccent = Color(0xFFB6C4FF)
private val ViewerOnAccent = Color(0xFF122666)
private val ViewerSurface = Color(0xCC161922)
private val ViewerBackdrop = Color(0xFF090B10)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperDetailScreen(
    viewerState: WallpaperViewerState,
    favoriteUrls: Set<String>,
    isDownloading: Boolean,
    isSettingWallpaper: Boolean,
    imageLoader: ImageLoader,
    snackbarHostState: SnackbarHostState,
    onCurrentPageChanged: (Int) -> Unit,
    onBack: () -> Unit,
    onToggleFavorite: (WallpaperItem) -> Unit,
    onDownloadOriginal: (WallpaperItem) -> Unit,
    onSetWallpaper: (WallpaperItem, WallpaperTarget) -> Unit,
    onDimensionsResolved: (String, Int, Int) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val items = viewerState.items

    BackHandler(enabled = true) {
        onBack()
    }

    if (items.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ViewerBackdrop),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("未找到壁纸信息", color = Color.White)
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onBack) {
                    Text("返回")
                }
            }
        }
        return
    }

    key(viewerState.sessionId) {
        val safeInitialIndex = viewerState.initialIndex.coerceIn(0, items.lastIndex)
        val pagerState = rememberPagerState(
            initialPage = safeInitialIndex,
            pageCount = { items.size }
        )

        var showOverlay by remember { mutableStateOf(true) }
        // Default hidden so image details do not obstruct the wallpaper preview.
        var showDetailsCard by remember { mutableStateOf(false) }
        var showWallpaperSheet by remember { mutableStateOf(false) }
        var isCurrentPageZoomed by remember { mutableStateOf(false) }

        LaunchedEffect(pagerState.currentPage) {
            onCurrentPageChanged(pagerState.currentPage)
            isCurrentPageZoomed = false
        }

        val currentWallpaper = items.getOrElse(pagerState.currentPage) { items.first() }
        val isFavorite = currentWallpaper.imageUrl in favoriteUrls

        val legacyWritePermissionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                onDownloadOriginal(currentWallpaper)
            } else {
                onShowMessage("需要存储权限才能保存图片到相册")
            }
        }

        val sourceHost = remember(currentWallpaper.sourceApi) {
            runCatching { Uri.parse(currentWallpaper.sourceApi).host }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "自定义图源"
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ViewerBackdrop)
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !isCurrentPageZoomed,
                beyondViewportPageCount = 1,
                key = { index -> "${items[index].id}|${items[index].imageUrl}" },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("detail_wallpaper_pager")
            ) { pageIndex ->
                val item = items[pageIndex]
                val isCurrentPage = pageIndex == pagerState.currentPage
                ZoomableWallpaperPage(
                    item = item,
                    isCurrentPage = isCurrentPage,
                    imageLoader = imageLoader,
                    onTap = { showOverlay = !showOverlay },
                    onZoomStateChanged = { zoomed ->
                        if (isCurrentPage) {
                            isCurrentPageZoomed = zoomed
                        }
                    },
                    onDimensionsResolved = { w, h ->
                        onDimensionsResolved(item.imageUrl, w, h)
                    }
                )
            }

            // Top Bar
            AnimatedVisibility(
                visible = showOverlay,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.45f)
                        ) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("detail_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "返回",
                                    tint = Color.White
                                )
                            }
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "壁纸详情",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White
                            )
                            if (items.size > 1) {
                                Text(
                                    text = "${pagerState.currentPage + 1} / ${items.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.testTag("detail_page_counter")
                                )
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = if (showDetailsCard) {
                                ViewerAccent.copy(alpha = 0.28f)
                            } else {
                                Color.Black.copy(alpha = 0.45f)
                            }
                        ) {
                            IconButton(
                                onClick = { showDetailsCard = !showDetailsCard },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("detail_info_toggle_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = "切换图片详情",
                                    tint = if (showDetailsCard) ViewerAccent else Color.White
                                )
                            }
                        }
                    }
                }
            }

            // Snackbar anchored near top so it never overlaps the bottom action buttons.
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 66.dp, start = 16.dp, end = 16.dp)
            )

            // Bottom Action Panel (+ optional collapsible details card)
            AnimatedVisibility(
                visible = showOverlay,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = ViewerSurface
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            AnimatedVisibility(visible = showDetailsCard) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (currentWallpaper.title.isNotBlank()) {
                                        Text(
                                            text = currentWallpaper.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        DetailMetaChip(
                                            label = "尺寸分辨率",
                                            value = currentWallpaper.detailedDimensionLabel,
                                            modifier = Modifier.weight(1.2f)
                                        )
                                        DetailMetaChip(
                                            label = "原图大小",
                                            value = currentWallpaper.formattedSize,
                                            modifier = Modifier.weight(0.9f)
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        DetailMetaChip(
                                            label = "图片格式",
                                            value = currentWallpaper.formatLabel,
                                            modifier = Modifier.weight(0.8f)
                                        )
                                        DetailMetaChip(
                                            label = "图片来源",
                                            value = sourceHost,
                                            modifier = Modifier.weight(1.3f)
                                        )
                                    }
                                }
                            }

                            // Action Buttons: Favorite, Download, Set Wallpaper
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // Favorite Button
                                FilledTonalButton(
                                    onClick = { onToggleFavorite(currentWallpaper) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = if (isFavorite) {
                                            Color(0xFFBA5B3B).copy(alpha = 0.92f)
                                        } else {
                                            Color.White.copy(alpha = 0.14f)
                                        },
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("detail_favorite_button")
                                ) {
                                    Icon(
                                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                        contentDescription = if (isFavorite) "取消收藏" else "收藏",
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isFavorite) "已收藏" else "收藏",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1
                                    )
                                }

                                // Download Original Button
                                FilledTonalButton(
                                    onClick = {
                                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                            ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                                            ) != PackageManager.PERMISSION_GRANTED
                                        ) {
                                            legacyWritePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                        } else {
                                            onDownloadOriginal(currentWallpaper)
                                        }
                                    },
                                    enabled = !isDownloading,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = Color.White.copy(alpha = 0.14f),
                                        contentColor = Color.White,
                                        disabledContainerColor = Color.White.copy(alpha = 0.08f),
                                        disabledContentColor = Color.White.copy(alpha = 0.5f)
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier
                                        .weight(1.1f)
                                        .height(50.dp)
                                        .testTag("detail_download_button")
                                ) {
                                    if (isDownloading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = Color.White
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = "下载原图",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isDownloading) "下载中" else "下载原图",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1
                                    )
                                }

                                // Set Wallpaper Button (fixed high-contrast colors on dark overlay)
                                Button(
                                    onClick = { showWallpaperSheet = true },
                                    enabled = !isSettingWallpaper,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ViewerAccent,
                                        contentColor = ViewerOnAccent,
                                        disabledContainerColor = ViewerAccent.copy(alpha = 0.45f),
                                        disabledContentColor = ViewerOnAccent.copy(alpha = 0.65f)
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier
                                        .weight(1.1f)
                                        .height(50.dp)
                                        .testTag("detail_set_wallpaper_button")
                                ) {
                                    if (isSettingWallpaper) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = ViewerOnAccent
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Wallpaper,
                                            contentDescription = "设为壁纸",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isSettingWallpaper) "设置中" else "设为壁纸",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showWallpaperSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showWallpaperSheet = false },
                sheetState = sheetState
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "选择壁纸应用位置",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "将下载原图并应用到系统壁纸",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    WallpaperTargetOption(
                        icon = Icons.Rounded.Home,
                        title = "设为桌面壁纸",
                        subtitle = "仅更换主屏幕桌面背景",
                        testTag = "set_wallpaper_home_option",
                        onClick = {
                            showWallpaperSheet = false
                            onSetWallpaper(currentWallpaper, WallpaperTarget.HOME)
                        }
                    )
                    WallpaperTargetOption(
                        icon = Icons.Rounded.Lock,
                        title = "设为锁屏壁纸",
                        subtitle = "仅更换锁屏界面背景",
                        testTag = "set_wallpaper_lock_option",
                        onClick = {
                            showWallpaperSheet = false
                            onSetWallpaper(currentWallpaper, WallpaperTarget.LOCK)
                        }
                    )
                    WallpaperTargetOption(
                        icon = Icons.Rounded.PhoneAndroid,
                        title = "同时设为桌面和锁屏",
                        subtitle = "主屏幕与锁屏统一使用该壁纸",
                        testTag = "set_wallpaper_both_option",
                        onClick = {
                            showWallpaperSheet = false
                            onSetWallpaper(currentWallpaper, WallpaperTarget.BOTH)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableWallpaperPage(
    item: WallpaperItem,
    isCurrentPage: Boolean,
    imageLoader: ImageLoader,
    onTap: () -> Unit,
    onZoomStateChanged: (Boolean) -> Unit,
    onDimensionsResolved: (Int, Int) -> Unit
) {
    val context = LocalContext.current
    val loadUrl = item.displayUrl

    var scale by remember(loadUrl) { mutableFloatStateOf(1f) }
    var offset by remember(loadUrl) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && (scale != 1f || offset != Offset.Zero)) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(loadUrl) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tapPosition ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                            onZoomStateChanged(false)
                        } else {
                            val newScale = 2.2f
                            val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
                            val delta = (center - tapPosition) * (newScale - 1f)
                            scale = newScale
                            offset = clampOffset(delta, newScale, viewportSize)
                            onZoomStateChanged(true)
                        }
                    }
                )
            }
            .pointerInput(loadUrl, isCurrentPage) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2 || scale > 1.05f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                                val newOffset = if (newScale > 1.01f) {
                                    clampOffset(offset + panChange, newScale, viewportSize)
                                } else {
                                    Offset.Zero
                                }
                                scale = newScale
                                offset = newOffset
                                onZoomStateChanged(newScale > 1.05f)
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) {
                                        change.consume()
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        SubcomposeAsyncImage(
            model = remember(context, loadUrl) {
                ImageRequest.Builder(context)
                    .data(loadUrl)
                    .size(Size.ORIGINAL)
                    .crossfade(true)
                    .build()
            },
            imageLoader = imageLoader,
            contentDescription = "壁纸大图",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            loading = {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            },
            error = {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.BrokenImage,
                            contentDescription = "加载失败",
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("原图加载失败", color = Color.White.copy(alpha = 0.7f))
                    }
                }
            },
            onSuccess = { success ->
                val d = success.result.drawable
                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                    onDimensionsResolved(d.intrinsicWidth, d.intrinsicHeight)
                }
            }
        )
    }
}

private fun clampOffset(target: Offset, scale: Float, viewport: IntSize): Offset {
    if (viewport.width <= 0 || viewport.height <= 0 || scale <= 1f) return Offset.Zero
    val maxX = (viewport.width * (scale - 1f)) / 2f
    val maxY = (viewport.height * (scale - 1f)) / 2f
    return Offset(
        x = target.x.coerceIn(-maxX, maxX),
        y = target.y.coerceIn(-maxY, maxY)
    )
}

@Composable
private fun DetailMetaChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color.White.copy(alpha = 0.08f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.62f)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WallpaperTargetOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
