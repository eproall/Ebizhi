package com.example

import com.example.data.model.ThemeMode
import com.example.data.model.WallpaperItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun wallpaperItem_formatsDimensionsAndSize() {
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
    fun themeMode_storageMappingFallsBackToSystem() {
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromStorage("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromStorage("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("system"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("unknown"))
    }
}
