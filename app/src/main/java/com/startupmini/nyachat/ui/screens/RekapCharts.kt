package com.startupmini.nyachat.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.analytics.MonthlyTrendPoint
import com.startupmini.nyachat.data.remote.SyncStatus
import com.startupmini.nyachat.ui.icons.BsArrowDown
import com.startupmini.nyachat.ui.icons.BsArrowRepeat
import com.startupmini.nyachat.ui.icons.BsArrowUp
import com.startupmini.nyachat.ui.icons.BsAward
import com.startupmini.nyachat.ui.icons.BsBalloon
import com.startupmini.nyachat.ui.icons.BsBasket
import com.startupmini.nyachat.ui.icons.BsBook
import com.startupmini.nyachat.ui.icons.BsCarFront
import com.startupmini.nyachat.ui.icons.BsCashStack
import com.startupmini.nyachat.ui.icons.BsChevronRight
import com.startupmini.nyachat.ui.icons.BsController
import com.startupmini.nyachat.ui.icons.BsCreditCard
import com.startupmini.nyachat.ui.icons.BsCupHot
import com.startupmini.nyachat.ui.icons.BsGift
import com.startupmini.nyachat.ui.icons.BsGraphUpArrow
import com.startupmini.nyachat.ui.icons.BsHeart
import com.startupmini.nyachat.ui.icons.BsHeartPulse
import com.startupmini.nyachat.ui.icons.BsPlug
import com.startupmini.nyachat.ui.icons.BsShieldCheck
import com.startupmini.nyachat.ui.icons.BsShop
import com.startupmini.nyachat.ui.icons.BsThreeDots
import com.startupmini.nyachat.ui.icons.BsWallet2
import com.startupmini.nyachat.ui.theme.LocalSemanticColors
import com.startupmini.nyachat.ui.theme.Motion
import com.startupmini.nyachat.ui.util.formatClockTime
import com.startupmini.nyachat.ui.util.idrCurrencyFormat
import java.text.NumberFormat
import kotlin.math.roundToInt

// Kartu & grafik analitik layar Rekap — diekstrak dari RekapScreen.kt (TASK-1.2.1)
// tanpa perubahan behavior. Warna kategori dipilih sesuai tema.

