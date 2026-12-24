package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ApiHistoryEntity
import com.example.data.local.AppDatabase
import com.example.data.local.FavoriteWallpaperEntity
import com.example.data.local.PreferencesManager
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
    fun `api history stores more than 100 entries without limit`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.apiHistoryDao()
            val entries = (1..150).map { i ->
                ApiHistoryEntity(
                    url = "https://example.com/api/$i",
                    lastUsedAt = i.toLong()
                )
            }
            dao.upsertAllHistory(entries)
            val all = dao.getAllHistoryOnce()
            assertEquals(150, all.size)
            assertEquals("https://example.com/api/150", all.first().url)
        } finally {
            db.close()
        }
    }

    @Test
    fun `api history backup json round trips and supports plain text with dedupe`() {
        val original = listOf(
            ApiHistoryEntity(url = "https://example.com/a", lastUsedAt = 1000L),
            ApiHistoryEntity(url = "https://example.com/b", lastUsedAt = 2000L)
        )
        val json = WallpaperRepository.encodeApiHistoryBackupJson(original, "https://example.com/b")
        val (parsed, skipped, total) = WallpaperRepository.parseApiHistoryBackup(json)
        assertEquals(2, total)
        assertEquals(0, skipped)
        assertEquals(2, parsed.size)
        assertEquals("https://example.com/a", parsed[0].url)
        assertEquals(1000L, parsed[0].lastUsedAt)
        assertEquals("https://example.com/b", parsed[1].url)
        assertEquals(2000L, parsed[1].lastUsedAt)

        val plainText = """
            # comment line
            https://example.com/c
            example.com/d
            https://example.com/c
            http://
        """.trimIndent()
        val (textParsed, textSkipped, textTotal) = WallpaperRepository.parseApiHistoryBackup(plainText)
        assertEquals(4, textTotal)
        assertEquals(1, textSkipped)
        assertEquals(2, textParsed.size)
        assertEquals("https://example.com/c", textParsed[0].url)
        assertEquals("https://example.com/d", textParsed[1].url)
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
