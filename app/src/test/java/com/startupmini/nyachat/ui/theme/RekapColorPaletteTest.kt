package com.startupmini.nyachat.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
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
    fun paletteIsCompactFiveHuesPlusNeutral() {
        // Rekap v4: 5 hue kromatik + 1 netral untuk "Lainnya" (bukan 8 warna).
        assertEquals(6, CategoryColorsLight.size)
        assertEquals(6, CategoryColorsDark.size)
        assertEquals(6, CategoryFillsLight.size)
        assertEquals(6, CategoryFillsDark.size)
        val chromatic = CategoryColorsLight.take(5)
        chromatic.forEachIndexed { i, c ->
            assertTrue("Kategori #$i harus kromatik", saturation(c) >= 0.2f)
        }
        assertTrue("Entri terakhir harus netral", saturation(CategoryColorsLight.last()) < 0.2f)
    }

    @Test
    fun chromaticHuesFlowSmoothly() {
        // "Mengalir": hue berurutan dengan langkah 30–60° (bukan acak).
        val hues = CategoryColorsLight.take(5).map { hueDegrees(it) }
        for (i in 0 until hues.size - 1) {
            var step = abs(hues[i] - hues[i + 1])
            if (step > 180f) step = 360f - step
            assertTrue("Langkah hue #$i→#${i + 1} = $step° (harus 30–60°)", step in 30f..60f)
        }
    }

    @Test
    fun categoryFillsMeetGraphicContrast() {
        // Isi pita proporsi = elemen grafik di atas surface → minimal 3:1.
        // (Tint terpilih hanya dipakai baris yang memakai tinta, bukan fill.)
        CategoryFillsLight.forEachIndexed { index, color ->
            val onWhite = contrast(color, Color.White)
            assertTrue("Fill light #$index on white = $onWhite (< 3.0)", onWhite >= 3.0f)
        }
        val darkSurface = Color(0xFF17211D)
        CategoryFillsDark.forEachIndexed { index, color ->
            val ratio = contrast(color, darkSurface)
            assertTrue("Fill dark #$index = $ratio (< 3.0)", ratio >= 3.0f)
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