@Composable
fun BalanceBannerCard(
    // Rekap v2: judul mengikuti lingkup yang benar-benar ditampilkan
    // ("Saldo bulan ini" vs "Saldo semua bulan") — mental accounting jujur.
    title: String = stringResource(R.string.balance_title),
    totalIncome: Double,
    totalExpense: Double,
    balance: Double,
    syncStatus: SyncStatus = SyncStatus.SYNCED,
    // 3.8: waktu terakhir sinkron — ditampilkan "Tersinkron · HH:mm" saat SYNCED.
    lastSyncedAtMillis: Long? = null,
    // L5: satu formatter dipakai ulang dari RekapScreen.
    currencyFormat: NumberFormat = remember { idrCurrencyFormat() },
    // Evaluasi Rekap: tiap rekap (saldo/pemasukan/pengeluaran) bisa diketuk
    // untuk membuka detail transaksi terkait.
    onBalanceClick: (() -> Unit)? = null,
    onIncomeClick: (() -> Unit)? = null,
    onExpenseClick: (() -> Unit)? = null
) {
    val semantic = LocalSemanticColors.current
    val openDetailLabel = stringResource(R.string.rekap_detail_open)
    // B-M8: displaySmall (36sp) terpotong di layar 320dp — turunkan satu step
    // pada layar sempit supaya nominal tetap terbaca utuh tanpa clip.
    val isNarrowScreen = LocalConfiguration.current.screenWidthDp < 360
    // Warna balance dihitung per-state di dalam AnimatedContent (audit motion:
    // angka lama pudar dengan warnanya sendiri saat saldo berpindah tanda).

    Card(
        shape = RoundedCornerShape(Constants.Ui.CORNER_XL.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        // TANPA shadow (audit konsistensi 2026-08-12): satu prinsip dengan bubble
        // chat & composer — shadow memberi kesan "ditempel di panel lain".
        // Elevasi dihapus; hierarki tetap jelas lewat warna surface vs background.
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("balance_banner_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = BsWallet2,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        fontWeight = FontWeight.Medium
                    )
                }

                // Indikator sinkronisasi JUJUR (P2-16): hijau = tersinkron, abu = offline,
                // kuning = sinkronisasi sedang berjalan, merah = error. Menunjukkan status
                // sebenarnya, bukan asumsi "selalu tersinkron".
                SyncIndicator(syncStatus = syncStatus, lastSyncedAtMillis = lastSyncedAtMillis)
            }

            // Main Balance Amount — audit motion: crossfade halus saat nilai
            // berubah (navigasi bulan/filter/tambah transaksi) supaya konsisten
            // dengan riwayat yang beranimasi (animateItem). Sebelumnya angka
            // berganti instan sementara daftar di bawahnya bergerak.
            // fillMaxWidth: SizeTransform default tidak memicu clip saat lebar
            // teks berubah ("Rp 0" ⇄ "Rp 28.090.901"). Warna dihitung per-state
            // `bal` supaya angka lama pudar dengan warnanya sendiri saat saldo
            // berpindah tanda (reviewer).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("balance_detail_balance")
                    .then(
                        if (onBalanceClick != null) Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button, onClickLabel = openDetailLabel, onClick = onBalanceClick)
                        else Modifier
                    )
            ) {
                AnimatedContent(
                    targetState = balance,
                    transitionSpec = {
                        fadeIn(animationSpec = Motion.base()) togetherWith
                            fadeOut(animationSpec = Motion.base())
                    },
                    label = "balanceAmount",
                    modifier = Modifier.fillMaxWidth()
                ) { bal ->
                    val balColor = when {
                        bal > 0 -> semantic.income
                        bal < 0 -> semantic.expense
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = currencyFormat.format(bal),
                            style = (if (isNarrowScreen) MaterialTheme.typography.headlineSmall
                            else MaterialTheme.typography.displaySmall).copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = balColor,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (onBalanceClick != null) {
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = BsChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // Income and Expense Breakdown
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Income Summary
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("balance_detail_income")
                        .then(
                            if (onIncomeClick != null) Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button, onClickLabel = openDetailLabel, onClick = onIncomeClick)
                            else Modifier
                        )
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // L3: arah mengikuti semantik tren — pemasukan naik (↑),
                        // pengeluaran turun (↓) — + deskripsi untuk TalkBack.
                        Icon(
                            imageVector = BsArrowUp,
                            contentDescription = stringResource(R.string.income_label),
                            tint = semantic.income,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.income_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                        )
                        if (onIncomeClick != null) {
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = BsChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    // Audit motion: crossfade konsisten dengan saldo utama.
                    AnimatedContent(
                        targetState = totalIncome,
                        transitionSpec = {
                            fadeIn(animationSpec = Motion.base()) togetherWith
                                fadeOut(animationSpec = Motion.base())
                        },
                        label = "incomeAmount",
                        modifier = Modifier.fillMaxWidth()
                    ) { income ->
                        Text(
                            text = currencyFormat.format(income),
                            // B-M8: satu step lebih kecil di layar 320dp.
                            style = (if (isNarrowScreen) MaterialTheme.typography.titleSmall
                                    else MaterialTheme.typography.titleMedium).copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            // L4: warna semantik (hijau) — bukan onSurface netral.
                            color = semantic.income,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(16.dp))

                // Expense Summary
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("balance_detail_expense")
                        .then(
                            if (onExpenseClick != null) Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button, onClickLabel = openDetailLabel, onClick = onExpenseClick)
                            else Modifier
                        )
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = BsArrowDown,
                            contentDescription = stringResource(R.string.expense_label),
                            tint = semantic.expense,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.expense_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                        )
                        if (onExpenseClick != null) {
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = BsChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    // Audit motion: crossfade konsisten dengan saldo utama.
                    AnimatedContent(
                        targetState = totalExpense,
                        transitionSpec = {
                            fadeIn(animationSpec = Motion.base()) togetherWith
                                fadeOut(animationSpec = Motion.base())
                        },
                        label = "expenseAmount",
                        modifier = Modifier.fillMaxWidth()
                    ) { expense ->
                        Text(
                            text = currencyFormat.format(expense),
                            // B-M8: satu step lebih kecil di layar 320dp.
                            style = (if (isNarrowScreen) MaterialTheme.typography.titleSmall
                                    else MaterialTheme.typography.titleMedium).copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            // L4: warna semantik (merah) — bukan onSurface netral.
                            color = semantic.expense,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Rekap v2: rasio pengeluaran terhadap pemasukan — titik acuan
            // netral agar pengguna bisa menilai laju belanja tanpa menghitung
            // sendiri. Merah hanya saat pengeluaran benar-benar melebihi
            // pemasukan (loss aversion diarahkan ke sinyal yang bisa ditindak).
            if (totalIncome > 0.0 || totalExpense > 0.0) {
                val overIncome = totalIncome > 0.0 && totalExpense > totalIncome
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Evaluasi Rekap: bar rasio dihapus — teks rasio sudah
                    // menyampaikan informasi yang sama tanpa garis tambahan.
                    Text(
                        text = when {
                            totalIncome <= 0.0 -> stringResource(R.string.rekap_ratio_no_income)
                            overIncome -> stringResource(R.string.rekap_ratio_over_income)
                            else -> stringResource(
                                R.string.rekap_ratio_expense_of_income,
                                (totalExpense / totalIncome * 100.0).roundToInt()
                            )
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (overIncome) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (overIncome || totalIncome <= 0.0) semantic.expense
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("balance_spending_ratio")
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncIndicator(syncStatus: SyncStatus, lastSyncedAtMillis: Long? = null) {
    // 3.8: saat tersinkron & waktu terakhir diketahui, tampilkan detail jam
    // ("Tersinkron · 14:32") — informatif tanpa menambah baris.
    val label = if (syncStatus == SyncStatus.SYNCED && lastSyncedAtMillis != null) {
        stringResource(R.string.sync_status_synced_at, formatClockTime(lastSyncedAtMillis))
    } else {
        stringResource(
            when (syncStatus) {
                SyncStatus.SYNCED -> R.string.sync_status_synced
                SyncStatus.SYNCING -> R.string.sync_status_syncing
                SyncStatus.OFFLINE -> R.string.sync_status_offline
                SyncStatus.ERROR -> R.string.sync_status_error
            }
        )
    }
    // B27: status OFFLINE dan ERROR kini dibedakan secara visual: OFFLINE =
    // dot berongga (informatif — data lokal aman), ERROR = badge "!" warning.
    val statusDescription = stringResource(
        when (syncStatus) {
            SyncStatus.SYNCED -> R.string.sync_status_synced
            SyncStatus.SYNCING -> R.string.sync_status_syncing
            SyncStatus.OFFLINE -> R.string.sync_status_offline
            SyncStatus.ERROR -> R.string.sync_status_error
        }
    )
    // Dot mode-aware (audit WCAG): light pakai warna gelap (>=4.7:1 di atas putih),
    // dark pakai warna cerah (>=3:1 di atas surface gelap).
    val semantic = LocalSemanticColors.current
    // R2-C6: pakai token semantik mode-aware, bukan branch isDark manual.
    val dotColor = when (syncStatus) {
        SyncStatus.SYNCED -> semantic.syncOk
        SyncStatus.SYNCING -> semantic.syncPending
        SyncStatus.OFFLINE -> semantic.receiptPending
        SyncStatus.ERROR -> semantic.syncError
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // B24: clearAndSetSemantics — label dibacakan SATU kali, teks + marker
        // di dalam tidak menghasilkan announcement ganda di TalkBack.
        modifier = Modifier.clearAndSetSemantics { contentDescription = label }
    ) {
        // B-L: semua status pakai ukuran 10dp agar Row tidak berubah tinggi
        // saat status berganti (sebelumnya 8/10/14dp → header banner berkedut).
        when (syncStatus) {
            SyncStatus.OFFLINE -> Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, dotColor, CircleShape)
                    .semantics { contentDescription = statusDescription }
            )
            SyncStatus.ERROR -> Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
                    .semantics { contentDescription = statusDescription },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "!",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                    fontWeight = FontWeight.Bold,
                    color = dotColor,
                    maxLines = 1
                )
            }
            else -> Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dotColor)
                    .semantics { contentDescription = statusDescription }
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun CategoryProgressRow(
    category: String,
    amount: Double,
    percentage: Float,
    accentColor: Color,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    currencyFormat: NumberFormat = remember { idrCurrencyFormat() }
) {
    val categoryIcon = getCategoryIcon(category)
    val percentText = (percentage * 100).toInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Constants.Ui.CORNER_M.dp))
            .testTag("category_row_$category")
            // Tap baris mem-filter riwayat per kategori (item 3); highlight saat aktif.
            // B26: Role.Tab (bukan Role.Button) — ini adalah pemilih filter,
            // sejajar dengan segmented tab di header riwayat. TalkBack tetap
            // mengumumkan "Terpilih/Tidak terpilih".
            // Evaluasi warna: tint terpilih dibuat tipis + garis aksen kiri
            // (sebelumnya blok mint penuh yang terlalu mencolok di palet earthy).
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                else Color.Transparent
            )
            .then(
                if (selected) {
                    Modifier.drawBehind {
                        drawRect(
                            color = accentColor,
                            topLeft = Offset.Zero,
                            size = Size(4.dp.toPx(), size.height)
                        )
                    }
                } else Modifier
            )
            .then(
                if (onClick != null) Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick)
                else Modifier
            )
            .padding(
                start = if (onClick != null) 10.dp else 0.dp,
                top = 4.dp,
                end = if (onClick != null) 6.dp else 0.dp,
                bottom = 4.dp
            )
    ) {
        // Evaluasi Rekap: ikon tanpa bingkai (lebih besar), nominal, persen —
        // tanpa garis progres & tren MoM (dipangkas; tren ada di grafik 6 bulan).
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = categoryIcon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(26.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = category,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                // B-M7: nama kategori panjang dipangkas dengan elipsis agar
                // tidak menimpa nominal/persen di kanan.
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = currencyFormat.format(amount),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 130.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "$percentText%",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.widthIn(min = 38.dp)
            )
        }
    }
}

/** M2/L11: label agregat untuk potongan di luar Top-5 / porsi sangat kecil. */
private const val LAINNYA_LABEL = "Lainnya"
private const val MAX_CATEGORY_SLICES = 5
private const val MIN_SLICE_SHARE = 0.5f / 360f

/**
 * Batasi pita proporsi & baris ke maksimal [MAX_CATEGORY_SLICES] potongan
 * (5, sesuai 5 hue kromatik palet Rekap v4). Kategori di luar Top-5 DAN porsi
 * yang terlalu kecil (<0.5% total) dilipat menjadi satu "Lainnya" (warna
 * netral) supaya warna tidak berulang dan tidak ada entri tanpa segmen (L11).
 */
private fun breakdownSlices(
    all: List<Pair<String, Double>>,
    total: Double
): List<Pair<String, Double>> {
    if (all.isEmpty() || total <= 0) return all
    val minAmount = total * MIN_SLICE_SHARE
    val head = all.filter { it.second >= minAmount }.take(MAX_CATEGORY_SLICES)
    if (head.isEmpty()) return listOf(LAINNYA_LABEL to total)
    val foldedAmount = all.filterNot { it in head }.sumOf { it.second }
    if (foldedAmount <= 0) return head
    return if (foldedAmount >= minAmount) {
        head + (LAINNYA_LABEL to foldedAmount)
    } else {
        // Sisa terlalu kecil untuk digambar → gabung ke potongan terakhir yang
        // sudah terlihat (tidak ada baris "hampa").
        val last = head.last()
        head.dropLast(1) + (last.first to (last.second + foldedAmount))
    }
}

/** Bagian breakdown kategori (analitik visual Rekap): pita proporsi + baris
 *  ikon–nominal–persen per kategori. Diekstrak dari RekapScreen (TASK-1.2.1)
 *  — aksi filter kategori di-hoist ke layar via [onCategoryClick]. */
@Composable
internal fun RekapCategoryBreakdown(
    categoryTotals: List<Pair<String, Double>>,
    totalExpense: Double,
    colors: List<Color>,
    selectedCategory: String?,
    onCategoryClick: (String) -> Unit,
    currencyFormat: NumberFormat = remember { idrCurrencyFormat() }
) {
    // M2 + L11: satu daftar `slices` dipakai pita DAN baris → selalu konsisten.
    val slices = remember(categoryTotals, totalExpense) {
        breakdownSlices(categoryTotals, totalExpense)
    }
    // Pita memakai warna isi yang lebih lembut; baris memakai tinta AA.
    val fillColors = LocalSemanticColors.current.categoryFillPalette
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 4.dp)
        ) {
            Text(
                text = stringResource(R.string.rekap_category_header),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        // Evaluasi Rekap: teks petunjuk "ketuk kategori…" dihapus (redundan
        // dengan baris yang memang bisa diketuk + label TalkBack onClickLabel).
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(Constants.Ui.CORNER_L.dp),
            // Tanpa shadow — konsisten dengan prinsip chat (audit 2026-08-12).
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("category_breakdown_card")
        ) {
            Column(
                modifier = Modifier.padding(18.dp)
            ) {
                // Rekap v2: pita proporsi 100% (10dp) menggantikan donut 160dp.
                // Persepsi panjang lebih akurat daripada sudut/area dan tidak
                // menduplikasi baris di bawahnya; detail tetap di baris.
                CategoryShareStrip(
                    slices = slices,
                    totalExpense = totalExpense,
                    colors = fillColors,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                slices.forEachIndexed { index, (category, amount) ->
                    val isOther = category == LAINNYA_LABEL
                    val percentage = if (totalExpense > 0) (amount / totalExpense).toFloat() else 0f
                    val accentColor = colors[index % colors.size]

                    CategoryProgressRow(
                        category = category,
                        amount = amount,
                        percentage = percentage,
                        accentColor = accentColor,
                        // "Lainnya" bukan kategori nyata → tidak bisa di-filter.
                        selected = !isOther && selectedCategory == category,
                        onClick = if (isOther) null else ({ onCategoryClick(category) }),
                        currencyFormat = currencyFormat
                    )
                    if (index < slices.lastIndex) {
                        Spacer(modifier = Modifier.height(2.dp))
                    }
                }
            }
        }
    }
}

