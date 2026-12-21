package com.startupmini.nyachat.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.analytics.BudgetAnalytics
import com.startupmini.nyachat.data.analytics.MonthlyAnalytics
import com.startupmini.nyachat.data.analytics.MultiMonthTrendAnalytics
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.FinancialTransaction
import com.startupmini.nyachat.data.local.RecurringRule
import com.startupmini.nyachat.data.remote.GeminiService
import com.startupmini.nyachat.data.remote.SyncStatus
import com.startupmini.nyachat.ui.AppSnackbar
import com.startupmini.nyachat.ui.theme.LocalSemanticColors
import com.startupmini.nyachat.ui.theme.Motion
import com.startupmini.nyachat.ui.util.TransactionRow
import com.startupmini.nyachat.ui.util.buildTransactionRows
import com.startupmini.nyachat.ui.util.idrCurrencyFormat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch

/**
 * Layar Rekap — ORKESTRASI setelah dekomposisi TASK-1.2 (awalnya 1442 baris):
 * - state (filter tab, bulan, kategori, hapus) → [RekapScreenState]
 * - kartu & grafik analitik → [RekapCharts] ([BalanceBannerCard],
 *   [CategoryProgressRow], [RekapCategoryBreakdown])
 * - daftar & filter riwayat → [RekapList] ([TransactionItemCard], [RekapMonthNav],
 *   [RekapFilterHeader], [RekapEmptyState])
 * - kartu insight AI + aksi laporan → [AiReportCard] ([InsightsAiCard])
 *
 * File ini hanya menurunkan state dari ViewModel, menghitung agregat in-memory
 * (filter bulan/kategori/tab), dan menyusun LazyColumn — tanpa mengubah behavior.
 */

/** Data ringkas untuk panel detail transaksi (evaluasi Rekap: drill-down). */
private data class RekapDetailData(
    val title: String,
    val subtitle: String,
    val amountLabel: String,
    val amount: Double,
    /** true = pemasukan (hijau), false = pengeluaran (merah), null = ikut tanda nominal. */
    val amountIsIncome: Boolean?,
    val transactions: List<FinancialTransaction>,
    val filterCategory: String? = null,
    val filterTypeTab: Int? = null,
    val filterMonth: Pair<Int, Int>? = null
) {
    val hasFilterAction: Boolean
        get() = filterCategory != null || filterTypeTab != null || filterMonth != null
}

