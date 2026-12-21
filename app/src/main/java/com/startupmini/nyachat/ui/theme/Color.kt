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
// Evaluasi warna: sedikit lebih gelap agar margin AA di atas tint lebih lega (5.17:1)
val ExpenseRed = Color(0xFFB53327)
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

// Palet Rekap v4 — HANYA 5 hue kromatik + 1 netral untuk "Lainnya".
// Hue mengalir mulus dari dingin ke hangat (langkah ~45°: 205→158→112→62→18)
// sehingga kategori berdampingan terasa satu keluarga, saturasi sedang (0.42,
// tidak nyolok). [CategoryColors*] = tinta (ikon/persen) yang lolos AA teks;
// [CategoryFills*] = isi pita proporsi yang lebih lembut (grafik >= 3:1).
val CategoryColorsLight = listOf(
    Color(0xFF3D7094), // Lagoon — hue 205° (5.35:1 putih / 4.56 tint 12%)
    Color(0xFF31775D), // Sage — hue 158° (5.35:1 / 4.56)
    Color(0xFF3B7831), // Olive — hue 112° (5.35:1 / 4.56)
    Color(0xFF6C6E2D), // Honey — hue 62° (5.35:1 / 4.57)
    Color(0xFF9A5A3F), // Clay — hue 18° (5.35:1 / 4.56)
    Color(0xFF5B6F68)  // Netral sage untuk "Lainnya" (5.35:1 / 4.58)
)

val CategoryFillsLight = listOf(
    Color(0xFF5992BB), // Lagoon lembut (3.35:1 di putih)
    Color(0xFF409C7A), // Sage lembut (3.35:1)
    Color(0xFF4D9E40), // Olive lembut (3.35:1)
    Color(0xFF8E913B), // Honey lembut (3.35:1)
    Color(0xFFBE7C60), // Clay lembut (3.35:1)
    Color(0xFF759389)  // Netral lembut (3.35:1)
)

// Dark mode: tinta diredam (~6.4:1 di #17211D, bukan neon) dan isi pita ~4.6:1.
val CategoryColorsDark = listOf(
    Color(0xFF78A7C8), // Lagoon — hue 205° (6.40:1)
    Color(0xFF49B38C), // Sage — hue 158° (6.40:1)
    Color(0xFF58B54A), // Olive — hue 112° (6.40:1)
    Color(0xFFA3A744), // Honey — hue 62° (6.40:1)
    Color(0xFFCA957E), // Clay — hue 18° (6.40:1)
    Color(0xFF92A69F)  // Netral sage untuk "Lainnya" (6.40:1)
)

val CategoryFillsDark = listOf(
    Color(0xFF518DB8), // Lagoon lembut (4.60:1)
    Color(0xFF3D9676), // Sage lembut (4.60:1)
    Color(0xFF4A983E), // Olive lembut (4.60:1)
    Color(0xFF898C39), // Honey lembut (4.60:1)
    Color(0xFFBB7659), // Clay lembut (4.60:1)
    Color(0xFF6F8E83)  // Netral lembut (4.60:1)
)