/**
 * Rekap v2: pita proporsi 100% (pengganti donut). Tiap segmen = pangsa kategori
 * terhadap total pengeluaran; urutan & warna sama dengan baris di bawahnya.
 * Persepsi panjang lebih akurat daripada sudut/area (Cleveland & McGill) dan
 * pita 10dp jauh lebih hemat tinggi dibanding donut 160dp. Ringkasan dibacakan
 * sekali untuk TalkBack lewat [category_share_summary].
 */
@Composable
private fun CategoryShareStrip(
    slices: List<Pair<String, Double>>,
    totalExpense: Double,
    colors: List<Color>,
    modifier: Modifier = Modifier
) {
    if (totalExpense <= 0.0 || slices.isEmpty()) return
    val partFormat = stringResource(R.string.category_share_part)
    val summary = slices.joinToString(", ") { (category, amount) ->
        partFormat.format(category, (amount / totalExpense * 100).toInt())
    }
    val summaryDesc = stringResource(R.string.category_share_summary, summary)
    Row(
        modifier = modifier
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .semantics { contentDescription = summaryDesc }
            .testTag("category_share_strip"),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        slices.forEachIndexed { index, (_, amount) ->
            Box(
                modifier = Modifier
                    .weight((amount / totalExpense).toFloat().coerceAtLeast(0.001f))
                    .fillMaxHeight()
                    .background(colors[index % colors.size])
            )
        }
    }
}

