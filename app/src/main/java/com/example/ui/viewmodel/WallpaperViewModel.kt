package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.example.data.local.ApiHistoryEntity
import com.example.data.local.AppDatabase
import com.example.data.local.PreferencesManager
import com.example.data.model.DEFAULT_WALLPAPER_API
import com.example.data.model.ThemeMode
import com.example.data.model.WallpaperItem
import com.example.data.model.WallpaperTarget
import com.example.data.remote.WallpaperApiClient
import com.example.data.repository.WallpaperRepository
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

    private val _selectedWallpaper = MutableStateFlow<WallpaperItem?>(null)
    val selectedWallpaper: StateFlow<WallpaperItem?> = _selectedWallpaper.asStateFlow()

    private val _isDownloading = MutableStateFlow(false)
    val isDownloading: StateFlow<Boolean> = _isDownloading.asStateFlow()

    private val _isSettingWallpaper = MutableStateFlow(false)
    val isSettingWallpaper: StateFlow<Boolean> = _isSettingWallpaper.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private var fetchJob: Job? = null

    init {
        viewModelScope.launch {
            repository.ensureInitialHistorySeeded()
            val initialApi = repository.activeApiUrl.first()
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
            _homeState.update {
                it.copy(currentPage = page, errorMessage = null)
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
        fetchJob = viewModelScope.launch {
            _homeState.update {
                it.copy(
                    currentPage = page,
                    isLoading = true,
                    errorMessage = null,
                    pagesCache = if (forceRefresh) it.pagesCache - page else it.pagesCache
                )
            }

            val result = repository.fetchWallpaperPage(apiUrl, page)
            result.onSuccess { fetched ->
                _homeState.update { prev ->
                    val updatedMap = prev.pagesCache.toMutableMap().apply {
                        put(page, fetched.items)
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
                _homeState.update { prev ->
                    prev.copy(
                        isLoading = false,
                        errorMessage = err.message ?: "加载壁纸失败，请检查网络或 API 地址"
                    )
                }
            }
        }
    }

    fun updateItemDimensions(imageUrl: String, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        _homeState.update { state ->
            val updatedCache = state.pagesCache.mapValues { (_, list) ->
                list.map { item ->
                    if (item.imageUrl == imageUrl && (item.width <= 0 || item.height <= 0)) {
                        item.copy(width = width, height = height)
                    } else {
                        item
                    }
                }
            }
            state.copy(pagesCache = updatedCache)
        }
        val currentSelected = _selectedWallpaper.value
        if (currentSelected != null && currentSelected.imageUrl == imageUrl &&
            (currentSelected.width <= 0 || currentSelected.height <= 0)
        ) {
            _selectedWallpaper.value = currentSelected.copy(width = width, height = height)
        }
    }

    fun selectWallpaper(item: WallpaperItem) {
        _selectedWallpaper.value = item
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
}
