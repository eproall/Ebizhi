package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.example.data.local.ApiHistoryEntity
import com.example.data.local.AppDatabase
import com.example.data.local.PreferencesManager
import com.example.data.model.DEFAULT_WALLPAPER_API
import com.example.data.model.ThemeMode
import com.example.data.model.ViewerSource
import com.example.data.model.WallpaperItem
import com.example.data.model.WallpaperTarget
import com.example.data.remote.WallpaperApiClient
import com.example.data.repository.WallpaperRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

data class HomeFeedUiState(
    val currentPage: Int = 1,
    val knownTotalPages: Int? = null,
    val pagesCache: Map<Int, List<WallpaperItem>> = emptyMap(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null
) {
    val currentItems: List<WallpaperItem>
        get() = pagesCache[currentPage].orEmpty()

    val displayTotalPages: Int
        get() = maxOf(knownTotalPages ?: 1, pagesCache.keys.maxOrNull() ?: 1, currentPage)

    val canGoPrevious: Boolean
        get() = currentPage > 1 && !isLoading

    val canGoNext: Boolean
        get() = !isLoading && (knownTotalPages == null || currentPage < knownTotalPages)
}

data class WallpaperViewerState(
    val source: ViewerSource = ViewerSource.HOME,
    val items: List<WallpaperItem> = emptyList(),
    val initialIndex: Int = 0,
    val currentIndex: Int = 0,
    val originPage: Int = 1,
    val sessionId: Long = 0L
) {
    val currentWallpaper: WallpaperItem?
        get() = items.getOrNull(currentIndex)
}

class WallpaperViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val preferencesManager = PreferencesManager(application)
    private val apiClient = WallpaperApiClient(application.cacheDir)
    private val repository = WallpaperRepository(
        context = application,
        database = database,
        preferencesManager = preferencesManager,
        apiClient = apiClient
    )

    val imageLoader: ImageLoader = ImageLoader.Builder(application)
        .okHttpClient(apiClient.httpClient)
        .crossfade(true)
        .build()

    val themeMode: StateFlow<ThemeMode> = repository.themeMode.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ThemeMode.SYSTEM
    )

    val activeApiUrl: StateFlow<String> = repository.activeApiUrl.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DEFAULT_WALLPAPER_API
    )

    val favorites: StateFlow<List<WallpaperItem>> = repository.favorites.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val favoriteUrls: StateFlow<Set<String>> = repository.favoriteUrls.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptySet()
    )

    val apiHistory: StateFlow<List<ApiHistoryEntity>> = repository.apiHistory.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _homeState = MutableStateFlow(HomeFeedUiState(isLoading = true))
    val homeState: StateFlow<HomeFeedUiState> = _homeState.asStateFlow()

    private val _viewerState = MutableStateFlow(WallpaperViewerState())
    val viewerState: StateFlow<WallpaperViewerState> = _viewerState.asStateFlow()

    private val _pendingHomeScrollUrl = MutableStateFlow<String?>(null)
    val pendingHomeScrollUrl: StateFlow<String?> = _pendingHomeScrollUrl.asStateFlow()

    private val _pendingFavoritesScrollUrl = MutableStateFlow<String?>(null)
    val pendingFavoritesScrollUrl: StateFlow<String?> = _pendingFavoritesScrollUrl.asStateFlow()

    private val _isDownloading = MutableStateFlow(false)
    val isDownloading: StateFlow<Boolean> = _isDownloading.asStateFlow()

    private val _isSettingWallpaper = MutableStateFlow(false)
    val isSettingWallpaper: StateFlow<Boolean> = _isSettingWallpaper.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private var fetchJob: Job? = null
    private var fetchRequestId: Long = 0L
    private var userChangedApi = false
    private var nextViewerSessionId: Long = 1L

    init {
        viewModelScope.launch {
            repository.ensureInitialHistorySeeded()
            if (userChangedApi) return@launch
            val initialApi = repository.activeApiUrl.first()
            if (userChangedApi) return@launch
            loadPageInternal(apiUrl = initialApi, page = 1, forceRefresh = true)
        }
    }

    fun goToPreviousPage() {
        val current = _homeState.value.currentPage
        if (current > 1 && !_homeState.value.isLoading) {
            jumpToPage(current - 1)
        }
    }

    fun goToNextPage() {
        val state = _homeState.value
        if (!state.isLoading && (state.knownTotalPages == null || state.currentPage < state.knownTotalPages)) {
            jumpToPage(state.currentPage + 1)
        }
    }

    fun jumpToPage(page: Int) {
        if (page < 1) return
        val cached = _homeState.value.pagesCache[page]
        if (!cached.isNullOrEmpty()) {
            // Cancel any in-flight request so it cannot jump the user away from the selected cached page.
            fetchJob?.cancel()
            fetchRequestId++
            _homeState.update {
                it.copy(currentPage = page, isLoading = false, errorMessage = null)
            }
        } else {
            loadPageInternal(activeApiUrl.value, page = page, forceRefresh = false)
        }
    }

    fun refreshCurrentPage() {
        val page = _homeState.value.currentPage
        loadPageInternal(activeApiUrl.value, page = page, forceRefresh = true)
    }

    private fun loadPageInternal(apiUrl: String, page: Int, forceRefresh: Boolean) {
        fetchJob?.cancel()
        val requestId = ++fetchRequestId
        fetchJob = viewModelScope.launch {
            _homeState.update {
                it.copy(
                    currentPage = page,
                    isLoading = true,
                    errorMessage = null,
                    pagesCache = if (forceRefresh) it.pagesCache - page else it.pagesCache
                )
            }

            try {
                val result = repository.fetchWallpaperPage(apiUrl, page)
                if (requestId != fetchRequestId) return@launch
                result.onSuccess { fetched ->
                    _homeState.update { prev ->
                        val updatedMap = prev.pagesCache.toMutableMap().apply {
                            put(page, fetched.items)
                            if (size > MAX_CACHED_PAGES) {
                                val keysToDrop = keys
                                    .filter { it != page }
                                    .sortedByDescending { abs(it - page) }
                                    .take(size - MAX_CACHED_PAGES)
                                keysToDrop.forEach { remove(it) }
                            }
                        }
                        prev.copy(
                            currentPage = page,
                            knownTotalPages = fetched.knownTotalPages ?: prev.knownTotalPages,
                            pagesCache = updatedMap,
                            isLoading = false,
                            errorMessage = null
                        )
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    _homeState.update { prev ->
                        prev.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "加载壁纸失败，请检查网络或 API 地址"
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun updateItemDimensions(imageUrl: String, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return

        // Update only pages that actually contain an item missing dimensions to avoid unnecessary copies.
        _homeState.update { state ->
            var changed = false
            val updatedCache = state.pagesCache.mapValues { (_, list) ->
                var listChanged = false
                val newList = list.map { item ->
                    if (item.imageUrl == imageUrl && (item.width <= 0 || item.height <= 0)) {
                        listChanged = true
                        item.copy(width = width, height = height)
                    } else {
                        item
                    }
                }
                if (listChanged) {
                    changed = true
                    newList
                } else {
                    list
                }
            }
            if (changed) state.copy(pagesCache = updatedCache) else state
        }

        _viewerState.update { viewer ->
            val idx = viewer.items.indexOfFirst { it.imageUrl == imageUrl }
            if (idx == -1) return@update viewer
            val existing = viewer.items[idx]
            if (existing.width > 0 && existing.height > 0) return@update viewer
            val updatedItems = viewer.items.toMutableList().apply {
                this[idx] = existing.copy(width = width, height = height)
            }
            viewer.copy(items = updatedItems)
        }

        if (imageUrl in favoriteUrls.value) {
            viewModelScope.launch {
                repository.updateFavoriteMetadata(imageUrl, width, height)
            }
        }
    }

    fun openWallpaperFromHome(item: WallpaperItem) {
        val state = _homeState.value
        val items = state.currentItems.ifEmpty { listOf(item) }
        val index = items.indexOfFirst { it.imageUrl == item.imageUrl }.coerceAtLeast(0)
        _viewerState.value = WallpaperViewerState(
            source = ViewerSource.HOME,
            items = items,
            initialIndex = index,
            currentIndex = index,
            originPage = state.currentPage,
            sessionId = nextViewerSessionId++
        )
    }

    fun openWallpaperFromFavorites(item: WallpaperItem) {
        val items = favorites.value.ifEmpty { listOf(item) }
        val index = items.indexOfFirst { it.imageUrl == item.imageUrl }.coerceAtLeast(0)
        _viewerState.value = WallpaperViewerState(
            source = ViewerSource.FAVORITES,
            items = items,
            initialIndex = index,
            currentIndex = index,
            sessionId = nextViewerSessionId++
        )
    }

    fun onViewerPageChanged(index: Int) {
        _viewerState.update { viewer ->
            if (index !in viewer.items.indices || viewer.currentIndex == index) {
                viewer
            } else {
                viewer.copy(currentIndex = index)
            }
        }
    }

    fun markReturnScrollTarget() {
        val viewer = _viewerState.value
        val currentUrl = viewer.currentWallpaper?.imageUrl ?: return
        when (viewer.source) {
            ViewerSource.HOME -> _pendingHomeScrollUrl.value = currentUrl
            ViewerSource.FAVORITES -> _pendingFavoritesScrollUrl.value = currentUrl
        }
    }

    fun consumePendingHomeScrollUrl() {
        _pendingHomeScrollUrl.value = null
    }

    fun consumePendingFavoritesScrollUrl() {
        _pendingFavoritesScrollUrl.value = null
    }

    fun toggleFavorite(item: WallpaperItem) {
        viewModelScope.launch {
            val added = repository.toggleFavorite(item)
            _messages.emit(if (added) "已添加到我的收藏" else "已取消收藏")
        }
    }

    fun downloadWallpaper(item: WallpaperItem) {
        if (_isDownloading.value) return
        viewModelScope.launch {
            _isDownloading.value = true
            val result = repository.downloadOriginalToGallery(item)
            _isDownloading.value = false
            result.onSuccess { msg ->
                _messages.emit(msg)
            }.onFailure { err ->
                _messages.emit("下载失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun setWallpaper(item: WallpaperItem, target: WallpaperTarget) {
        if (_isSettingWallpaper.value) return
        viewModelScope.launch {
            _isSettingWallpaper.value = true
            val result = repository.setDeviceWallpaper(item, target)
            _isSettingWallpaper.value = false
            result.onSuccess {
                _messages.emit("已成功设为${target.label}")
            }.onFailure { err ->
                _messages.emit("设置壁纸失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(mode)
        }
    }

    fun applyApiUrl(url: String, onApplied: (() -> Unit)? = null) {
        viewModelScope.launch {
            val result = repository.applyApiUrl(url)
            result.onSuccess { normalized ->
                userChangedApi = true
                _pendingHomeScrollUrl.value = null
                _homeState.value = HomeFeedUiState(isLoading = true)
                loadPageInternal(normalized, page = 1, forceRefresh = true)
                _messages.emit("已应用图源并刷新首页")
                onApplied?.invoke()
            }.onFailure { err ->
                _messages.emit(err.message ?: "API 地址无效")
            }
        }
    }

    fun deleteApiHistory(url: String) {
        viewModelScope.launch {
            repository.deleteApiHistory(url)
            _messages.emit("已删除该历史记录")
        }
    }

    fun clearApiHistory() {
        viewModelScope.launch {
            repository.clearApiHistory()
            _messages.emit("已清空历史记录")
        }
    }

    fun exportApiHistory(uri: Uri) {
        viewModelScope.launch {
            repository.exportApiHistoryToUri(uri)
                .onSuccess { count ->
                    _messages.emit("已导出 $count 条 API 历史记录备份")
                }
                .onFailure { err ->
                    _messages.emit("导出失败：${err.message ?: "未知错误"}")
                }
        }
    }

    fun importApiHistory(uri: Uri) {
        viewModelScope.launch {
            repository.importApiHistoryFromUri(uri)
                .onSuccess { result ->
                    val message = if (result.skippedCount > 0) {
                        "已导入 ${result.importedCount} 条 API 历史记录（跳过 ${result.skippedCount} 条无效地址）"
                    } else {
                        "已导入 ${result.importedCount} 条 API 历史记录"
                    }
                    _messages.emit(message)
                }
                .onFailure { err ->
                    _messages.emit("导入失败：${err.message ?: "未知错误"}")
                }
        }
    }

    override fun onCleared() {
        super.onCleared()
        imageLoader.shutdown()
        apiClient.shutdown()
    }

    companion object {
        private const val MAX_CACHED_PAGES = 20
    }
}
