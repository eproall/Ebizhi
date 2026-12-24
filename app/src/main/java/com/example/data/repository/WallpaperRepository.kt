package com.example.data.repository

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.local.ApiHistoryEntity
import com.example.data.local.AppDatabase
import com.example.data.local.FavoriteWallpaperEntity
import com.example.data.local.PreferencesManager
import com.example.data.model.DEFAULT_WALLPAPER_API
import com.example.data.model.PageFetchResult
import com.example.data.model.ThemeMode
import com.example.data.model.WallpaperItem
import com.example.data.model.WallpaperTarget
import com.example.data.remote.WallpaperApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import kotlin.math.max

data class ApiHistoryImportResult(
    val importedCount: Int,
    val skippedCount: Int,
    val totalInFile: Int
)

class WallpaperRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val preferencesManager: PreferencesManager,
    val apiClient: WallpaperApiClient
) {
    private val favoriteDao = database.favoriteDao()
    private val historyDao = database.apiHistoryDao()

    private val favoritesMediaDir: File
        get() = File(context.filesDir, "saved_favorites").apply {
            if (!exists()) mkdirs()
        }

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
        return runCancellableCatching {
            apiClient.fetchPage(apiUrl, page)
        }
    }

    suspend fun toggleFavorite(item: WallpaperItem): Boolean = withContext(Dispatchers.IO) {
        val existing = favoriteDao.getFavoriteByUrl(item.imageUrl)
        if (existing != null) {
            favoriteDao.deleteFavoriteByUrl(item.imageUrl)
            deleteLocalBackupIfOwned(existing.localBackupPath)
            false
        } else {
            val backupPath = createLocalBackupIfNeeded(item)
            favoriteDao.upsertFavorite(FavoriteWallpaperEntity.fromDomain(item, backupPath))
            true
        }
    }

    suspend fun removeFavorite(imageUrl: String) = withContext(Dispatchers.IO) {
        val existing = favoriteDao.getFavoriteByUrl(imageUrl)
        favoriteDao.deleteFavoriteByUrl(imageUrl)
        if (existing != null) {
            deleteLocalBackupIfOwned(existing.localBackupPath)
        }
    }

    suspend fun updateFavoriteMetadata(
        imageUrl: String,
        width: Int,
        height: Int,
        format: String = "",
        fileSizeBytes: Long = 0L
    ) = withContext(Dispatchers.IO) {
        if (width <= 0 && height <= 0 && format.isBlank() && fileSizeBytes <= 0L) return@withContext
        favoriteDao.updateMetadata(
            imageUrl = imageUrl,
            width = width,
            height = height,
            format = format,
            fileSizeBytes = fileSizeBytes
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        preferencesManager.setThemeMode(mode)
    }

    suspend fun applyApiUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("请输入图片 API 地址"))
        }
        val normalized = normalizeAndValidateApiUrl(trimmed)
            ?: return Result.failure(IllegalArgumentException("请输入有效的图片 API 地址（如 https://...）"))

        preferencesManager.setActiveApiUrl(normalized)
        historyDao.upsertHistory(
            ApiHistoryEntity(
                url = normalized,
                lastUsedAt = System.currentTimeMillis()
            )
        )
        return Result.success(normalized)
    }

    suspend fun deleteApiHistory(url: String) {
        historyDao.deleteByUrl(url)
    }

    suspend fun clearApiHistory() {
        historyDao.clearAll()
    }

    suspend fun exportApiHistoryToUri(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCancellableCatching {
            val entries = historyDao.getAllHistoryOnce()
            val currentActive = preferencesManager.activeApiUrlFlow.first()
            val json = encodeApiHistoryBackupJson(entries, currentActive)
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            } ?: throw IOException("无法写入备份文件")
            entries.size
        }
    }

    suspend fun importApiHistoryFromUri(uri: Uri): Result<ApiHistoryImportResult> = withContext(Dispatchers.IO) {
        runCancellableCatching {
            val rawText = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BACKUP_FILE_BYTES) {
                        throw IllegalArgumentException("备份文件过大（超过 5 MB）")
                    }
                    out.write(buffer, 0, read)
                }
                out.toString(StandardCharsets.UTF_8.name())
            } ?: throw IOException("无法读取备份文件")

            val (validEntries, skippedCount, totalInFile) = parseApiHistoryBackup(rawText)
            if (validEntries.isEmpty()) {
                throw IllegalArgumentException("备份文件中未找到有效的 API 地址")
            }
            historyDao.upsertAllHistory(validEntries)
            ApiHistoryImportResult(
                importedCount = validEntries.size,
                skippedCount = skippedCount,
                totalInFile = totalInFile
            )
        }
    }

    companion object {
        private const val BACKUP_FORMAT_VERSION = 1
        private const val MAX_BACKUP_FILE_BYTES = 5 * 1024 * 1024

        fun normalizeAndValidateApiUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) return null
            val normalized = when {
                trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
                else -> "https://$trimmed"
            }
            val parsed = normalized.toHttpUrlOrNull() ?: return null
            if ((parsed.scheme != "http" && parsed.scheme != "https") || parsed.host.isBlank()) {
                return null
            }
            return normalized
        }

        fun encodeApiHistoryBackupJson(
            entries: List<ApiHistoryEntity>,
            activeApiUrl: String = ""
        ): String {
            val historyArray = JSONArray()
            entries.forEach { entry ->
                historyArray.put(
                    JSONObject().apply {
                        put("url", entry.url)
                        put("lastUsedAt", entry.lastUsedAt)
                    }
                )
            }
            return JSONObject().apply {
                put("version", BACKUP_FORMAT_VERSION)
                put("app", "神鬼在世")
                put("exportedAt", System.currentTimeMillis())
                if (activeApiUrl.isNotBlank()) {
                    put("activeApiUrl", activeApiUrl)
                }
                put("history", historyArray)
            }.toString(2)
        }

        fun parseApiHistoryBackup(
            rawText: String,
            fallbackTimestamp: Long = System.currentTimeMillis()
        ): Triple<List<ApiHistoryEntity>, Int, Int> {
            val trimmed = rawText.removePrefix("\uFEFF").trim()
            if (trimmed.isEmpty()) {
                return Triple(emptyList(), 0, 0)
            }

            val deduped = linkedMapOf<String, Long>()
            var skippedCount = 0
            var totalInFile = 0

            fun recordCandidate(rawUrl: String?, rawTimestamp: Long?) {
                val candidate = rawUrl?.trim().orEmpty()
                if (candidate.isEmpty()) return
                totalInFile++
                val normalized = normalizeAndValidateApiUrl(candidate)
                if (normalized == null) {
                    skippedCount++
                    return
                }
                val ts = rawTimestamp?.takeIf { it > 0L } ?: fallbackTimestamp
                val existing = deduped[normalized]
                if (existing == null || ts > existing) {
                    deduped[normalized] = ts
                }
            }

            fun parseJsonArray(array: JSONArray) {
                for (i in 0 until array.length()) {
                    when (val elem = array.opt(i)) {
                        is String -> recordCandidate(elem, fallbackTimestamp - i)
                        is JSONObject -> {
                            val url = elem.optString("url")
                            val lastUsedAt = if (elem.has("lastUsedAt")) {
                                elem.optLong("lastUsedAt", fallbackTimestamp - i)
                            } else {
                                fallbackTimestamp - i
                            }
                            recordCandidate(url, lastUsedAt)
                        }
                    }
                }
            }

            val parsedAsJson = when {
                trimmed.startsWith("{") -> runCatching {
                    val root = JSONObject(trimmed)
                    val historyArray = root.optJSONArray("history")
                    if (historyArray != null) {
                        parseJsonArray(historyArray)
                    } else {
                        val fallbackUrl = root.optString("activeApiUrl")
                        if (fallbackUrl.isNotBlank()) {
                            recordCandidate(fallbackUrl, fallbackTimestamp)
                        }
                    }
                    true
                }.getOrDefault(false)

                trimmed.startsWith("[") -> runCatching {
                    parseJsonArray(JSONArray(trimmed))
                    true
                }.getOrDefault(false)

                else -> false
            }

            if (!parsedAsJson) {
                trimmed.lineSequence().forEachIndexed { index, line ->
                    val clean = line.trim()
                    if (clean.isNotEmpty() && !clean.startsWith("#")) {
                        recordCandidate(clean, fallbackTimestamp - index)
                    }
                }
            }

            val entities = deduped.entries.map { (url, ts) ->
                ApiHistoryEntity(url = url, lastUsedAt = ts)
            }
            return Triple(entities, skippedCount, totalInFile)
        }
    }

    suspend fun downloadOriginalToGallery(item: WallpaperItem): Result<String> = withContext(Dispatchers.IO) {
        runCancellableCatching {
            val bytes = apiClient.downloadBytes(item.displayUrl)
            val (mimeType, ext) = apiClient.inferFormatAndExtension(bytes, item.format)
            val fileName = "shiguang_${System.currentTimeMillis()}.$ext"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/神鬼在世")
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
                "已保存原图至 相册/神鬼在世/$fileName"
            } else {
                @Suppress("DEPRECATION")
                val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                val targetDir = File(picturesDir, "神鬼在世").apply {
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
            runCancellableCatching {
                val bytes = apiClient.downloadBytes(item.displayUrl)
                val manager = WallpaperManager.getInstance(context)
                val flags = when (target) {
                    WallpaperTarget.HOME -> WallpaperManager.FLAG_SYSTEM
                    WallpaperTarget.LOCK -> WallpaperManager.FLAG_LOCK
                    WallpaperTarget.BOTH -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                }
                try {
                    manager.setStream(ByteArrayInputStream(bytes), null, true, flags)
                } catch (_: Exception) {
                    val bitmap = decodeSampledBitmap(bytes)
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

    private fun decodeSampledBitmap(bytes: ByteArray): android.graphics.Bitmap? {
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOptions)
        val outWidth = boundsOptions.outWidth
        val outHeight = boundsOptions.outHeight
        if (outWidth <= 0 || outHeight <= 0) {
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }

        val metrics = context.resources.displayMetrics
        val maxDim = (max(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1080) * 2)
            .coerceAtMost(4096)

        var sampleSize = 1
        while (outWidth / sampleSize > maxDim || outHeight / sampleSize > maxDim) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
    }

    private fun createLocalBackupIfNeeded(item: WallpaperItem): String {
        val sourceUrl = item.displayUrl
        if (!sourceUrl.startsWith("file://")) return ""
        val sourcePath = Uri.parse(sourceUrl).path ?: return ""
        val sourceFile = File(sourcePath)
        if (!sourceFile.exists()) return ""

        val ext = sourceFile.extension.ifBlank { "jpg" }
        val fileName = "fav_${item.imageUrl.hashCode().toUInt().toString(16)}.$ext"
        val backupFile = File(favoritesMediaDir, fileName)
        return runCatching {
            if (!backupFile.exists() || backupFile.length() != sourceFile.length()) {
                sourceFile.copyTo(backupFile, overwrite = true)
            }
            backupFile.absolutePath
        }.getOrDefault("")
    }

    private fun deleteLocalBackupIfOwned(path: String) {
        if (path.isBlank()) return
        runCatching {
            val file = File(path)
            val parent = file.parentFile?.canonicalPath
            val expectedDir = favoritesMediaDir.canonicalPath
            if (parent == expectedDir && file.exists()) {
                file.delete()
            }
        }
    }

    private inline fun <T> runCancellableCatching(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