/**
 * FASE 3.3 — kartu grafik tren multi-bulan (pemasukan vs pengeluaran per bulan).
 * Evaluasi Rekap: grafik 2 garis (line chart) menggantikan baris bar — sumbu X
 * 6 bulan, titik data bisa diketuk lewat label bulan di bawahnya. Stabil untuk
 * mode terang/gelap karena memakai token warna semantik.
 */
@Composable
fun MultiMonthTrendCard(
    points: List<MonthlyTrendPoint>,
    currencyFormat: NumberFormat,
    modifier: Modifier = Modifier,
    // Evaluasi Rekap: label bulan di bawah grafik bisa diketuk untuk detail bulan itu.
    onMonthClick: ((MonthlyTrendPoint) -> Unit)? = null
) {
    if (points.isEmpty()) return
    val semantic = LocalSemanticColors.current
    val openDetailLabel = stringResource(R.string.rekap_detail_open)
    val maxValue = remember(points) {
        points.maxOf { maxOf(it.income, it.expense) }.coerceAtLeast(1.0)
    }
    Card(
        shape = RoundedCornerShape(Constants.Ui.CORNER_XL.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("multi_month_trend_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = BsGraphUpArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.rekap_trend_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    fontWeight = FontWeight.Medium
                )
            }

            val incomeLabel = stringResource(R.string.rekap_trend_income)
            val expenseLabel = stringResource(R.string.rekap_trend_expense)
            // Legenda 2 garis (pemasukan & pengeluaran).
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TrendLegendDot(semantic.income, incomeLabel)
                TrendLegendDot(semantic.expense, expenseLabel)
            }

            // Evaluasi Rekap: grafik 2 garis (line chart) — bukan baris bar.
            val surfaceColor = MaterialTheme.colorScheme.surface
            val gridColor = MaterialTheme.colorScheme.outlineVariant
            val chartDesc = points.joinToString("; ") { p ->
                "${p.label}: $incomeLabel ${currencyFormat.format(p.income)}, " +
                    "$expenseLabel ${currencyFormat.format(p.expense)}"
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .testTag("trend_line_chart")
                    .semantics { contentDescription = chartDesc }
            ) {
                val n = points.size
                val dotRadius = 3.dp.toPx()
                val ringRadius = 5.dp.toPx()
                val topInset = 8.dp.toPx()
                val bottomInset = 4.dp.toPx()
                val startX = if (n > 1) ringRadius else size.width / 2f
                val endX = if (n > 1) size.width - ringRadius else size.width / 2f
                val stepX = if (n > 1) (endX - startX) / (n - 1) else 0f
                val plotTop = topInset
                val plotBottom = size.height - bottomInset
                val maxV = maxValue.toFloat()

                fun xAt(i: Int) = startX + stepX * i
                fun yAt(v: Double) =
                    plotBottom - (v.toFloat() / maxV).coerceIn(0f, 1f) * (plotBottom - plotTop)

                // Satu garis dasar tipis — tanpa grid berlebihan.
                drawLine(
                    color = gridColor,
                    start = Offset(0f, plotBottom),
                    end = Offset(size.width, plotBottom),
                    strokeWidth = 1.dp.toPx()
                )
                val incomePath = Path().apply {
                    points.forEachIndexed { i, p ->
                        if (i == 0) moveTo(xAt(i), yAt(p.income)) else lineTo(xAt(i), yAt(p.income))
                    }
                }
                val expensePath = Path().apply {
                    points.forEachIndexed { i, p ->
                        if (i == 0) moveTo(xAt(i), yAt(p.expense)) else lineTo(xAt(i), yAt(p.expense))
                    }
                }
                val stroke = Stroke(
                    width = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                drawPath(expensePath, color = semantic.expense, style = stroke)
                drawPath(incomePath, color = semantic.income, style = stroke)
                // Titik data: cincin surface dulu agar tetap terbaca saat garis berpotongan.
                points.forEachIndexed { i, p ->
                    val center = Offset(xAt(i), yAt(p.income))
                    drawCircle(color = surfaceColor, radius = ringRadius, center = center)
                    drawCircle(color = semantic.income, radius = dotRadius, center = center)
                }
                points.forEachIndexed { i, p ->
                    val center = Offset(xAt(i), yAt(p.expense))
                    drawCircle(color = surfaceColor, radius = ringRadius, center = center)
                    drawCircle(color = semantic.expense, radius = dotRadius, center = center)
                }
            }

            // Label bulan di bawah grafik — sekaligus area ketuk detail bulan.
            Row(modifier = Modifier.fillMaxWidth()) {
                points.forEach { point ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .testTag("trend_month_${point.year}_${point.month}")
                            .then(
                                if (onMonthClick != null) Modifier
                                    .clickable(role = Role.Button, onClickLabel = openDetailLabel) {
                                        onMonthClick(point)
                                    }
                                else Modifier
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = point.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrendLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Ikon kategori memakai Bootstrap Icons (tanpa bingkai; dipakai di Rekap &
 *  dropdown tambah transaksi). */
fun getCategoryIcon(category: String): ImageVector {
    return when (category) {
        Constants.Categories.GROCERIES -> BsBasket
        Constants.Categories.FOOD -> BsCupHot
        Constants.Categories.UTILITIES -> BsPlug
        Constants.Categories.KIDS -> BsBalloon
        Constants.Categories.TRANSPORT -> BsCarFront
        Constants.Categories.HEALTH -> BsHeartPulse
        Constants.Categories.ENTERTAINMENT -> BsController
        Constants.Categories.DEBT -> BsCreditCard
        Constants.Categories.EDUCATION -> BsBook
        Constants.Categories.SOCIAL -> BsHeart
        Constants.Categories.INSURANCE -> BsShieldCheck
        Constants.Categories.SALARY -> BsCashStack
        Constants.Categories.BONUS -> BsAward
        Constants.Categories.BUSINESS -> BsShop
        Constants.Categories.INVESTMENT -> BsGraphUpArrow
        Constants.Categories.GIFT -> BsGift
        Constants.Categories.CASHBACK -> BsArrowRepeat
        else -> BsThreeDots
    }
}
