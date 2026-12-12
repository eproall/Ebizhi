package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.WallpaperItem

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
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toDomain(): WallpaperItem = WallpaperItem(
        id = id,
        imageUrl = imageUrl,
        width = width,
        height = height,
        format = format,
        fileSizeBytes = fileSizeBytes,
        sourceApi = sourceApi,
        title = title
    )

    companion object {
        fun fromDomain(item: WallpaperItem): FavoriteWallpaperEntity = FavoriteWallpaperEntity(
            imageUrl = item.imageUrl,
            id = item.id,
            width = item.width,
            height = item.height,
            format = item.format,
            fileSizeBytes = item.fileSizeBytes,
            sourceApi = item.sourceApi,
            title = item.title
        )
    }
}

@Entity(tableName = "api_history")
data class ApiHistoryEntity(
    @PrimaryKey val url: String,
    val lastUsedAt: Long = System.currentTimeMillis()
)
