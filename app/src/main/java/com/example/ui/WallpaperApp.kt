package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.FavoritesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MineScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.WallpaperDetailScreen
import com.example.ui.theme.ShiguangWallpaperTheme
import com.example.ui.viewmodel.WallpaperViewModel
import kotlinx.coroutines.launch

object Routes {
    const val HOME = "home"
    const val MINE = "mine"
    const val DETAIL = "detail"
    const val FAVORITES = "favorites"
    const val SETTINGS = "settings"
    const val ABOUT = "about"
}

@Composable
fun WallpaperApp(
    viewModel: WallpaperViewModel = viewModel()
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val homeState by viewModel.homeState.collectAsStateWithLifecycle()
    val activeApiUrl by viewModel.activeApiUrl.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val favoriteUrls by viewModel.favoriteUrls.collectAsStateWithLifecycle()
    val apiHistory by viewModel.apiHistory.collectAsStateWithLifecycle()
    val viewerState by viewModel.viewerState.collectAsStateWithLifecycle()
    val pendingHomeScrollUrl by viewModel.pendingHomeScrollUrl.collectAsStateWithLifecycle()
    val pendingFavoritesScrollUrl by viewModel.pendingFavoritesScrollUrl.collectAsStateWithLifecycle()
    val isDownloading by viewModel.isDownloading.collectAsStateWithLifecycle()
    val isSettingWallpaper by viewModel.isSettingWallpaper.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val showMessage: (String) -> Unit = { message ->
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showTopLevelNav = currentRoute == Routes.HOME || currentRoute == Routes.MINE

    ShiguangWallpaperTheme(themeMode = themeMode) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = if (currentRoute == Routes.DETAIL) {
                    WindowInsets(0, 0, 0, 0)
                } else {
                    WindowInsets.safeDrawing
                },
                snackbarHost = {
                    if (currentRoute != Routes.DETAIL) {
                        SnackbarHost(hostState = snackbarHostState)
                    }
                },
                bottomBar = {
                    if (showTopLevelNav && !useNavigationRail) {
                        val currentDestination = navBackStackEntry?.destination
                        val isHomeSelected = currentDestination?.hierarchy?.any { it.route == Routes.HOME } == true
                        val isMineSelected = currentDestination?.hierarchy?.any { it.route == Routes.MINE } == true

                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    thickness = 0.5.dp,
                                    modifier = Modifier.align(Alignment.TopCenter)
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isHomeSelected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                navController.navigate(Routes.HOME) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                            .testTag("nav_home_tab")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                imageVector = if (isHomeSelected) Icons.Filled.Home else Icons.Outlined.Home,
                                                contentDescription = "首页",
                                                tint = if (isHomeSelected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "首页",
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = if (isHomeSelected) FontWeight.SemiBold else FontWeight.Medium
                                                ),
                                                color = if (isHomeSelected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 1
                                            )
                                        }
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isMineSelected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                navController.navigate(Routes.MINE) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                            .testTag("nav_mine_tab")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                imageVector = if (isMineSelected) Icons.Filled.Person else Icons.Outlined.Person,
                                                contentDescription = "我的",
                                                tint = if (isMineSelected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "我的",
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = if (isMineSelected) FontWeight.SemiBold else FontWeight.Medium
                                                ),
                                                color = if (isMineSelected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                ) {
                    if (showTopLevelNav && useNavigationRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            val currentDestination = navBackStackEntry?.destination
                            NavigationRailItem(
                                selected = currentDestination?.hierarchy?.any { it.route == Routes.HOME } == true,
                                onClick = {
                                    navController.navigate(Routes.HOME) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    val selected = currentDestination?.hierarchy?.any { it.route == Routes.HOME } == true
                                    Icon(
                                        imageVector = if (selected) Icons.Filled.Home else Icons.Outlined.Home,
                                        contentDescription = "首页"
                                    )
                                },
                                label = { Text("首页") },
                                modifier = Modifier.testTag("rail_home_tab")
                            )
                            NavigationRailItem(
                                selected = currentDestination?.hierarchy?.any { it.route == Routes.MINE } == true,
                                onClick = {
                                    navController.navigate(Routes.MINE) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    val selected = currentDestination?.hierarchy?.any { it.route == Routes.MINE } == true
                                    Icon(
                                        imageVector = if (selected) Icons.Filled.Person else Icons.Outlined.Person,
                                        contentDescription = "我的"
                                    )
                                },
                                label = { Text("我的") },
                                modifier = Modifier.testTag("rail_mine_tab")
                            )
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        NavHost(
                            navController = navController,
                            startDestination = Routes.HOME
                        ) {
                            composable(Routes.HOME) {
                                HomeScreen(
                                    homeState = homeState,
                                    activeApiUrl = activeApiUrl,
                                    favoriteUrls = favoriteUrls,
                                    pendingScrollToUrl = pendingHomeScrollUrl,
                                    imageLoader = viewModel.imageLoader,
                                    onWallpaperClick = { item ->
                                        viewModel.openWallpaperFromHome(item)
                                        navController.navigate(Routes.DETAIL)
                                    },
                                    onToggleFavorite = { item ->
                                        viewModel.toggleFavorite(item)
                                    },
                                    onDimensionsResolved = { url, w, h ->
                                        viewModel.updateItemDimensions(url, w, h)
                                    },
                                    onScrollTargetConsumed = {
                                        viewModel.consumePendingHomeScrollUrl()
                                    },
                                    onPreviousPage = { viewModel.goToPreviousPage() },
                                    onNextPage = { viewModel.goToNextPage() },
                                    onJumpToPage = { page -> viewModel.jumpToPage(page) },
                                    onRefreshPage = { viewModel.refreshCurrentPage() },
                                    onOpenApiSettings = {
                                        navController.navigate(Routes.SETTINGS)
                                    }
                                )
                            }

                            composable(Routes.MINE) {
                                MineScreen(
                                    favoritesCount = favorites.size,
                                    themeMode = themeMode,
                                    activeApiUrl = activeApiUrl,
                                    onOpenFavorites = { navController.navigate(Routes.FAVORITES) },
                                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                                    onOpenAbout = { navController.navigate(Routes.ABOUT) }
                                )
                            }

                            composable(Routes.DETAIL) {
                                WallpaperDetailScreen(
                                    viewerState = viewerState,
                                    favoriteUrls = favoriteUrls,
                                    isDownloading = isDownloading,
                                    isSettingWallpaper = isSettingWallpaper,
                                    imageLoader = viewModel.imageLoader,
                                    snackbarHostState = snackbarHostState,
                                    onCurrentPageChanged = { index ->
                                        viewModel.onViewerPageChanged(index)
                                    },
                                    onBack = {
                                        viewModel.markReturnScrollTarget()
                                        navController.popBackStack()
                                    },
                                    onToggleFavorite = { item -> viewModel.toggleFavorite(item) },
                                    onDownloadOriginal = { item -> viewModel.downloadWallpaper(item) },
                                    onSetWallpaper = { item, target ->
                                        viewModel.setWallpaper(item, target)
                                    },
                                    onDimensionsResolved = { url, w, h ->
                                        viewModel.updateItemDimensions(url, w, h)
                                    },
                                    onShowMessage = showMessage
                                )
                            }

                            composable(Routes.FAVORITES) {
                                FavoritesScreen(
                                    favorites = favorites,
                                    pendingScrollToUrl = pendingFavoritesScrollUrl,
                                    imageLoader = viewModel.imageLoader,
                                    onBack = { navController.popBackStack() },
                                    onWallpaperClick = { item ->
                                        viewModel.openWallpaperFromFavorites(item)
                                        navController.navigate(Routes.DETAIL)
                                    },
                                    onToggleFavorite = { item -> viewModel.toggleFavorite(item) },
                                    onDimensionsResolved = { url, w, h ->
                                        viewModel.updateItemDimensions(url, w, h)
                                    },
                                    onScrollTargetConsumed = {
                                        viewModel.consumePendingFavoritesScrollUrl()
                                    },
                                    onBrowseHome = {
                                        navController.navigate(Routes.HOME) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }

                            composable(Routes.SETTINGS) {
                                SettingsScreen(
                                    themeMode = themeMode,
                                    activeApiUrl = activeApiUrl,
                                    apiHistory = apiHistory,
                                    onBack = { navController.popBackStack() },
                                    onSelectTheme = { mode -> viewModel.setThemeMode(mode) },
                                    onApplyApiUrl = { url -> viewModel.applyApiUrl(url) },
                                    onDeleteHistoryItem = { url -> viewModel.deleteApiHistory(url) },
                                    onClearHistory = { viewModel.clearApiHistory() },
                                    onImportHistory = { uri -> viewModel.importApiHistory(uri) },
                                    onExportHistory = { uri -> viewModel.exportApiHistory(uri) }
                                )
                            }

                            composable(Routes.ABOUT) {
                                AboutScreen(
                                    onBack = { navController.popBackStack() },
                                    onShowMessage = showMessage
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
