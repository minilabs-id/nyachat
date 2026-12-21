package com.startupmini.nyachat.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * Light scheme r1.8 — redesign warna: brand emerald + biru yang lebih kalem,
 * netral kehijauan hangat (sage) untuk background/surface tonal, dan SEMUA
 * role Material 3 diisi eksplisit (surfaceContainer*, inverse*, surfaceTint).
 * Sebelumnya role yang tidak diisi jatuh ke default ungu M3 sehingga bottom
 * sheet/card/snackbar tampak bernuansa lavender yang tidak nyambung dengan
 * palet hijau-biru brand.
 */
private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF007A49),
    onPrimary = Color(0xFFFFFFFF),
    // Evaluasi warna: #B4EFD0 terasa terlalu "mint neon" untuk tab/chip
    // aktif; #CDEFDD lebih kalem namun kontras teks tetap 11.81:1.
    primaryContainer = Color(0xFFCDEFDD),
    onPrimaryContainer = Color(0xFF00301B),
    inversePrimary = Color(0xFF7CE0B4),
    secondary = Color(0xFF2365D8),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE6FF),
    onSecondaryContainer = Color(0xFF0A2A66),
    tertiary = Color(0xFF996500),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE8C2),
    onTertiaryContainer = Color(0xFF2E1F00),
    background = Color(0xFFF2F7F3),
    onBackground = Color(0xFF141D18),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141D18),
    surfaceVariant = Color(0xFFE4EDE8),
    onSurfaceVariant = Color(0xFF47554E),
    surfaceTint = Color(0xFF007A49),
    inverseSurface = Color(0xFF2B3530),
    inverseOnSurface = Color(0xFFEEF4F0),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF78877F),
    outlineVariant = Color(0xFFC3D0C8),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFBFDFA),
    surfaceDim = Color(0xFFD9E1DC),
    surfaceContainer = Color(0xFFF1F6F2),
    surfaceContainerHigh = Color(0xFFEAF1EC),
    surfaceContainerHighest = Color(0xFFE4ECE7),
    surfaceContainerLow = Color(0xFFF8FBF9),
    surfaceContainerLowest = Color(0xFFFFFFFF)
)

/**
 * Dark scheme r1.8 — netral gelap kehijauan yang lembut (bukan hitam pekat),
 * primary mint yang nyaman, container/surface tonal lengkap agar sheet, kartu,
 * menu, dan snackbar konsisten satu keluarga warna.
 */
private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF7CE0B4),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF0D4F39),
    onPrimaryContainer = Color(0xFFB4F2D4),
    inversePrimary = Color(0xFF0A6B49),
    secondary = Color(0xFFADC9FF),
    onSecondary = Color(0xFF10306B),
    secondaryContainer = Color(0xFF254C8F),
    onSecondaryContainer = Color(0xFFD8E5FF),
    tertiary = Color(0xFFEBC17E),
    onTertiary = Color(0xFF3E2B00),
    tertiaryContainer = Color(0xFF5A4210),
    onTertiaryContainer = Color(0xFFFFE2B5),
    background = Color(0xFF0D1412),
    onBackground = Color(0xFFDFE7E2),
    // Evaluasi warna: surface digeser dari #121A17 ke #17211D supaya
    // kartu tidak menyatu dengan background (kontras 1.05 -> 1.13).
    surface = Color(0xFF17211D),
    onSurface = Color(0xFFDFE7E2),
    surfaceVariant = Color(0xFF26312C),
    onSurfaceVariant = Color(0xFFB9C6BF),
    surfaceTint = Color(0xFF7CE0B4),
    inverseSurface = Color(0xFFDFE7E2),
    inverseOnSurface = Color(0xFF2B3530),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = Color(0xFF85948C),
    outlineVariant = Color(0xFF3A4742),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF34413C),
    surfaceDim = Color(0xFF0D1412),
    surfaceContainer = Color(0xFF1E2A25),
    surfaceContainerHigh = Color(0xFF27332E),
    surfaceContainerHighest = Color(0xFF303D37),
    surfaceContainerLow = Color(0xFF1A2521),
    surfaceContainerLowest = Color(0xFF09100E)
)

/** Bentuk sudut r1.8 — lebih membulat & ramah untuk aplikasi chat + catatan. */
private val NyachatShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * D-M1 — Material You / dynamic color sengaja DIMATIKAN di semua API level,
 * termasuk Android 12+ (API 31). Nyachat memakai palet brand hijau `#007A49` /
 * biru `#0066FF` sebagai identitas visual; mengikuti wallpaper akan merusak
 * kontras token semantik (income/expense/AI) yang sudah di-audit WCAG.
 *
 * Cabang `dynamic*ColorScheme` dan import terkait SUDAH DIHAPUS — tidak ada
 * jalur setengah jalan. Parameter [dynamicColor] tetap dipertahankan untuk
 * kompatibilitas sumber (nilai default `false`) tetapi sengaja tidak dibaca:
 * satu-satunya sumber kebenaran warna adalah [LightColorScheme] /
 * [DarkColorScheme] + [LocalSemanticColors]. Jangan mengaktifkan dynamic color
 * tanpa mengaudit ulang seluruh token kontras.
 */
const val USE_DYNAMIC_COLOR = false

@Composable
fun CoupleFinanceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = USE_DYNAMIC_COLOR, // lihat D-M1 — brand-first, dinonaktifkan secara eksplisit
    content: @Composable () -> Unit
) {
    // D-M1: brand scheme dipilih langsung; tanpa dynamic color tidak ada percabangan
    // API-level yang tak pernah tercapai.
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        @Suppress("DEPRECATION") // statusBarColor/navigationBarColor transparan utk edge-to-edge lintas API
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = NyachatShapes,
        content = {
            // Token warna semantik (income/expense/AI/dsb.) disediakan sekali di
            // sini — layar tidak perlu lagi mendeteksi mode gelap via luminance.
            CompositionLocalProvider(
                LocalSemanticColors provides if (darkTheme) DarkSemanticColors else LightSemanticColors
                // Catatan: LocalMotionDurationScale tidak tersedia di Compose
                // yang dipakai repo; reduced-motion ditegakkan lewat helper
                // Motion.* plus guard animateItem() di layar.
            ) {
                content()
            }
        }
    )
}
