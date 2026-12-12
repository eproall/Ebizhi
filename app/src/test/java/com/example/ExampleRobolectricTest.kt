package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ApiHistoryEntity
import com.example.data.local.AppDatabase
import com.example.data.model.MAX_API_HISTORY
import com.example.data.model.ThemeMode
import com.example.data.model.WallpaperItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name and author metadata from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("拾光壁纸", context.getString(R.string.app_name))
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
}
