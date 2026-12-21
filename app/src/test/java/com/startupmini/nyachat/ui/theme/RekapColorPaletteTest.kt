package com.startupmini.nyachat.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Audit warna otomatis hasil evaluasi palet Rekap:
 * - semua warna kategori light AA di atas putih DAN tint 12%
 * - semua warna kategori dark AA di atas surface gelap #17211D
 * - hue antar warna kategori kromatik tidak bertabrakan (< 25 derajat)
 * - expense red punya margin AA lebih lega di atas tint
 */
class RekapColorPaletteTest {

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    private fun blendOnWhite(fg: Color, alpha: Float): Color = Color(
        red = fg.red * alpha + (1f - alpha),
        green = fg.green * alpha + (1f - alpha),
        blue = fg.blue * alpha + (1f - alpha)
    )

    private fun hueDegrees(c: Color): Float {
        val r = c.red
        val g = c.green
        val b = c.blue
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        if (d == 0f) return 0f
        val h = when (mx) {
            r -> ((g - b) / d) % 6f
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        return (h * 60f + 360f) % 360f
    }

    private fun saturation(c: Color): Float {
        val mx = max(c.red, max(c.green, c.blue))
        val mn = min(c.red, min(c.green, c.blue))
        return if (mx == mn) 0f else (mx - mn) / (1f - abs(mx + mn - 1f))
    }

    @Test
    fun lightCategoryColorsMeetAaOnWhiteAndTint() {
        CategoryColorsLight.forEachIndexed { index, color ->
            val onWhite = contrast(color, Color.White)
            val onTint = contrast(color, blendOnWhite(color, 0.12f))
            assertTrue("Kategori light #$index on white = $onWhite (< 4.5)", onWhite >= 4.5f)
            assertTrue("Kategori light #$index on tint = $onTint (< 4.5)", onTint >= 4.5f)
        }
    }

    @Test
    fun darkCategoryColorsMeetAaOnNewDarkSurface() {
        val darkSurface = Color(0xFF17211D)
        CategoryColorsDark.forEachIndexed { index, color ->
            val ratio = contrast(color, darkSurface)
            assertTrue("Kategori dark #$index = $ratio (< 4.5)", ratio >= 4.5f)
        }
    }

    @Test
    fun chromaticCategoryHuesAreSeparated() {
        // 7 warna kromatik pertama; indeks 7 adalah sage-gray netral untuk "Lainnya".
        val chromatic = CategoryColorsLight.take(7).filter { saturation(it) >= 0.2f }
        for (i in chromatic.indices) {
            for (j in i + 1 until chromatic.size) {
                var diff = abs(hueDegrees(chromatic[i]) - hueDegrees(chromatic[j]))
                if (diff > 180f) diff = 360f - diff
                assertTrue(
                    "Hue kategori #$i dan #$j terlalu dekat: ${diff}°",
                    diff >= 25f
                )
            }
        }
    }

    @Test
    fun expenseRedHasComfortableAaMarginOnTint() {
        val onTint = contrast(ExpenseRed, ExpenseRedLight)
        assertTrue("ExpenseRed pada ExpenseRedLight = $onTint (< 4.8)", onTint >= 4.8f)
    }

    @Test
    fun selectedTabAndRowTextKeepAa() {
        val onPrimaryContainer = Color(0xFF00301B)
        val primaryContainer = Color(0xFFCDEFDD)
        assertTrue(
            "onPrimaryContainer di primaryContainer baru < 7.0",
            contrast(onPrimaryContainer, primaryContainer) >= 7.0f
        )
    }

    @Test
    fun darkSurfaceIsSeparatedFromBackground() {
        val ratio = contrast(Color(0xFF17211D), Color(0xFF0D1412))
        assertTrue("Surface dark vs background = $ratio (< 1.10)", ratio >= 1.10f)
    }
}
