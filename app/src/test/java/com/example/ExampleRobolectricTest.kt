package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ApiHistoryEntity
import com.example.data.local.AppDatabase
import com.example.data.local.FavoriteWallpaperEntity
import com.example.data.local.PreferencesManager
import com.example.data.model.MAX_API_HISTORY
import com.example.data.model.ThemeMode
import com.example.data.model.WallpaperItem
import com.example.data.remote.WallpaperApiClient
import com.example.data.repository.WallpaperRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name and author metadata from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("神鬼在世", context.getString(R.string.app_name))
        assertEquals("eproall", context.getString(R.string.about_author_value))
        assertEquals("https://eproall.us.ci", context.getString(R.string.about_website_url))
    }

    @Test
    fun `wallpaper item formats dimensions and file size`() {
        val item = WallpaperItem(
            id = "1",
            imageUrl = "https://example.com/1.jpg",
            width = 1080,
            height = 2400,
            format = "jpg",
            fileSizeBytes = 2_097_152L
        )
        assertEquals("1080×2400", item.dimensionLabel)
        assertEquals("1080 × 2400 px", item.detailedDimensionLabel)
        assertEquals("2.00 MB", item.formattedSize)
        assertEquals("JPG", item.formatLabel)
        assertEquals("https://example.com/1.jpg", item.displayUrl)
    }

    @Test
    fun `theme mode storage mapping falls back to system`() {
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromStorage("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromStorage("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("system"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("unknown"))
    }

    @Test
    fun `api history trims cleanly to 100 entries`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.apiHistoryDao()
            for (i in 1..105) {
                dao.upsertHistory(
                    ApiHistoryEntity(
                        url = "https://example.com/api/$i",
                        lastUsedAt = i.toLong()
                    )
                )
            }
            dao.trimToLimit(MAX_API_HISTORY)
            val all = dao.getAllHistory().first()
            assertEquals(100, all.size)
            assertEquals("https://example.com/api/105", all.first().url)
        } finally {
            db.close()
        }
    }

    @Test
    fun `favorite dao updates missing metadata and resolves local backup uri`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val backupFile = File(context.filesDir, "test_backup.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        try {
            val dao = db.favoriteDao()
            val url = "file:///tmp/evicted_cache_file.jpg"
            dao.upsertFavorite(
                FavoriteWallpaperEntity(
                    imageUrl = url,
                    id = "fav-1",
                    width = 0,
                    height = 0,
                    format = "",
                    fileSizeBytes = 0L,
                    sourceApi = "https://example.com/api",
                    title = "Test",
                    localBackupPath = backupFile.absolutePath
                )
            )
            dao.updateMetadata(
                imageUrl = url,
                width = 1440,
                height = 3200,
                format = "PNG",
                fileSizeBytes = 12345L
            )
            val updated = dao.getFavoriteByUrl(url)!!.toDomain()
            assertEquals(1440, updated.width)
            assertEquals(3200, updated.height)
            assertEquals("PNG", updated.format)
            assertEquals(12345L, updated.fileSizeBytes)
            assertTrue(updated.displayUrl.endsWith("test_backup.jpg"))
        } finally {
            backupFile.delete()
            db.close()
        }
    }

    @Test
    fun `repository rejects invalid api urls`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val apiClient = WallpaperApiClient(context.cacheDir)
        val repository = WallpaperRepository(
            context = context,
            database = db,
            preferencesManager = PreferencesManager(context),
            apiClient = apiClient
        )
        try {
            assertTrue(repository.applyApiUrl("").isFailure)
            assertTrue(repository.applyApiUrl("not a valid url").isFailure)
            assertTrue(repository.applyApiUrl("http://").isFailure)
        } finally {
            apiClient.shutdown()
            db.close()
        }
    }

    @Test
    fun `api client preserves bmp and heif mime mappings`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val apiClient = WallpaperApiClient(context.cacheDir)
        try {
            val (bmpMime, bmpExt) = apiClient.inferFormatAndExtension(byteArrayOf(), "BMP")
            assertEquals("image/bmp", bmpMime)
            assertEquals("bmp", bmpExt)

            val (heifMime, heifExt) = apiClient.inferFormatAndExtension(byteArrayOf(), "HEIF")
            assertEquals("image/heif", heifMime)
            assertEquals("heif", heifExt)
        } finally {
            apiClient.shutdown()
        }
    }
}
