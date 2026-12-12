package com.example.data.repository

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.local.ApiHistoryEntity
import com.example.data.local.AppDatabase
import com.example.data.local.FavoriteWallpaperEntity
import com.example.data.local.PreferencesManager
import com.example.data.model.DEFAULT_WALLPAPER_API
import com.example.data.model.MAX_API_HISTORY
import com.example.data.model.PageFetchResult
import com.example.data.model.ThemeMode
import com.example.data.model.WallpaperItem
import com.example.data.model.WallpaperTarget
import com.example.data.remote.WallpaperApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class WallpaperRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val preferencesManager: PreferencesManager,
    val apiClient: WallpaperApiClient
) {
    private val favoriteDao = database.favoriteDao()
    private val historyDao = database.apiHistoryDao()

    val favorites: Flow<List<WallpaperItem>> = favoriteDao.getAllFavorites().map { list ->
        list.map { it.toDomain() }
    }

    val favoriteUrls: Flow<Set<String>> = favoriteDao.getFavoriteUrls().map { it.toSet() }

    val apiHistory: Flow<List<ApiHistoryEntity>> = historyDao.getAllHistory()

    val themeMode: Flow<ThemeMode> = preferencesManager.themeModeFlow

    val activeApiUrl: Flow<String> = preferencesManager.activeApiUrlFlow

    suspend fun ensureInitialHistorySeeded() {
        val currentHistory = historyDao.getAllHistory().first()
        if (currentHistory.isEmpty()) {
            historyDao.upsertHistory(ApiHistoryEntity(url = DEFAULT_WALLPAPER_API))
        }
    }

    suspend fun fetchWallpaperPage(apiUrl: String, page: Int): Result<PageFetchResult> {
        return runCatching {
            apiClient.fetchPage(apiUrl, page)
        }
    }

    suspend fun toggleFavorite(item: WallpaperItem): Boolean {
        val exists = favoriteDao.exists(item.imageUrl)
        if (exists) {
            favoriteDao.deleteFavoriteByUrl(item.imageUrl)
            return false
        } else {
            favoriteDao.upsertFavorite(FavoriteWallpaperEntity.fromDomain(item))
            return true
        }
    }

    suspend fun removeFavorite(imageUrl: String) {
        favoriteDao.deleteFavoriteByUrl(imageUrl)
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        preferencesManager.setThemeMode(mode)
    }

    suspend fun applyApiUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        val normalized = when {
            trimmed.isBlank() -> return Result.failure(IllegalArgumentException("请输入图片 API 地址"))
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            else -> "https://$trimmed"
        }

        preferencesManager.setActiveApiUrl(normalized)
        historyDao.upsertHistory(
            ApiHistoryEntity(
                url = normalized,
                lastUsedAt = System.currentTimeMillis()
            )
        )
        historyDao.trimToLimit(MAX_API_HISTORY)
        return Result.success(normalized)
    }

    suspend fun deleteApiHistory(url: String) {
        historyDao.deleteByUrl(url)
    }

    suspend fun clearApiHistory() {
        historyDao.clearAll()
    }

    suspend fun downloadOriginalToGallery(item: WallpaperItem): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = apiClient.downloadBytes(item.imageUrl)
            val (mimeType, ext) = apiClient.inferFormatAndExtension(bytes, item.format)
            val fileName = "shiguang_${System.currentTimeMillis()}.$ext"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/拾光壁纸")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("无法创建相册文件")

                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: throw IOException("无法写入图片数据")

                    val doneValues = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, doneValues, null, null)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
                "已保存原图至 相册/拾光壁纸/$fileName"
            } else {
                @Suppress("DEPRECATION")
                val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                val targetDir = File(picturesDir, "拾光壁纸").apply {
                    if (!exists()) mkdirs()
                }
                val targetFile = File(targetDir, fileName)
                targetFile.writeBytes(bytes)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(targetFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )
                "已保存原图至 ${targetFile.absolutePath}"
            }
        }
    }

    suspend fun setDeviceWallpaper(item: WallpaperItem, target: WallpaperTarget): Result<WallpaperTarget> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = apiClient.downloadBytes(item.imageUrl)
                val manager = WallpaperManager.getInstance(context)
                val flags = when (target) {
                    WallpaperTarget.HOME -> WallpaperManager.FLAG_SYSTEM
                    WallpaperTarget.LOCK -> WallpaperManager.FLAG_LOCK
                    WallpaperTarget.BOTH -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                }
                try {
                    manager.setStream(ByteArrayInputStream(bytes), null, true, flags)
                } catch (_: Exception) {
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ?: throw IOException("无法解码壁纸图片")
                    try {
                        manager.setBitmap(bitmap, null, true, flags)
                    } finally {
                        bitmap.recycle()
                    }
                }
                target
            }
        }
}
