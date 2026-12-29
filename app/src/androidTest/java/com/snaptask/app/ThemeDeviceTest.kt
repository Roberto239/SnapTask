package com.snaptask.app

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.snaptask.app.domain.ThemeMode
import com.snaptask.app.ui.components.*
import com.snaptask.app.ui.theme.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ThemeDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun controlsOnEveryWallpaper() {
        assumeTrue(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "com.snaptask.app.testbed")
        compose.activityRule.scenario.onActivity { it.keepTestVisible() }
        val mode = mutableStateOf(ThemeMode.LIGHT)
        var clicked = 0
        lateinit var colors: ColorScheme
        var wallpaper: ThemeMode? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                SnapTaskTheme(mode.value) {
                    val scheme = MaterialTheme.colorScheme
                    val current = LocalWallpaperTheme.current
                    SideEffect { colors = scheme; wallpaper = current }
                    Box(Modifier.fillMaxSize().background(scheme.background)) {
                        WallpaperBackground(mode.value)
                        Column(Modifier.fillMaxSize().snapScreenBackground().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Задачи", Modifier.snapHeaderSurface(), color = scheme.onSurface)
                            OutlinedTextField("Встреча", {}, Modifier.fillMaxWidth().testTag("field"),
                                colors = snapFieldColors())
                            SnapChoiceChip(false, { clicked++ }, "Завтра", Modifier.fillMaxWidth().testTag("chip"))
                            Button({ clicked++ }, Modifier.fillMaxWidth().testTag("save")) { Text("Сохранить") }
                            Box(Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh).testTag("card").padding(16.dp)) {
                                Text("Календарь", color = scheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
        val failures = mutableListOf<String>()
        for (theme in ThemeMode.entries) {
            compose.runOnIdle { mode.value = theme }
            compose.waitForIdle()
            // PixelCopy samples the displayed frame. Measure the resting state before any taps.
            android.os.SystemClock.sleep(120)
            assertEquals(theme.takeIf { it.isWallpaper }, wallpaper)
            fun contrast(foreground: Color, background: Color): Float {
                val a = foreground.compositeOver(background).luminance()
                val b = background.luminance()
                return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
            }
            fun sample(tag: String, foreground: Color): Float {
                val node = compose.onNodeWithTag(tag).assertIsDisplayed()
                val pixels = node.captureToImage().toPixelMap()
                return contrast(foreground, pixels[pixels.width * 9 / 10, pixels.height / 2])
            }
            val ratios = listOf(sample("field", colors.onSurface), sample("chip", colors.onSurface),
                sample("card", colors.onSurface), sample("save", colors.onPrimary),
                contrast(colors.inversePrimary, colors.inverseSurface))
            Log.i("SnapTaskThemeQA", "$theme $ratios")
            if (ratios.min() < 4.5f) failures += "$theme $ratios"
        }
        // A pressed ripple can outlive a theme switch and tint the next sample.
        for (theme in ThemeMode.entries) {
            compose.runOnIdle { mode.value = theme }
            compose.waitForIdle()
            compose.onNodeWithText("Завтра").assertHasClickAction().performClick()
            compose.onNodeWithText("Сохранить").assertHasClickAction().performClick()
            compose.waitForIdle()
        }
        assertEquals(2 * ThemeMode.entries.size, clicked)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