@Composable
private fun CollapsibleSectionHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(Constants.Ui.CORNER_M.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.rekap_section_collapse else R.string.rekap_section_expand,
                    title
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class) // stickyHeader riwayat (audit P1.3)
@Composable
fun RekapScreen(
    // Audit UI/UX Rekap: state DI-HOIST dari MainActivity (rememberSaveable,
    // pola chatDraft) — filter bulan/kategori/tab tidak hilang saat pindah tab.
    state: RekapScreenState,
    transactions: List<FinancialTransaction>,
    totalIncome: Double,
    totalExpense: Double,
    isAuditLoading: Boolean,
    onGenerateAudit: () -> Unit,
    isMonthlyLoading: Boolean,
    onGenerateMonthly: () -> Unit,
    onAddTransactionClicked: () -> Unit,
    onDeleteTransaction: (FinancialTransaction) -> Unit,
    onEditTransaction: (FinancialTransaction) -> Unit,
    syncStatus: SyncStatus = SyncStatus.SYNCED,
    // 3.8: waktu terakhir sinkron berhasil — label "Tersinkron · HH:mm" di banner.
    lastSyncedAtMillis: Long? = null,
    insights: List<String> = emptyList(),
    // FASE 3.1: anggaran bulanan per kategori + aksi CRUD.
    budgets: List<CategoryBudget> = emptyList(),
    onSaveBudget: (String, Double, Int) -> Unit = { _, _, _ -> },
    onDeleteBudget: (String) -> Unit = {},
    // FASE 3.2: transaksi berulang + aksi CRUD.
    recurringRules: List<RecurringRule> = emptyList(),
    onSaveRecurringRule: (RecurringDraft) -> Unit = {},
    onDeleteRecurringRule: (String) -> Unit = {},
    // M1: LazyListState DI-HOIST dari MainActivity (AnimatedContent tidak
    // menghancurkan instance saat pindah tab) & posisinya juga disimpan di
    // RekapScreenState.Saver untuk bertahan saat rotasi.
    listState: LazyListState = rememberLazyListState()
) {
    val semantic = LocalSemanticColors.current
    val categoryColors = semantic.categoryPalette

    // B6: jalur konfirmasi hapus memakai scope lokal — async → AppSnackbar → tutup.
    val deleteScope = rememberCoroutineScope()
    val deleteDoneLabel = stringResource(R.string.chat_tx_deleted)
    // B17: kartu AI perlu tahu apakah tidak ada jalur AI aktif untuk menampilkan
    // banner offline (teks resmi ux_ai_offline_notice ada di AiReportCard).
    val isAiOffline = remember { !GeminiService.isAiAvailable() }

    // Navigasi bulan (UI-level): null = semua bulan; Pair(tahun, bulan 1..12).
    // Filter in-memory — banner/donut/riwayat ikut ter-scope tanpa mengubah ViewModel.
    val currentYearMonth = remember {
        val cal = Calendar.getInstance()
        cal.get(Calendar.YEAR) to (cal.get(Calendar.MONTH) + 1)
    }
    val monthLabelFormat = remember { SimpleDateFormat("MMMM yyyy", Locale.forLanguageTag("id-ID")) }
    val monthLabel = remember(state.selectedMonth, monthLabelFormat) {
        state.selectedMonth?.let { (year, month) ->
            val cal = Calendar.getInstance().apply { clear(); set(year, month - 1, 1) }
            monthLabelFormat.format(cal.time)
        }
    }

    val monthTransactions = remember(transactions, state.selectedMonth) {
        state.selectedMonth?.let { (year, month) ->
            transactions.filter { MonthlyAnalytics.isSameMonth(it.timestamp, year, month) }
        } ?: transactions
    }
    val scopedIncome = remember(monthTransactions) {
        monthTransactions.filter { it.type == Constants.TransactionTypes.INCOME }.sumOf { it.amount }
    }
    val scopedExpense = remember(monthTransactions) {
        monthTransactions.filter { it.type == Constants.TransactionTypes.EXPENSE }.sumOf { it.amount }
    }
    // Bulan terpilih memakai angka sebulan; mode "Semua" memakai agregat ViewModel.
    val displayIncome = if (state.selectedMonth != null) scopedIncome else totalIncome
    val displayExpense = if (state.selectedMonth != null) scopedExpense else totalExpense
    val balance = displayIncome - displayExpense
    val balanceColor = when {
        balance > 0 -> semantic.income
        balance < 0 -> semantic.expense
        else -> MaterialTheme.colorScheme.onSurface
    }
    // Formatter Rupiah dari SATU sumber kebenaran (audit screens/ 2026-08-14).
    val currencyFormat = remember { idrCurrencyFormat() }

    val filteredTransactions = remember(
        monthTransactions, state.selectedFilterTab, state.selectedCategory, state.searchQuery
    ) {
        val byCategory = state.selectedCategory?.let { cat ->
            monthTransactions.filter { it.category == cat }
        } ?: monthTransactions
        val byType = when (state.selectedFilterTab) {
            1 -> byCategory.filter { it.type == Constants.TransactionTypes.EXPENSE }
            2 -> byCategory.filter { it.type == Constants.TransactionTypes.INCOME }
            else -> byCategory
        }
        val q = state.searchQuery.trim().lowercase()
        if (q.isEmpty()) byType else {
            val digits = q.filter { it.isDigit() }
            byType.filter { tx ->
                tx.description.lowercase().contains(q) ||
                    tx.category.lowercase().contains(q) ||
                    tx.loggedBy.lowercase().contains(q) ||
                    (digits.isNotEmpty() && tx.amount.toLong().toString().contains(digits))
            }
        }
    }

    // Grouping riwayat per hari (audit P1.3) — header tanggal disisipkan tiap
    // pergantian hari, mengikuti urutan list (terbaru dulu).
    val todayLabel = stringResource(R.string.today_label)
    val yesterdayLabel = stringResource(R.string.yesterday_label)
    val filteredRows = remember(filteredTransactions, todayLabel, yesterdayLabel) {
        buildTransactionRows(filteredTransactions, todayLabel, yesterdayLabel)
    }

    val categoryTotals = remember(monthTransactions) {
        monthTransactions.filter { it.type == Constants.TransactionTypes.EXPENSE }
            .groupBy { it.category }
            .mapValues { entry -> entry.value.sumOf { it.amount } }
            .toList()
            .sortedByDescending { it.second }
    }

    // FASE 3.3: tren 6 bulan berakhir di bulan terpilih (atau bulan berjalan bila
    // filter "Semua"). Dihitung sekali per perubahan transaksi/bulan terpilih.
    val trendAnchor = remember(state.selectedMonth) {
        state.selectedMonth?.let { (year, month) ->
            Calendar.getInstance().apply {
                clear()
                set(year, month - 1, 1, 12, 0, 0)
            }.timeInMillis
        }
    }
    val trendPoints = remember(transactions, trendAnchor) {
        MultiMonthTrendAnalytics.lastMonths(
            transactions = transactions,
            now = trendAnchor ?: System.currentTimeMillis()
        )
    }

    // FASE 3.1: progres anggaran mengikuti bulan terpilih (atau bulan berjalan).
    val budgetAnchor = state.selectedMonth ?: currentYearMonth
    val budgetProgress = remember(budgets, transactions, budgetAnchor) {
        BudgetAnalytics.compute(budgets, transactions, budgetAnchor.first, budgetAnchor.second)
    }
    var budgetDialogOpen by remember { mutableStateOf(false) }
    var budgetEditCategory by remember { mutableStateOf<String?>(null) }
    var recurringDialogOpen by remember { mutableStateOf(false) }
    var recurringEditCloudId by remember { mutableStateOf<String?>(null) }
    // r1.9 (UX P1): ringkas Rekap — anggaran & transaksi berulang dilipat default.
    var budgetSectionExpanded by remember { mutableStateOf(false) }
    var recurringSectionExpanded by remember { mutableStateOf(false) }

    // Tren MoM per kategori (item 4): selisih pengeluaran bulan terpilih vs bulan
    // sebelumnya. null di mode "Semua" — tidak ada bulan pembanding tunggal.
    val trendByCategory = remember(transactions, state.selectedMonth) {
        state.selectedMonth?.let { (year, month) ->
            val prev = if (month == 1) (year - 1) to 12 else year to (month - 1)
            transactions
                .filter {
                    it.type == Constants.TransactionTypes.EXPENSE &&
                        MonthlyAnalytics.isSameMonth(it.timestamp, prev.first, prev.second)
                }
                .groupBy { it.category }
                .mapValues { entry -> entry.value.sumOf { it.amount } }
        }
    }

    // M1: pulihkan posisi scroll dari state yang di-hoist (rotasi), lalu simpan
    // balik setiap kali item teratas berubah (tab switch memakai instance yang
    // sama sehingga tidak perlu scroll ulang).
    LaunchedEffect(Unit) {
        val saved = state.firstVisibleItemIndex
        if (saved > 0 && listState.firstVisibleItemIndex != saved) {
            listState.scrollToItem(saved)
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { state.firstVisibleItemIndex = it }
    }

    // Chip saldo di stickyHeader muncul saat banner ter-scroll keluar viewport (item 2).
    val bannerVisible by remember {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.key == "balance_banner" } }
    }

    // ── Evaluasi Rekap: panel detail drill-down (saldo/pemasukan/pengeluaran/
    // kategori/bulan tren semuanya bisa diketuk untuk melihat transaksinya). ──
    var detail by remember { mutableStateOf<RekapDetailData?>(null) }
    val periodText = monthLabel ?: stringResource(R.string.rekap_month_all)
    // Rekap v2: judul saldo menyebut lingkup sebenarnya (bulan ini vs semua
    // bulan) supaya angka besar tidak disalahartikan sebagai saldo total.
    val scopeTitle = if (state.selectedMonth != null) {
        stringResource(R.string.rekap_balance_title_month)
    } else {
        stringResource(R.string.rekap_balance_title_all)
    }
    // Anggaran selalu dihitung untuk satu bulan (bulan terpilih / bulan berjalan).
    val budgetStripTitle = if (monthLabel != null) {
        stringResource(R.string.rekap_budget_strip_title_month, monthLabel)
    } else {
        stringResource(R.string.rekap_budget_strip_title_current)
    }
    val detailBalanceTitle = stringResource(R.string.balance_title)
    val detailIncomeTitle = stringResource(R.string.income_label)
    val detailExpenseTitle = stringResource(R.string.expense_label)
    val detailNetLabel = stringResource(R.string.rekap_detail_net)
    val detailIncomeTotalLabel = stringResource(R.string.rekap_detail_total_income)
    val detailExpenseTotalLabel = stringResource(R.string.rekap_detail_total_expense)
    val detailMonthSubtitle = stringResource(R.string.rekap_detail_month_subtitle)
    val detailExpenseWord = stringResource(R.string.expense_label)
    val sortedMonthTransactions = remember(monthTransactions) {
        monthTransactions.sortedByDescending { it.timestamp }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // Catatan: scrollbar tidak ditambahkan — API Foundation 1.11.4
                // (BOM 2026.06.01) tidak menyediakan Modifier.verticalScrollbar;
                // indikator posisi ngintip dari gestur scroll native Android.
                .background(MaterialTheme.colorScheme.background)
                .testTag("rekap_list"),
            contentPadding = PaddingValues(bottom = 90.dp, top = 16.dp, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Navigasi bulan + Balance Summary Banner Card
            item(key = "balance_banner") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RekapMonthNav(
                        selectedMonth = state.selectedMonth,
                        currentYearMonth = currentYearMonth,
                        monthLabel = monthLabel,
                        onStep = { delta ->
                            state.selectedMonth = stepMonth(state.selectedMonth, currentYearMonth, delta)
                        },
                        onClear = { state.selectedMonth = null }
                    )
                    BalanceBannerCard(
                        title = scopeTitle,
                        totalIncome = displayIncome,
                        totalExpense = displayExpense,
                        balance = balance,
                        syncStatus = syncStatus,
                        lastSyncedAtMillis = lastSyncedAtMillis,
                        currencyFormat = currencyFormat,
                        onBalanceClick = {
                            detail = RekapDetailData(
                                title = detailBalanceTitle,
                                subtitle = periodText,
                                amountLabel = detailNetLabel,
                                amount = balance,
                                amountIsIncome = null,
                                transactions = sortedMonthTransactions
                            )
                        },
                        onIncomeClick = {
                            detail = RekapDetailData(
                                title = detailIncomeTitle,
                                subtitle = periodText,
                                amountLabel = detailIncomeTotalLabel,
                                amount = displayIncome,
                                amountIsIncome = true,
                                transactions = sortedMonthTransactions.filter {
                                    it.type == Constants.TransactionTypes.INCOME
                                },
                                filterTypeTab = 2
                            )
                        },
                        onExpenseClick = {
                            detail = RekapDetailData(
                                title = detailExpenseTitle,
                                subtitle = periodText,
                                amountLabel = detailExpenseTotalLabel,
                                amount = displayExpense,
                                amountIsIncome = false,
                                transactions = sortedMonthTransactions.filter {
                                    it.type == Constants.TransactionTypes.EXPENSE
                                },
                                filterTypeTab = 1
                            )
                        }
                    )
                }
            }

            // 2. Kesehatan anggaran ringkas (Rekap v2): pita "masih boleh
            // belanja berapa?" tepat di bawah ringkasan — sebelum kategori &
            // riwayat. Terlipat = pita ringkas; diketuk = rincian penuh di
            // tempat yang sama (tanpa lompatan scroll).
            item(key = "budget_section") {
                Column {
                    if (budgetSectionExpanded) {
                        CollapsibleSectionHeader(
                            title = stringResource(R.string.rekap_budget_section_title),
                            expanded = true,
                            onToggle = { budgetSectionExpanded = false }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        BudgetSectionCard(
                            progressList = budgetProgress,
                            currencyFormat = currencyFormat,
                            onAddBudget = {
                                budgetEditCategory = null
                                budgetDialogOpen = true
                            },
                            onEditBudget = { category ->
                                budgetEditCategory = category
                                budgetDialogOpen = true
                            }
                        )
                    } else if (budgetProgress.isNotEmpty()) {
                        BudgetStatusStrip(
                            progressList = budgetProgress,
                            title = budgetStripTitle,
                            currencyFormat = currencyFormat,
                            onClick = { budgetSectionExpanded = true }
                        )
                    } else {
                        CollapsibleSectionHeader(
                            title = stringResource(R.string.rekap_budget_section_title),
                            expanded = false,
                            onToggle = { budgetSectionExpanded = true }
                        )
                    }
                }
            }

            // 3. Category Breakdown Section (Visual Analytics)
            if (categoryTotals.isNotEmpty()) {
                item(key = "category_breakdown") {
                    RekapCategoryBreakdown(
                        categoryTotals = categoryTotals,
                        totalExpense = displayExpense,
                        colors = categoryColors,
                        trendByCategory = trendByCategory,
                        currencyFormat = currencyFormat,
                        selectedCategory = state.selectedCategory,
                        onCategoryClick = { category ->
                            // Evaluasi Rekap: tap kategori langsung membuka detail
                            // transaksi kategori itu; tombol "Filter riwayat" di
                            // panel detail menerapkan filter bila diinginkan.
                            val txs = sortedMonthTransactions.filter {
                                it.category == category &&
                                    it.type == Constants.TransactionTypes.EXPENSE
                            }
                            detail = RekapDetailData(
                                title = category,
                                subtitle = "$periodText · $detailExpenseWord",
                                amountLabel = detailExpenseTotalLabel,
                                amount = txs.sumOf { it.amount },
                                amountIsIncome = false,
                                transactions = txs,
                                filterCategory = category,
                                filterTypeTab = 1
                            )
                        }
                    )
                }
            }

            // 4. Judul riwayat — bagian alur normal, tidak ikut sticky.
            // Tombol "Tambah" di sini dihapus (duplikat FAB); cukup satu aksi
            // tambah yang selalu terlihat di kanan bawah.
            item(key = "history_title") {
                Text(
                    text = stringResource(R.string.rekap_history_header),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 3b. Header filter — sticky agar filter selalu terjangkau saat
            // men-scroll riwayat panjang (audit P1.3 + evaluasi Rekap: header
            // dirampingkan, pencarian dilipat di balik ikon).
            stickyHeader(key = "rekap_history_header") {
                RekapFilterHeader(
                    bannerVisible = bannerVisible,
                    balance = balance,
                    balanceColor = balanceColor,
                    currencyFormat = currencyFormat,
                    selectedFilterTab = state.selectedFilterTab,
                    onTabSelected = { state.selectedFilterTab = it },
                    selectedCategory = state.selectedCategory,
                    onClearCategory = { state.selectedCategory = null },
                    searchQuery = state.searchQuery,
                    onSearchQueryChange = { state.searchQuery = it }
                )
            }

            // 4. Transactions List or Empty State
            if (filteredTransactions.isEmpty()) {
                // H3: bedakan "benar-benar kosong" vs "tidak ada hasil filter".
                item(key = "rekap_empty_state") {
                    RekapEmptyState(
                        isFiltered = state.selectedCategory != null ||
                            state.selectedMonth != null ||
                            state.selectedFilterTab != 0 ||
                            state.searchQuery.isNotBlank(),
                        onClearFilter = {
                            state.selectedCategory = null
                            state.selectedMonth = null
                            state.selectedFilterTab = 0
                            state.searchQuery = ""
                        }
                    )
                }
            } else {
                // Riwayat dikelompokkan per hari — header tanggal disisipkan tiap
                // pergantian hari (audit P1.3, helper di ui/util/DateLabels.kt).
                items(
                    filteredRows,
                    key = { row ->
                        when (row) {
                            is TransactionRow.DayHeader -> row.key
                            is TransactionRow.Item -> "tx_${row.transaction.id}"
                        }
                    }
                ) { row ->
                    when (row) {
                        is TransactionRow.DayHeader -> TransactionDayHeader(
                            label = row.label,
                            net = row.net,
                            currencyFormat = currencyFormat
                        )
                        is TransactionRow.Item -> TransactionItemCard(
                            transaction = row.transaction,
                            onDelete = { state.pendingDelete = row.transaction },
                            onEdit = { onEditTransaction(row.transaction) },
                            currencyFormat = currencyFormat,
                            // L6: hormati reduced-motion (animasi item dimatikan).
                            modifier = if (Motion.reducedMotion) Modifier else Modifier.animateItem()
                        )
                    }
                }
            }

            // 5. Wawasan & pengaturan sekunder (progressive disclosure): tren
            // 6 bulan, insight AI, transaksi berulang. Diletakkan SETELAH
            // riwayat supaya tugas harian (cari/catat/verifikasi transaksi)
            // selalu lebih dekat daripada analitik reflektif.
            item(key = "insights_section_header") {
                Text(
                    text = stringResource(R.string.rekap_insights_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (trendPoints.any { it.income > 0.0 || it.expense > 0.0 }) {
                item(key = "multi_month_trend") {
                    MultiMonthTrendCard(
                        points = trendPoints,
                        currencyFormat = currencyFormat,
                        onMonthClick = { point ->
                            val cal = Calendar.getInstance().apply {
                                clear()
                                set(point.year, point.month - 1, 1)
                            }
                            detail = RekapDetailData(
                                title = monthLabelFormat.format(cal.time),
                                subtitle = detailMonthSubtitle,
                                amountLabel = detailNetLabel,
                                amount = point.net,
                                amountIsIncome = null,
                                transactions = transactions
                                    .filter {
                                        MonthlyAnalytics.isSameMonth(it.timestamp, point.year, point.month)
                                    }
                                    .sortedByDescending { it.timestamp },
                                filterTypeTab = 0,
                                filterMonth = point.year to point.month
                            )
                        }
                    )
                }
            }
            item(key = "ai_insights_card") {
                InsightsAiCard(
                    insights = insights,
                    isAuditLoading = isAuditLoading,
                    onGenerateAudit = onGenerateAudit,
                    isMonthlyLoading = isMonthlyLoading,
                    onGenerateMonthly = onGenerateMonthly,
                    isOffline = isAiOffline
                )
            }
            item(key = "recurring_section") {
                Column {
                    CollapsibleSectionHeader(
                        title = stringResource(R.string.rekap_recurring_section_title),
                        expanded = recurringSectionExpanded,
                        onToggle = { recurringSectionExpanded = !recurringSectionExpanded }
                    )
                    if (recurringSectionExpanded) {
                        Spacer(modifier = Modifier.height(8.dp))
                        RecurringSectionCard(
                            rules = recurringRules,
                            currencyFormat = currencyFormat,
                            onAddRule = {
                                recurringEditCloudId = null
                                recurringDialogOpen = true
                            },
                            onEditRule = { cloudId ->
                                recurringEditCloudId = cloudId
                                recurringDialogOpen = true
                            }
                        )
                    }
                }
            }

        }

        // Konfirmasi hapus transaksi
        state.pendingDelete?.let { tx ->
            AlertDialog(
                // B6: gesture/back juga ikut kena guard — jangan tutup dialog
                // selagi hapus masih berjalan.
                onDismissRequest = {
                    if (!state.isDeleteInFlight) state.pendingDelete = null
                },
                title = { Text(stringResource(R.string.rekap_delete_title)) },
                text = { Text(stringResource(R.string.rekap_delete_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (state.isDeleteInFlight) return@TextButton
                            state.isDeleteInFlight = true
                            deleteScope.launch {
                                onDeleteTransaction(tx)
                                // Feedback lewat SATU kanal global (B6). Kegagalan
                                // diumumkan ViewModel lewat operationFailed →
                                // AppSnackbar ux_save_failed + Coba lagi.
                                AppSnackbar.show(deleteDoneLabel)
                                state.pendingDelete = null
                                state.isDeleteInFlight = false
                            }
                        },
                        enabled = !state.isDeleteInFlight
                    ) {
                        Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { state.pendingDelete = null },
                        enabled = !state.isDeleteInFlight
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        // Floating Action Button for Fast Entry
        // TANPA shadow (audit konsistensi 2026-08-12): satu prinsip dengan FAB
        // jump-to-bottom di chat & composer — tanpa bayangan, kesan mengambang
        // bersih. Warna primary dipertahankan sebagai penanda aksi utama
        // (tambah transaksi).
        FloatingActionButton(
            onClick = onAddTransactionClicked,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = RoundedCornerShape(Constants.Ui.CORNER_L.dp),
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                // B-M4: samakan dengan contentPadding horizontal (16.dp).
                .padding(16.dp)
                .testTag("fab_add_transaction")
        ) {
            Icon(imageVector = Icons.Rounded.Add, contentDescription = stringResource(R.string.rekap_fab_desc))
        }

        // Panel detail drill-down menutupi layar (in-layout agar mudah diuji &
        // tidak memakai Dialog terpisah); Back menutup panel.
        detail?.let { d ->
            BackHandler { detail = null }
            RekapDetailOverlay(
                detail = d,
                currencyFormat = currencyFormat,
                onDismiss = { detail = null },
                onEditTransaction = { tx ->
                    detail = null
                    onEditTransaction(tx)
                },
                onApplyFilter = {
                    state.selectedCategory = d.filterCategory
                    d.filterTypeTab?.let { state.selectedFilterTab = it }
                    d.filterMonth?.let {
                        state.selectedMonth = it
                        state.searchQuery = ""
                    }
                    detail = null
                }
            )
        }
    }

    if (budgetDialogOpen) {
        val editing = budgetEditCategory
        val existing = budgets.firstOrNull { it.category == editing }
        val deleteAction: (() -> Unit)? = if (editing != null) {
            {
                onDeleteBudget(editing)
                budgetDialogOpen = false
                budgetEditCategory = null
            }
        } else null
        BudgetEditDialog(
            initialCategory = editing,
            initialAmount = existing?.monthlyLimitAmount,
            initialThreshold = existing?.alertThresholdPercent ?: 80,
            onDismiss = {
                budgetDialogOpen = false
                budgetEditCategory = null
            },
            onSave = { category, amount, threshold ->
                onSaveBudget(category, amount, threshold)
                budgetDialogOpen = false
                budgetEditCategory = null
            },
            onDelete = deleteAction
        )
    }

    if (recurringDialogOpen) {
        val editingRule = recurringRules.firstOrNull { it.cloudId == recurringEditCloudId }
        val deleteAction: (() -> Unit)? = if (editingRule != null) {
            {
                onDeleteRecurringRule(editingRule.cloudId)
                recurringDialogOpen = false
                recurringEditCloudId = null
            }
        } else null
        RecurringEditDialog(
            initial = editingRule,
            onDismiss = {
                recurringDialogOpen = false
                recurringEditCloudId = null
            },
            onSave = { draft ->
                onSaveRecurringRule(draft)
                recurringDialogOpen = false
                recurringEditCloudId = null
            },
            onDelete = deleteAction
        )
    }
}

/** Panel detail transaksi yang muncul saat ringkasan/kategori/bulan diketuk. */
@Composable
private fun RekapDetailOverlay(
    detail: RekapDetailData,
    currencyFormat: NumberFormat,
    onDismiss: () -> Unit,
    onEditTransaction: (FinancialTransaction) -> Unit,
    onApplyFilter: () -> Unit
) {
    val semantic = LocalSemanticColors.current
    val amountColor = when (detail.amountIsIncome) {
        true -> semantic.income
        false -> semantic.expense
        null -> when {
            detail.amount > 0 -> semantic.income
            detail.amount < 0 -> semantic.expense
            else -> MaterialTheme.colorScheme.onSurface
        }
    }
    val countText = stringResource(R.string.rekap_detail_count, detail.transactions.size)
    val emptyText = stringResource(R.string.rekap_detail_empty)
    val closeLabel = stringResource(R.string.rekap_detail_close)
    val filterLabel = stringResource(R.string.rekap_detail_filter)
    val timeFormat = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.forLanguageTag("id-ID")) }
    val scrimInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismiss)
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 0.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .testTag("rekap_detail_overlay")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = detail.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("rekap_detail_close")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = closeLabel,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = detail.amountLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = currencyFormat.format(detail.amount),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = amountColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Text(
                                text = countText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (detail.transactions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = emptyText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        detail.transactions.forEach { tx ->
                            DetailTransactionRow(
                                transaction = tx,
                                timeFormat = timeFormat,
                                currencyFormat = currencyFormat,
                                onClick = { onEditTransaction(tx) }
                            )
                        }
                    }
                }
                if (detail.hasFilterAction) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onApplyFilter,
                        shape = RoundedCornerShape(Constants.Ui.CORNER_M.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("rekap_detail_filter")
                    ) {
                        Text(
                            text = filterLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

/** Baris transaksi ringkas di panel detail — ketuk untuk membuka edit transaksi. */
@Composable
private fun DetailTransactionRow(
    transaction: FinancialTransaction,
    timeFormat: SimpleDateFormat,
    currencyFormat: NumberFormat,
    onClick: () -> Unit
) {
    val semantic = LocalSemanticColors.current
    val isIncome = transaction.type == Constants.TransactionTypes.INCOME
    val amountColor = if (isIncome) semantic.income else semantic.expense
    val sign = if (isIncome) "+" else "−"
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rekap_detail_tx_${transaction.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isIncome) semantic.incomeBg else semantic.expenseBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = getCategoryIcon(transaction.category),
                    contentDescription = null,
                    tint = amountColor,
                    modifier = Modifier.size(17.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = transaction.description,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${transaction.category} · ${timeFormat.format(Date(transaction.timestamp))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "$sign ${currencyFormat.format(transaction.amount)}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = amountColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 140.dp)
            )
        }
    }
}

/**
 * Langkah navigasi bulan: [delta] -1/+1 dari [current]; null = mode "Semua".
 * Dari "Semua" langkah mundur masuk ke bulan berjalan; tidak pernah melewati
 * bulan berjalan ke depan.
 */
private fun stepMonth(current: Pair<Int, Int>?, currentMonth: Pair<Int, Int>, delta: Int): Pair<Int, Int>? {
    val base = current ?: return if (delta < 0) currentMonth else null
    val idx = base.first * 12 + (base.second - 1) + delta
    val next = (idx / 12) to (idx % 12 + 1)
    // Tidak boleh melewati bulan berjalan (Pair tidak punya compareTo).
    val beyondCurrent = next.first > currentMonth.first ||
        (next.first == currentMonth.first && next.second > currentMonth.second)
    return if (beyondCurrent) currentMonth else next
}
