package com.example.data.model

import java.util.Locale

const val DEFAULT_WALLPAPER_API = "https://imgapi.cn/api.php?zd=mobile&fl=suiji"
const val PAGE_SIZE = 10
const val MAX_API_HISTORY = 100

enum class ThemeMode(val storageValue: String, val label: String) {
    SYSTEM("system", "跟随手机"),
    LIGHT("light", "白天模式"),
    DARK("dark", "深色模式");

    companion object {
        fun fromStorage(value: String?): ThemeMode {
            return entries.firstOrNull { it.storageValue == value } ?: SYSTEM
        }
    }
}

enum class WallpaperTarget(val label: String) {
    HOME("桌面壁纸"),
    LOCK("锁屏壁纸"),
    BOTH("桌面和锁屏壁纸")
}

data class WallpaperItem(
    val id: String,
    val imageUrl: String,
    val width: Int = 0,
    val height: Int = 0,
    val format: String = "",
    val fileSizeBytes: Long = 0L,
    val sourceApi: String = "",
    val title: String = "",
    val localBackupUri: String = ""
) {
    val displayUrl: String
        get() = localBackupUri.ifBlank { imageUrl }

    val dimensionLabel: String
        get() = if (width > 0 && height > 0) "${width}×${height}" else "高清原图"

    val detailedDimensionLabel: String
        get() = if (width > 0 && height > 0) "$width × $height px" else "加载中 / 未知"

    val formattedSize: String
        get() = when {
            fileSizeBytes <= 0L -> "未知"
            fileSizeBytes < 1024L -> "$fileSizeBytes B"
            fileSizeBytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", fileSizeBytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", fileSizeBytes / (1024.0 * 1024.0))
        }

    val formatLabel: String
        get() = format.ifBlank { "IMAGE" }.uppercase(Locale.US)
}

data class PageFetchResult(
    val items: List<WallpaperItem>,
    val knownTotalPages: Int? = null
)

enum class ViewerSource {
    HOME,
    FAVORITES
}
