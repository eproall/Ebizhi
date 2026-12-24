package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites ORDER BY createdAt DESC")
    fun getAllFavorites(): Flow<List<FavoriteWallpaperEntity>>

    @Query("SELECT imageUrl FROM favorites")
    fun getFavoriteUrls(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFavorite(item: FavoriteWallpaperEntity)

    @Query("SELECT * FROM favorites WHERE imageUrl = :imageUrl LIMIT 1")
    suspend fun getFavoriteByUrl(imageUrl: String): FavoriteWallpaperEntity?

    @Query("DELETE FROM favorites WHERE imageUrl = :imageUrl")
    suspend fun deleteFavoriteByUrl(imageUrl: String)

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE imageUrl = :imageUrl)")
    suspend fun exists(imageUrl: String): Boolean

    @Query(
        """
        UPDATE favorites
        SET width = CASE WHEN :width > 0 THEN :width ELSE width END,
            height = CASE WHEN :height > 0 THEN :height ELSE height END,
            format = CASE WHEN :format != '' THEN :format ELSE format END,
            fileSizeBytes = CASE WHEN :fileSizeBytes > 0 THEN :fileSizeBytes ELSE fileSizeBytes END
        WHERE imageUrl = :imageUrl
        """
    )
    suspend fun updateMetadata(
        imageUrl: String,
        width: Int,
        height: Int,
        format: String,
        fileSizeBytes: Long
    )
}

@Dao
interface ApiHistoryDao {
    @Query("SELECT * FROM api_history ORDER BY lastUsedAt DESC")
    fun getAllHistory(): Flow<List<ApiHistoryEntity>>

    @Query("SELECT * FROM api_history ORDER BY lastUsedAt DESC")
    suspend fun getAllHistoryOnce(): List<ApiHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entry: ApiHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllHistory(entries: List<ApiHistoryEntity>)

    @Query("DELETE FROM api_history WHERE url = :url")
    suspend fun deleteByUrl(url: String)

    @Query("DELETE FROM api_history")
    suspend fun clearAll()
}
