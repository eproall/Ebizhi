package com.example.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.example.data.model.PAGE_SIZE
import com.example.data.model.WallpaperItem
import com.example.ui.components.PaginationBar
import com.example.ui.components.WallpaperGridCard
import com.example.ui.viewmodel.HomeFeedUiState

@Composable
fun HomeScreen(
    homeState: HomeFeedUiState,
    activeApiUrl: String,
    favoriteUrls: Set<String>,
    pendingScrollToUrl: String?,
    imageLoader: ImageLoader,
    onWallpaperClick: (WallpaperItem) -> Unit,
    onToggleFavorite: (WallpaperItem) -> Unit,
    onDimensionsResolved: (String, Int, Int) -> Unit,
    onScrollTargetConsumed: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    onRefreshPage: () -> Unit,
    onOpenApiSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gridState = rememberLazyGridState()
    var showPageJumpDialog by remember { mutableStateOf(false) }

    LaunchedEffect(homeState.currentPage) {
        if (pendingScrollToUrl == null &&
            (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)
        ) {
            gridState.scrollToItem(0)
        }
    }

    LaunchedEffect(pendingScrollToUrl, homeState.currentItems) {
        val targetUrl = pendingScrollToUrl ?: return@LaunchedEffect
        val targetIndex = homeState.currentItems.indexOfFirst { it.imageUrl == targetUrl }
        if (targetIndex >= 0) {
            val layoutInfo = gridState.layoutInfo
            val visibleInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }
            val isFullyVisible = visibleInfo != null &&
                visibleInfo.offset.y >= layoutInfo.viewportStartOffset &&
                (visibleInfo.offset.y + visibleInfo.size.height) <= layoutInfo.viewportEndOffset
            if (!isFullyVisible) {
                gridState.scrollToItem(targetIndex)
            }
            onScrollTargetConsumed()
        }
    }

    val apiHost = remember(activeApiUrl) {
        runCatching { Uri.parse(activeApiUrl).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "自定义图源"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        // Editorial Home Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "拾光壁纸",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOpenApiSettings)
                            .testTag("home_api_chip"),
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = "切换图源",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = apiHost,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Text(
                        text = "每页 $PAGE_SIZE 张",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FilledTonalIconButton(
                onClick = onRefreshPage,
                enabled = !homeState.isLoading,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("home_refresh_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新当前页"
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        AnimatedVisibility(
            visible = homeState.isLoading && homeState.currentItems.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(CircleShape),
                color = MaterialTheme.colorScheme.primary
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            when {
                homeState.isLoading && homeState.currentItems.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(40.dp),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "正在获取第 ${homeState.currentPage} 页精选壁纸...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                homeState.errorMessage != null && homeState.currentItems.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(48.dp)
                                )
                                Text(
                                    text = "壁纸加载遇到问题",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = homeState.errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    TextButton(
                                        onClick = onOpenApiSettings,
                                        modifier = Modifier.testTag("error_open_settings_button")
                                    ) {
                                        Text("检查图源设置")
                                    }
                                    Button(
                                        onClick = onRefreshPage,
                                        modifier = Modifier.testTag("error_retry_button")
                                    ) {
                                        Text("重新加载")
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val columns = if (maxWidth >= 600.dp) 3 else 2
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("home_wallpaper_grid")
                        ) {
                            items(
                                items = homeState.currentItems,
                                key = { "${it.id}|${it.imageUrl}" }
                            ) { item ->
                                WallpaperGridCard(
                                    item = item,
                                    isFavorite = item.imageUrl in favoriteUrls,
                                    imageLoader = imageLoader,
                                    onClick = { onWallpaperClick(item) },
                                    onToggleFavorite = { onToggleFavorite(item) },
                                    onDimensionsResolved = { w, h ->
                                        onDimensionsResolved(item.imageUrl, w, h)
                                    }
                                )
                            }

                            item(span = { GridItemSpan(columns) }) {
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                }
            }
        }

        // Pagination controls
        PaginationBar(
            currentPage = homeState.currentPage,
            totalPages = homeState.displayTotalPages,
            canGoPrevious = homeState.canGoPrevious,
            canGoNext = homeState.canGoNext,
            isLoading = homeState.isLoading,
            onPreviousClick = onPreviousPage,
            onNextClick = onNextPage,
            onPageIndicatorClick = { showPageJumpDialog = true },
            modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
        )
    }

    if (showPageJumpDialog) {
        PageJumpDialog(
            currentPage = homeState.currentPage,
            totalPages = homeState.displayTotalPages,
            onDismiss = { showPageJumpDialog = false },
            onJumpToPage = { page ->
                showPageJumpDialog = false
                onJumpToPage(page)
            }
        )
    }
}

@Composable
private fun PageJumpDialog(
    currentPage: Int,
    totalPages: Int,
    onDismiss: () -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    var pageInput by remember(currentPage) { mutableStateOf(currentPage.toString()) }
    val parsedPage = pageInput.trim().toIntOrNull()
    val canSubmitInput = parsedPage != null && parsedPage >= 1 &&
        (totalPages <= 1 || parsedPage <= totalPages)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "快速翻页 (共 $totalPages 页)",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "可直接输入页码跳转，或在下方选择页码。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pageInput,
                        onValueChange = { raw ->
                            pageInput = raw.filter { it.isDigit() }
                        },
                        label = { Text("输入页码") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Go
                        ),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                if (parsedPage != null && parsedPage >= 1) {
                                    onJumpToPage(parsedPage.coerceAtMost(totalPages.coerceAtLeast(1)))
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("jump_page_input")
                    )
                    Button(
                        onClick = {
                            if (parsedPage != null && parsedPage >= 1) {
                                onJumpToPage(parsedPage.coerceAtMost(totalPages.coerceAtLeast(1)))
                            }
                        },
                        enabled = canSubmitInput,
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("jump_page_confirm_button")
                    ) {
                        Text("跳转")
                    }
                }

                val dialogGridState = rememberLazyGridState(
                    initialFirstVisibleItemIndex = (currentPage - 1).coerceAtLeast(0)
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    state = dialogGridState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(count = totalPages, key = { it + 1 }) { index ->
                        val pageNum = index + 1
                        val isSelected = pageNum == currentPage
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onJumpToPage(pageNum) }
                                .testTag("jump_page_$pageNum"),
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "$pageNum",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        }
    )
}
