package com.example.data.local

import android.net.Uri
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.WallpaperItem
import java.io.File

@Entity(tableName = "favorites")
data class FavoriteWallpaperEntity(
    @PrimaryKey val imageUrl: String,
    val id: String,
    val width: Int,
    val height: Int,
    val format: String,
    val fileSizeBytes: Long,
    val sourceApi: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val localBackupPath: String = ""
) {
    fun toDomain(): WallpaperItem {
        val resolvedBackupUri = localBackupPath
            .takeIf { it.isNotBlank() && File(it).exists() }
            ?.let { Uri.fromFile(File(it)).toString() }
            .orEmpty()
        return WallpaperItem(
            id = id,
            imageUrl = imageUrl,
            width = width,
            height = height,
            format = format,
            fileSizeBytes = fileSizeBytes,
            sourceApi = sourceApi,
            title = title,
            localBackupUri = resolvedBackupUri
        )
    }

    companion object {
        fun fromDomain(item: WallpaperItem, localBackupPath: String = ""): FavoriteWallpaperEntity =
            FavoriteWallpaperEntity(
                imageUrl = item.imageUrl,
                id = item.id,
                width = item.width,
                height = item.height,
                format = item.format,
                fileSizeBytes = item.fileSizeBytes,
                sourceApi = item.sourceApi,
                title = item.title,
                localBackupPath = localBackupPath
            )
    }
}

@Entity(tableName = "api_history")
data class ApiHistoryEntity(
    @PrimaryKey val url: String,
    val lastUsedAt: Long = System.currentTimeMillis()
)
