package com.snaptask.app.domain

import com.snaptask.app.ui.theme.wallpaperPhotoRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {

    @Test
    fun baseThemesAreOnlySystemLightDark() {
        assertEquals(
            listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK),
            ThemeMode.baseThemes,
        )
        assertTrue(ThemeMode.baseThemes.none { it.isWallpaper })
    }

    @Test
    fun wallpapersContainTwelveThemesIncludingCosmic() {
        val wallpapers = ThemeMode.wallpapers
        assertEquals(12, wallpapers.size)
        assertTrue(wallpapers.containsAll(listOf(ThemeMode.NEBULA, ThemeMode.GALAXY)))
        assertEquals(12, wallpapers.count { it.wallpaperPhotoRes() != null })
        assertTrue(wallpapers.none { it in ThemeMode.baseThemes })
        assertTrue(wallpapers.all { it.isWallpaper })
    }

    @Test
    fun wallpapersMapToDistinctDrawables() {
        val resources = ThemeMode.wallpapers.map { mode ->
            val res = mode.wallpaperPhotoRes()
            assertNotNull("Нет ресурса для ${mode.name}", res)
            res
        }
        assertEquals(12, resources.distinct().size)
        listOf(
            ThemeMode.SYSTEM,
            ThemeMode.LIGHT,
            ThemeMode.DARK,
        ).forEach { mode ->
            assertNull("Неожиданный фото-ресурс у ${mode.name}", mode.wallpaperPhotoRes())
        }
    }

    @Test
    fun labelsAreNonBlankAndUnique() {
        val labels = ThemeMode.entries.map { it.label }
        assertTrue(labels.all { it.isNotBlank() })
        assertEquals(labels.size, labels.distinct().size)
        assertFalse(ThemeMode.entries.any { it.name.isBlank() })
    }
}
