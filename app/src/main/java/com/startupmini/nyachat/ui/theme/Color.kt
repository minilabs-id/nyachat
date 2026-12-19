package com.startupmini.nyachat.ui.theme

import androidx.compose.ui.graphics.Color

// Palet aksen yang dipakai di seluruh UI (warna utama mengikuti tema Material 3)

// D-M2 / B-M15 — aksen brand hijau Nyachat, diekspos lewat SemanticColors.brandAccent
// supaya layar (mis. onboarding PIN) tidak lagi menghardcode #007A49 yang kontrasnya
// jatuh ~2.5:1 di dark mode. Dark = tone terang #7CE0B4 (selaras primary dark tema).
val BrandGreen = Color(0xFF007A49)
val BrandGreenDark = Color(0xFF7CE0B4)

// D-L3 — shade AI dark yang sengaja DIBEDAKAN dari AiBlueDark (#AAC7FF) supaya
// `aiAccent` tidak identik dengan `ai` di mode gelap.
val AiBlueDarkBright = Color(0xFF8AB4FF)

val WifePink = Color(0xFFD81B60) // Clean Pink
val WifePinkDark = Color(0xFFFF9BB8)  // Lebih lembut untuk dark mode

val HusbandBlue = Color(0xFF0066FF) // Brand blue Nyachat (logo #0066FF)
val HusbandBlueDark = Color(0xFFAAC7FF)  // Lebih terang untuk dark mode

// Identitas AI memakai keluarga brand blue — nilai sengaja MIRROR dari HusbandBlue
// (bedanya peran semantik: AI vs chip anggota). Jangan diubah salah satu saja.
val AiBlue = Color(0xFF0066FF) // Brand blue Nyachat — identitas AI (bubble biru logo)
val AiBlueLight = Color(0xFFE7F0FF) // Tint biru lembut — bg bubble AI (light)
val AiBlueDark = Color(0xFFAAC7FF)  // Tone terang brand blue untuk dark mode
val AiBlueText = Color(0xFF0B57D0)  // Biru lebih gelap utk TEKS AI di atas tint (kontras AA ~5.6:1)

val IncomeGreen = Color(0xFF256B45) // Muted forest green (kontras teks chip 5.57:1 di incomeBg)
val IncomeGreenLight = Color(0xFFE1F3E9) // Soft mint
val IncomeGreenDark = Color(0xFF8FD8B4)  // Dark: hijau sage lembut (kontras 7.1:1 di bg tag)
val ExpenseRed = Color(0xFFC0392B) // Slightly desaturated red
val ExpenseRedLight = Color(0xFFFBE9E7) // Very soft blush
val ExpenseRedDark = Color(0xFFF4A7A0)   // Dark: merah pastel lembut (kontras 7.3:1 di bg tag)

// Peringatan (mis. anggaran mendekati batas) — mode-aware, kontras AA.
val WarningAmber = Color(0xFF9A5B00) // light: 5.43:1 di putih, 4.86:1 di warningBg
val WarningAmberBg = Color(0xFFFFF1D6)
val WarningAmberDark = Color(0xFFFFCF8A) // dark: 8.12:1 di warningBgDark
val WarningAmberDarkBg = Color(0xFF4A3412)

// Financial tag badge - warna khusus yang tidak terlalu mencolok
val MoneyTagIncomeBg   = Color(0xFFE6F5EC) // Soft green tint (light)
val MoneyTagExpenseBg  = Color(0xFFFCEDEA) // Soft red tint (light)
val MoneyTagIncomeDark  = Color(0xFF173F2B) // Deep green for dark mode bg
val MoneyTagExpenseDark = Color(0xFF47201C) // Deep red for dark mode bg

// Badge CAMPURAN (pemasukan+pengeluaran dalam satu pesan, r1.4.0): gradien
// pastel mode-aware. Light = pastel lembut dengan teks gelap (kontras AA);
// Dark = tone dalam dengan teks terang. Urutan: merah→oranye→kuning→
// hijau→biru→ungu (pelangi), di-render horizontalBrush.
val MoneyTagMixedBgLight = listOf(
    Color(0xFFFFE5E0), // merah muda
    Color(0xFFFFF3D8), // oranye/kuning muda
    Color(0xFFE6F5EC), // hijau muda
    Color(0xFFE4F0FF), // biru muda
    Color(0xFFF2E8FF)  // ungu muda
)
val MoneyTagMixedTextLight = Color(0xFF33413B) // Slate gelap — kontras di atas pastel (>=7:1)

val MoneyTagMixedBgDark = listOf(
    Color(0xFF4A2420), // merah dalam
    Color(0xFF4A3A1C), // kuning dalam
    Color(0xFF183B2B), // hijau dalam
    Color(0xFF1C304A), // biru dalam
    Color(0xFF37283F)  // ungu dalam
)
val MoneyTagMixedTextDark = Color(0xFFE8EFEA) // Putih kehijauan — kontras di atas tone dalam

// Kategori chart - light mode. Palet disusun ulang (r1.8) agar lebih harmonis
// (earthy + brand) namun TETAP AA di atas permukaan putih (semua >= 5.0:1)
// karena warna yang sama dipakai untuk ikon & teks persentase kategori.
val CategoryColorsLight = listOf(
    Color(0xFF2563B8), // Blue (5.91:1)
    Color(0xFFB8452F), // Terracotta (5.34:1)
    Color(0xFF8A6A00), // Ochre (5.07:1)
    Color(0xFF237A52), // Green (5.28:1)
    Color(0xFF7A4BB0), // Violet (6.07:1)
    Color(0xFF0E6E82), // Teal (5.88:1)
    Color(0xFFA9551B), // Burnt orange (5.25:1)
    Color(0xFF5C6B64)  // M2: netral untuk potongan agregat "Lainnya" (5.61:1)
)

// Kategori chart - dark mode (pastel muted, nyaman di layar gelap; semua >= 8.6:1
// terhadap surface gelap #121A17).
val CategoryColorsDark = listOf(
    Color(0xFF8FB6FF), // Soft Blue
    Color(0xFFFFA58F), // Soft Coral
    Color(0xFFE9C46A), // Warm Amber
    Color(0xFF86D6AE), // Soft Green
    Color(0xFFC9A9F5), // Soft Lavender
    Color(0xFF7DD3DC), // Soft Cyan
    Color(0xFFF2B07F), // Soft Peach
    Color(0xFFB5C4BC)  // M2: netral untuk potongan agregat "Lainnya"
)
