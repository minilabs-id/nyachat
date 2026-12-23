package com.startupmini.nyachat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.analytics.BudgetLevel
import com.startupmini.nyachat.data.analytics.BudgetProgress
import com.startupmini.nyachat.data.analytics.MonthlyTrendPoint
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.FinancialTransaction
import com.startupmini.nyachat.data.local.RecurringRule
import com.startupmini.nyachat.data.remote.SyncStatus
import com.startupmini.nyachat.ui.theme.CoupleFinanceTheme
import com.startupmini.nyachat.ui.util.idrCurrencyFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Simulasi menyeluruh menu Rekap: layar penuh (top/kategori/riwayat sticky/
 * kosong/budget+recurring expanded/dark/sempit/RTL), banner saldo, navigasi
 * bulan, breakdown kategori (pita proporsi) + tren, header filter, kartu transaksi,
 * empty state, kartu anggaran, transaksi berulang, dan kartu AI.
 * Setiap skenario dirender (golden) sekaligus diuji invariant layout.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class RekapScenarioSimulationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val fmt = idrCurrencyFormat()
    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun str(id: Int): String = ctx.getString(id)

    @Before
    fun setup() {
        // tidak ada cache gambar di Rekap
    }

    // ── Data deterministik (Maret 2025) ─────────────────────────────────────

    private fun ts(year: Int, month: Int, day: Int, hour: Int = 10, min: Int = 30): Long {
        val cal = Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, hour, min, 0)
        }
        return cal.timeInMillis
    }

    private fun tx(
        id: Long,
        type: String,
        category: String,
        amount: Double,
        desc: String,
        loggedBy: String = "ISTRI",
        timestamp: Long = ts(2025, 3, 15)
    ) = FinancialTransaction(
        id = id, type = type, category = category, amount = amount,
        description = desc, loggedBy = loggedBy, timestamp = timestamp
    )

    private fun marchTransactions(): List<FinancialTransaction> = buildList {
        // Bulan terpilih Maret 2025
        add(tx(1, Constants.TransactionTypes.INCOME, Constants.Categories.SALARY, 8_500_000.0, "Gaji bulanan", "SUAMI", ts(2025, 3, 1, 8, 0)))
        add(tx(2, Constants.TransactionTypes.EXPENSE, Constants.Categories.GROCERIES, 1_250_000.0, "Belanja sembako mingguan di pasar", "ISTRI", ts(2025, 3, 15, 9, 15)))
        add(tx(3, Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 320_000.0, "Makan siang keluarga", "SUAMI", ts(2025, 3, 15, 12, 40)))
        add(tx(4, Constants.TransactionTypes.EXPENSE, Constants.Categories.TRANSPORT, 150_000.0, "Bensin", "SUAMI", ts(2025, 3, 16, 7, 20)))
        add(tx(5, Constants.TransactionTypes.EXPENSE, Constants.Categories.UTILITIES, 950_000.0, "Listrik & air bulan Maret", "ISTRI", ts(2025, 3, 16, 19, 5)))
        add(tx(6, Constants.TransactionTypes.EXPENSE, Constants.Categories.HEALTH, 480_000.0, "Vitamin dan skincare", "ISTRI", ts(2025, 3, 17, 15, 45)))
        add(tx(7, Constants.TransactionTypes.EXPENSE, Constants.Categories.ENTERTAINMENT, 1_100_000.0, "Nonton dan makan malam", "SUAMI", ts(2025, 3, 17, 20, 10)))
        add(tx(8, Constants.TransactionTypes.INCOME, Constants.Categories.BONUS, 500_000.0, "Bonus proyek", "SUAMI", ts(2025, 3, 17, 21, 0)))
        // Bulan-bulan sebelumnya untuk tren 6 bulan + MoM
        for (i in 1..5) {
            val month = 3 - i
            val year = if (month >= 1) 2025 else 2024
            val m = if (month >= 1) month else month + 12
            add(tx(100L + i, Constants.TransactionTypes.INCOME, Constants.Categories.SALARY, 8_000_000.0, "Gaji $m/$year", "SUAMI", ts(year, m, 1, 8, 0)))
            add(tx(200L + i, Constants.TransactionTypes.EXPENSE, Constants.Categories.GROCERIES, 900_000.0 + i * 50_000.0, "Sembako $m/$year", "ISTRI", ts(year, m, 10, 10, 0)))
            add(tx(300L + i, Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 700_000.0, "Makan $m/$year", "SUAMI", ts(year, m, 12, 12, 0)))
        }
    }

    private fun marchBudgets(): List<CategoryBudget> = listOf(
        CategoryBudget(category = Constants.Categories.GROCERIES, monthlyLimitAmount = 1_500_000.0),
        CategoryBudget(category = Constants.Categories.FOOD, monthlyLimitAmount = 300_000.0),
        CategoryBudget(category = Constants.Categories.TRANSPORT, monthlyLimitAmount = 500_000.0)
    )

    private fun sampleRules(): List<RecurringRule> = listOf(
        RecurringRule(
            cloudId = "r1", title = "Listrik bulanan", type = Constants.TransactionTypes.EXPENSE,
            category = Constants.Categories.UTILITIES, amount = 350_000.0, cadence = "MONTHLY",
            dayOfCycle = 5, nextRunAt = ts(2025, 4, 5, 8, 0), isActive = true
        ),
        RecurringRule(
            cloudId = "r2", title = "Uang jajan mingguan anak dengan nama panjang sekali", type = Constants.TransactionTypes.EXPENSE,
            category = Constants.Categories.KIDS, amount = 100_000.0, cadence = "WEEKLY",
            dayOfCycle = 2, nextRunAt = ts(2025, 4, 1, 8, 0), isActive = true
        ),
        RecurringRule(
            cloudId = "r3", title = "Langganan lama", type = Constants.TransactionTypes.EXPENSE,
            category = Constants.Categories.ENTERTAINMENT, amount = 50_000.0, cadence = "MONTHLY",
            dayOfCycle = 10, nextRunAt = ts(2025, 4, 10, 8, 0), isActive = false
        )
    )

    // ── Helper scene & snapshot ─────────────────────────────────────────────

    private fun setScene(
        dark: Boolean = false,
        fontScale: Float = 1f,
        rtl: Boolean = false,
        content: @Composable () -> Unit
    ) {
        composeRule.setContent {
            CoupleFinanceTheme(darkTheme = dark) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) { content() }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun setFullRekap(
        state: RekapScreenState = RekapScreenState().apply { selectedMonth = 2025 to 3 },
        transactions: List<FinancialTransaction> = marchTransactions(),
        totalIncome: Double = 0.0,
        totalExpense: Double = 0.0,
        syncStatus: SyncStatus = SyncStatus.SYNCED,
        lastSyncedAtMillis: Long? = ts(2025, 3, 17, 21, 5),
        insights: List<String> = listOf(
            "Pengeluaran terbesar bulan ini ada di Hiburan & Belanja.",
            "Sisa saldo masih positif; anggaran Makanan sudah terlampaui."
        ),
        budgets: List<CategoryBudget> = marchBudgets(),
        recurringRules: List<RecurringRule> = sampleRules(),
        initialIndex: Int = 0,
        dark: Boolean = false,
        fontScale: Float = 1f,
        rtl: Boolean = false,
        onAdd: () -> Unit = {},
        onDelete: (FinancialTransaction) -> Unit = {},
        onEdit: (FinancialTransaction) -> Unit = {}
    ) {
        composeRule.setContent {
            CoupleFinanceTheme(darkTheme = dark) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
                        RekapScreen(
                            state = state,
                            transactions = transactions,
                            totalIncome = totalIncome,
                            totalExpense = totalExpense,
                            isAuditLoading = false,
                            onGenerateAudit = {},
                            isMonthlyLoading = false,
                            onGenerateMonthly = {},
                            onAddTransactionClicked = onAdd,
                            onDeleteTransaction = onDelete,
                            onEditTransaction = onEdit,
                            syncStatus = syncStatus,
                            lastSyncedAtMillis = lastSyncedAtMillis,
                            insights = insights,
                            budgets = budgets,
                            recurringRules = recurringRules,
                            listState = listState
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun snap(name: String) {
        val path = "src/test/snapshots/screens/rekap_sim/$name.png"
        File(path).parentFile?.mkdirs()
        composeRule.onRoot().captureRoboImage(path)
    }

    private fun capture(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        rtl: Boolean = false,
        content: @Composable () -> Unit
    ) {
        setScene(dark, fontScale, rtl, content)
        snap(name)
    }

    private fun px(dp: Float): Float = dp * composeRule.density.density

    private fun bounds(tag: String) =
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun boundsOfText(text: String, substring: Boolean = false) =
        composeRule.onNodeWithText(text, substring = substring, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot

    private fun heightDp(tag: String): Float = bounds(tag).height / composeRule.density.density

    private fun rootBounds() = composeRule.onRoot().fetchSemanticsNode().boundsInRoot

    private fun assertInsideRoot(label: String, b: androidx.compose.ui.geometry.Rect) {
        val r = rootBounds()
        assertTrue("$label keluar layar kiri (${b.left})", b.left >= r.left - px(1f))
        assertTrue("$label keluar layar kanan (${b.right} > ${r.right})", b.right <= r.right + px(1f))
    }

    // ── 1. Full screen: top ────────────────────────────────────────────────

    @Test
    fun `simulasi rekap penuh bagian atas`() {
        setFullRekap()
        snap("01_full_top")
        println("REKAP_METRIC full_top_root_h=${rootBounds().height / composeRule.density.density}")
        composeRule.onNodeWithTag("rekap_month_label").assertIsDisplayed()
        composeRule.onNodeWithText("Maret 2025", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("balance_banner_card").assertIsDisplayed()
        // Rekap v2: judul lingkup + rasio pengeluaran + pita anggaran.
        composeRule.onNodeWithText(str(R.string.rekap_balance_title_month), useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("balance_spending_ratio").assertIsDisplayed()
        composeRule.onNodeWithTag("budget_status_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("fab_add_transaction").assertIsDisplayed()
        // Progressive disclosure: kategori mulai terlihat, tren 6 bulan pindah
        // ke bagian "Wawasan" setelah riwayat (tidak lagi di layar pertama).
        composeRule.onNodeWithTag("category_breakdown_card").assertExists()
        val categoryTop = bounds("category_breakdown_card").top
        assertTrue(
            "kartu kategori mulai terlihat di layar pertama",
            categoryTop < rootBounds().bottom - px(80f)
        )
        assertTrue(
            "tren 6 bulan tidak lagi mendahului riwayat",
            composeRule.onAllNodesWithTag("multi_month_trend_card", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
        println("REKAP_METRIC banner_h=${heightDp("balance_banner_card")}")
        println("REKAP_METRIC budget_strip_h=${heightDp("budget_status_strip")}")
        assertInsideRoot("balance_banner", bounds("balance_banner_card"))
        assertInsideRoot("budget_status_strip", bounds("budget_status_strip"))
    }

    // ── 2. Full screen: kategori & AI ──────────────────────────────────────

    @Test
    fun `simulasi rekap penuh bagian kategori dan insight`() {
        // Urutan item kini: 0 banner, 1 anggaran, 2 berulang, 3 kategori, 4 riwayat.
        setFullRekap(initialIndex = 3)
        snap("02_full_categories")
        composeRule.onNodeWithTag("category_breakdown_card").assertIsDisplayed()
        assertInsideRoot("category_breakdown", bounds("category_breakdown_card"))
        val row = bounds("category_row_${Constants.Categories.GROCERIES}")
        assertInsideRoot("category_row_sembako", row)
        println("REKAP_METRIC breakdown_h=${heightDp("category_breakdown_card")}")
        println("REKAP_METRIC category_row_h=${row.height / composeRule.density.density}")
    }

    // ── 3. Full screen: riwayat + sticky header ────────────────────────────

    @Test
    fun `simulasi rekap penuh riwayat dengan header sticky`() {
        // Rekap v2: header sticky kini item ke-4 (0 banner, 1 anggaran,
        // 2 kategori, 3 judul riwayat, 4 header sticky).
        setFullRekap(initialIndex = 4)
        snap("03_full_history_sticky")
        val header = bounds("rekap_filter_header")
        println("REKAP_METRIC sticky_header_h=${header.height / composeRule.density.density}")
        assertInsideRoot("sticky_header", header)
        // Header default: pencarian terlipat (ikon saja), hemat tinggi.
        composeRule.onNodeWithTag("rekap_search_toggle").assertIsDisplayed()
        assertTrue(
            "field pencarian tidak boleh makan tempat saat terlipat",
            composeRule.onAllNodesWithTag("rekap_search_field", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
        composeRule.onNodeWithTag("rekap_search_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rekap_search_field").assertIsDisplayed()
        composeRule.onNodeWithTag("rekap_search_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transaction_item_2").assertIsDisplayed()
        val card = bounds("transaction_item_2")
        println("REKAP_METRIC tx_card_h=${card.height / composeRule.density.density}")
        assertInsideRoot("tx_card", card)
        // Evaluasi Rekap: header sticky dirampingkan (pencarian dilipat).
        val headerDp = header.height / composeRule.density.density
        assertTrue("header sticky masih terlalu tinggi ($headerDp dp)", headerDp <= 140f)
    }

    // ── 4. Full screen: kosong benar-benar baru ────────────────────────────

    @Test
    fun `simulasi rekap kosong tanpa transaksi dan tanpa filter`() {
        val state = RekapScreenState().apply { selectedMonth = null }
        setFullRekap(
            state = state, transactions = emptyList(), totalIncome = 0.0, totalExpense = 0.0,
            budgets = emptyList(), recurringRules = emptyList(), insights = emptyList(),
            lastSyncedAtMillis = null
        )
        composeRule.onNodeWithTag("rekap_list")
            .performScrollToNode(hasTestTag("rekap_empty_state"))
        composeRule.waitForIdle()
        snap("04_full_empty_brand_new")
        composeRule.onNodeWithText(str(R.string.rekap_empty_title), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.rekap_empty_hint), useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            "tombol hapus filter tidak boleh muncul saat memang kosong",
            composeRule.onAllNodesWithTag("rekap_clear_filter_button").fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            "trend tidak tampil saat kosong",
            composeRule.onAllNodesWithTag("multi_month_trend_card").fetchSemanticsNodes().isEmpty()
        )
    }

    // ── 5. Full screen: kosong karena filter/pencarian ─────────────────────

    @Test
    fun `simulasi rekap kosong karena filter dan pencarian`() {
        val state = RekapScreenState().apply {
            selectedMonth = 2025 to 3
            selectedFilterTab = 0
            searchQuery = "tidak-ada-yang-cocok"
        }
        setFullRekap(state = state)
        composeRule.onNodeWithTag("rekap_list")
            .performScrollToNode(hasTestTag("rekap_empty_state"))
        composeRule.waitForIdle()
        snap("05_full_empty_filtered")
        composeRule.onNodeWithText(str(R.string.ux_no_filter_results), useUnmergedTree = true).assertIsDisplayed()
        val clear = bounds("rekap_clear_filter_button")
        println("REKAP_METRIC clear_filter_h=${clear.height / composeRule.density.density}")
        assertTrue("tombol hapus filter minimal 48dp", clear.height >= px(48f) - 0.5f)
        composeRule.onNodeWithTag("rekap_clear_filter_button").performClick()
        composeRule.waitForIdle()
        assertEquals("", state.searchQuery)
        assertEquals(null, state.selectedMonth)
        assertEquals(0, state.selectedFilterTab)
    }

    // ── 6. Banner saldo: 4 status sinkron + positif/negatif/nol ────────────

    @Test
    fun `simulasi banner saldo semua status sinkron`() {
        setScene {
            BalanceBannerCard(
                totalIncome = 8_500_000.0, totalExpense = 4_250_000.0, balance = 4_250_000.0,
                syncStatus = SyncStatus.SYNCED, lastSyncedAtMillis = ts(2025, 3, 17, 21, 5)
            )
            BalanceBannerCard(
                totalIncome = 2_000_000.0, totalExpense = 3_500_000.0, balance = -1_500_000.0,
                syncStatus = SyncStatus.OFFLINE
            )
            BalanceBannerCard(
                totalIncome = 1_000_000.0, totalExpense = 1_000_000.0, balance = 0.0,
                syncStatus = SyncStatus.ERROR
            )
            BalanceBannerCard(
                totalIncome = 0.0, totalExpense = 0.0, balance = 0.0,
                syncStatus = SyncStatus.SYNCING
            )
        }
        snap("06_balance_banners")
        // Semua kartu muat horizontal.
        val root = rootBounds()
        val cards = composeRule.onAllNodesWithTag("balance_banner_card", useUnmergedTree = true)
            .fetchSemanticsNodes()
        println("REKAP_METRIC banner_h=${cards.first().boundsInRoot.height / composeRule.density.density}")
        assertEquals(4, cards.size)
        cards.forEach { assertInsideRoot("banner", it.boundsInRoot) }
        assertTrue("banner tidak melebihi lebar layar", cards.first().boundsInRoot.width <= root.width)
        composeRule.onNodeWithText(fmt.format(-1_500_000.0), useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText(str(R.string.sync_status_offline), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            composeRule.onAllNodesWithText(str(R.string.sync_status_error), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
    }

    // ── 7. Navigasi bulan ──────────────────────────────────────────────────

    @Test
    fun `simulasi navigasi bulan semua dan bulan terpilih`() {
        var stepped = 0
        var cleared = 0
        setScene {
            RekapMonthNav(
                selectedMonth = null, currentYearMonth = 2025 to 3, monthLabel = null,
                onStep = { stepped += it }, onClear = { cleared++ }
            )
            RekapMonthNav(
                selectedMonth = 2025 to 2, currentYearMonth = 2025 to 3, monthLabel = "Februari 2025",
                onStep = { stepped += it }, onClear = { cleared++ }
            )
        }
        snap("07_month_nav")
        val prev = composeRule.onAllNodesWithTag("rekap_prev_month", useUnmergedTree = true)
            .fetchSemanticsNodes().first().boundsInRoot
        val next = composeRule.onAllNodesWithTag("rekap_next_month", useUnmergedTree = true)
            .fetchSemanticsNodes().first().boundsInRoot
        val all = bounds("rekap_month_all_button")
        println("REKAP_METRIC month_nav_prev=${prev.width / composeRule.density.density}x${prev.height / composeRule.density.density}")
        assertTrue("tombol prev >=48dp", prev.width >= px(48f) - 0.5f && prev.height >= px(48f) - 0.5f)
        assertTrue("tombol next >=48dp", next.width >= px(48f) - 0.5f && next.height >= px(48f) - 0.5f)
        assertTrue("tombol Semua >=48dp", all.height >= px(48f) - 0.5f)
        assertInsideRoot("month_all_button", all)
        composeRule.onAllNodesWithTag("rekap_month_label").fetchSemanticsNodes().let { assertEquals(2, it.size) }
        composeRule.onNodeWithTag("rekap_month_all_button").performClick()
        assertEquals(1, cleared)
    }

    // ── 8. Breakdown kategori (pita proporsi + ikon/nominal/persen) ─────────

    @Test
    fun `simulasi breakdown kategori ikon nominal persen`() {
        var clicked: String? = null
        val totals = listOf(
            Constants.Categories.ENTERTAINMENT to 1_100_000.0,
            Constants.Categories.GROCERIES to 1_250_000.0,
            Constants.Categories.UTILITIES to 950_000.0,
            Constants.Categories.HEALTH to 480_000.0,
            Constants.Categories.FOOD to 320_000.0
        )
        setScene {
            RekapCategoryBreakdown(
                categoryTotals = totals,
                totalExpense = 4_100_000.0,
                colors = com.startupmini.nyachat.ui.theme.LocalSemanticColors.current.categoryPalette,
                selectedCategory = Constants.Categories.GROCERIES,
                onCategoryClick = { clicked = it }
            )
        }
        snap("08_category_breakdown")
        // Evaluasi Rekap: pita proporsi (garis persenan) dihapus — cukup baris.
        assertTrue(
            "pita proporsi tidak boleh ada",
            composeRule.onAllNodesWithTag("category_share_strip", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
        val card = bounds("category_breakdown_card")
        assertInsideRoot("category_breakdown_card", card)
        // Nama kategori tidak boleh tergencet oleh kolom nominal (bug weight).
        val name = boundsOfText(Constants.Categories.GROCERIES)
        val amount = boundsOfText(fmt.format(1_250_000.0))
        val row = bounds("category_row_${Constants.Categories.GROCERIES}")
        println("REKAP_METRIC cat_name_w=${name.width / composeRule.density.density} cat_amount_w=${amount.width / composeRule.density.density} row_w=${row.width / composeRule.density.density}")
        assertTrue("nama kategori harus terlihat (width=${name.width}px)", name.width >= px(40f))
        assertTrue("nominal harus terlihat (width=${amount.width}px)", amount.width >= px(30f))
        assertTrue("nama & nominal tidak tumpang tindih", name.right <= amount.left + px(1f))
        assertTrue("nominal di dalam card", amount.right <= card.right + px(1f))
        composeRule.onNodeWithTag("category_row_${Constants.Categories.GROCERIES}").performClick()
        assertEquals(Constants.Categories.GROCERIES, clicked)
    }

    // ── 9. Breakdown banyak kategori + nama panjang + Lainnya ──────────────

    @Test
    fun `simulasi breakdown banyak kategori dengan nama panjang`() {
        val amounts = listOf(
            Constants.Categories.GROCERIES, Constants.Categories.FOOD,
            Constants.Categories.UTILITIES, Constants.Categories.KIDS,
            Constants.Categories.TRANSPORT, Constants.Categories.HEALTH,
            Constants.Categories.ENTERTAINMENT, Constants.Categories.EDUCATION
        )
        val totals = amounts.mapIndexed { i, cat -> cat to ((8 - i) * 375_000.0) }
        setScene {
            RekapCategoryBreakdown(
                categoryTotals = totals,
                totalExpense = totals.sumOf { it.second },
                colors = com.startupmini.nyachat.ui.theme.LocalSemanticColors.current.categoryPalette,
                selectedCategory = null,
                onCategoryClick = {}
            )
        }
        snap("09_category_breakdown_many")
        assertTrue(
            "pita proporsi tidak boleh ada",
            composeRule.onAllNodesWithTag("category_share_strip", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
        val card = bounds("category_breakdown_card")
        println("REKAP_METRIC breakdown_many_h=${card.height / composeRule.density.density}")
        assertInsideRoot("category_breakdown_many", card)
        assertTrue(
            "kategori kecil dilipat jadi Lainnya",
            composeRule.onAllNodesWithText("Lainnya", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        )
        // Palet Rekap v4 = 5 hue kromatik + netral → Top-5 + Lainnya.
        val expectedRows = amounts.take(5) + "Lainnya"
        expectedRows.forEach { cat ->
            val row = bounds("category_row_$cat")
            assertInsideRoot("category_row_$cat", row)
        }
        assertTrue(
            "baris kategori keenam dilipat (tidak ada baris ${amounts[5]})",
            composeRule.onAllNodesWithTag("category_row_${amounts[5]}", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
    }

    // ── 10. Tren multi-bulan ───────────────────────────────────────────────

    @Test
    fun `simulasi grafik tren enam bulan`() {
        val points = listOf(
            MonthlyTrendPoint(2024, 10, 8_000_000.0, 4_200_000.0),
            MonthlyTrendPoint(2024, 11, 8_000_000.0, 5_100_000.0),
            MonthlyTrendPoint(2024, 12, 8_500_000.0, 6_800_000.0),
            MonthlyTrendPoint(2025, 1, 0.0, 0.0),
            MonthlyTrendPoint(2025, 2, 8_000_000.0, 3_200_000.0),
            MonthlyTrendPoint(2025, 3, 9_000_000.0, 4_250_000.0)
        )
        var clickedPoint: MonthlyTrendPoint? = null
        setScene {
            MultiMonthTrendCard(
                points = points,
                currencyFormat = fmt,
                onMonthClick = { clickedPoint = it }
            )
        }
        snap("10_trend_months")
        val card = bounds("multi_month_trend_card")
        assertInsideRoot("trend_card", card)
        // Evaluasi Rekap: grafik 2 garis (bukan baris bar) ada di dalam kartu.
        val chart = bounds("trend_line_chart")
        assertInsideRoot("trend_chart", chart)
        assertTrue("grafik garis cukup tinggi (${chart.height}px)", chart.height >= px(100f))
        points.forEach { p ->
            val label = boundsOfText(p.label)
            assertInsideRoot("trend_label_${p.label}", label)
        }
        composeRule.onNodeWithTag("trend_month_${points[2].year}_${points[2].month}").performClick()
        assertEquals(points[2], clickedPoint)
        println("REKAP_METRIC trend_h=${card.height / composeRule.density.density}")
    }

    // ── 11. Header filter: sticky, search, chip kategori ───────────────────

    @Test
    fun `simulasi header filter dengan pencarian dan chip kategori`() {
        var query = "nasi"
        var tab = 1
        var clearedCategory = 0
        setScene {
            RekapFilterHeader(
                bannerVisible = true, balance = 4_250_000.0,
                balanceColor = MaterialTheme.colorScheme.primary, currencyFormat = fmt,
                selectedFilterTab = 0, onTabSelected = {},
                selectedCategory = null, onClearCategory = {},
                searchQuery = "", onSearchQueryChange = {}
            )
            RekapFilterHeader(
                bannerVisible = false, balance = 4_250_000.0,
                balanceColor = MaterialTheme.colorScheme.primary, currencyFormat = fmt,
                balanceLabel = "Saldo bulan ini",
                selectedFilterTab = tab, onTabSelected = { tab = it },
                selectedCategory = "Kesehatan & Skincare", onClearCategory = { clearedCategory++ },
                searchQuery = query, onSearchQueryChange = { query = it }
            )
        }
        snap("11_filter_header_states")
        val headers = composeRule.onAllNodesWithTag("rekap_filter_header", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals(2, headers.size)
        val h1 = headers[0].boundsInRoot.height / composeRule.density.density
        val h2 = headers[1].boundsInRoot.height / composeRule.density.density
        println("REKAP_METRIC header_visible_banner_h=$h1")
        println("REKAP_METRIC header_scrolled_chip_search_h=$h2")
        val chip = bounds("rekap_category_filter_chip")
        println("REKAP_METRIC category_chip=${chip.width / composeRule.density.density}x${chip.height / composeRule.density.density}")
        assertInsideRoot("category_filter_chip", chip)
        assertTrue("chip filter kategori minimal 36dp", chip.height >= px(36f) - 0.5f)
        composeRule.onNodeWithTag("rekap_category_filter_chip").performClick()
        assertEquals(1, clearedCategory)
        val clearSearch = composeRule.onNodeWithContentDescription(str(R.string.rekap_search_clear))
        val clearBounds = clearSearch.fetchSemanticsNode().boundsInRoot
        assertTrue("tombol hapus pencarian >=48dp", clearBounds.width >= px(48f) - 0.5f && clearBounds.height >= px(48f) - 0.5f)
        clearSearch.performClick()
        assertEquals("", query)
        // Pencarian header pertama terlipat (hanya ikon); ketuk untuk membuka.
        assertEquals(
            1,
            composeRule.onAllNodesWithTag("rekap_search_field", useUnmergedTree = true)
                .fetchSemanticsNodes().size
        )
        composeRule.onAllNodesWithTag("rekap_search_toggle", useUnmergedTree = true)[0].performClick()
        composeRule.waitForIdle()
        assertEquals(
            2,
            composeRule.onAllNodesWithTag("rekap_search_field", useUnmergedTree = true)
                .fetchSemanticsNodes().size
        )
        val toggle = composeRule.onAllNodesWithTag("rekap_search_toggle", useUnmergedTree = true)
            .fetchSemanticsNodes().first().boundsInRoot
        assertTrue("tombol pencarian >=48dp", toggle.width >= px(48f) - 0.5f && toggle.height >= px(48f) - 0.5f)
    }

    // ── 12. Kartu transaksi: semua varian ──────────────────────────────────

    @Test
    fun `simulasi kartu transaksi varian panjang dan nominal besar`() {
        val items = listOf(
            tx(201, Constants.TransactionTypes.EXPENSE, Constants.Categories.GROCERIES, 1_250_000.0, "Belanja sembako mingguan di pasar", "ISTRI", ts(2025, 3, 15, 9, 15)),
            tx(202, Constants.TransactionTypes.INCOME, Constants.Categories.SALARY, 8_500_000.0, "Gaji bulanan", "SUAMI", ts(2025, 3, 1, 8, 0)),
            tx(203, Constants.TransactionTypes.EXPENSE, Constants.Categories.EDUCATION, 1_234_567_890.0, "Biaya pendidikan anak semester genap tahun ajaran ini dengan keterangan yang sangat panjang sekali", "Bendahara", ts(2025, 3, 16, 7, 5)),
            tx(204, Constants.TransactionTypes.EXPENSE, "Kategori dengan nama yang sangat panjang sekali", 99_000.0, "Kategori panjang", "Anggota", ts(2025, 3, 17, 23, 59))
        )
        setScene {
            items.forEach { item ->
                TransactionItemCard(transaction = item, onDelete = {}, onEdit = {}, currencyFormat = fmt)
            }
        }
        snap("12_transaction_items")
        val root = rootBounds()
        items.forEach { item ->
            val card = bounds("transaction_item_${item.id}")
            assertInsideRoot("tx_${item.id}", card)
            assertTrue("tx_${item.id} tidak melebihi layar", card.width <= root.width)
            println("REKAP_METRIC tx_${item.id}_h=${card.height / composeRule.density.density}")
        }
        // Menu aksi bisa dijangkau tanpa swipe.
        composeRule.onAllNodesWithContentDescription(str(R.string.rekap_more_actions), useUnmergedTree = true)
            .fetchSemanticsNodes().let { assertEquals(4, it.size) }
        // Deskripsi panjang bisa di-expand.
        composeRule.onNodeWithText(items[2].description, useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(items[2].description, useUnmergedTree = true)
            .assert(
                androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                    str(R.string.ux_desc_expanded)
                )
            )
    }

    // ── 13. Empty state (komponen) ─────────────────────────────────────────

    @Test
    fun `simulasi empty state kosong dan terfilter`() {
        var cleared = 0
        setScene {
            RekapEmptyState(isFiltered = false)
            RekapEmptyState(isFiltered = true, onClearFilter = { cleared++ })
        }
        snap("13_empty_states")
        composeRule.onNodeWithText(str(R.string.rekap_empty_title), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.ux_no_filter_results), useUnmergedTree = true).assertIsDisplayed()
        val clear = bounds("rekap_clear_filter_button")
        println("REKAP_METRIC empty_clear_h=${clear.height / composeRule.density.density}")
        assertTrue("tombol hapus filter >=48dp", clear.height >= px(48f) - 0.5f)
        composeRule.onNodeWithTag("rekap_clear_filter_button").performClick()
        assertEquals(1, cleared)
    }

    // ── 14. Kartu anggaran & transaksi berulang ────────────────────────────

    @Test
    fun `simulasi kartu anggaran dan transaksi berulang`() {
        val progress = listOf(
            BudgetProgress(Constants.Categories.GROCERIES, 1_500_000.0, 1_250_000.0, 83.3, 80, BudgetLevel.WARNING),
            BudgetProgress(Constants.Categories.FOOD, 300_000.0, 320_000.0, 106.7, 80, BudgetLevel.EXCEEDED),
            BudgetProgress(Constants.Categories.TRANSPORT, 500_000.0, 150_000.0, 30.0, 80, BudgetLevel.SAFE)
        )
        setScene {
            BudgetSectionCard(progressList = progress, currencyFormat = fmt, onAddBudget = {}, onEditBudget = {})
            RecurringSectionCard(rules = sampleRules(), currencyFormat = fmt, onAddRule = {}, onEditRule = {})
        }
        snap("14_budget_recurring_cards")
        val budget = bounds("budget_section_card")
        val recurring = bounds("recurring_section_card")
        assertInsideRoot("budget_card", budget)
        assertInsideRoot("recurring_card", recurring)
        println("REKAP_METRIC budget_h=${budget.height / composeRule.density.density}")
        println("REKAP_METRIC recurring_h=${recurring.height / composeRule.density.density}")
        composeRule.onNodeWithText(Constants.Categories.FOOD, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Uang jajan mingguan anak dengan nama panjang sekali", useUnmergedTree = true)
            .assertIsDisplayed()
        // Evaluasi Rekap: teks persen dihapus — angka persis + status warna ada di
        // teks "Rp X dari Rp Y".
        val exceededText = ctx.getString(
            R.string.budget_spent_of_limit, fmt.format(320_000.0), fmt.format(300_000.0)
        )
        assertTrue(
            "teks anggaran terlampaui tampil",
            composeRule.onAllNodesWithText(exceededText, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        val warningText = ctx.getString(
            R.string.budget_spent_of_limit, fmt.format(1_250_000.0), fmt.format(1_500_000.0)
        )
        assertTrue(
            "teks anggaran mendekati batas tampil",
            composeRule.onAllNodesWithText(warningText, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            composeRule.onAllNodesWithText(str(R.string.recurring_status_inactive), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
    }

    // ── 15. Kartu insight AI ───────────────────────────────────────────────

    @Test
    fun `simulasi kartu insight AI offline dengan daftar insight`() {
        var monthlyClicks = 0
        var auditClicks = 0
        setScene {
            InsightsAiCard(
                insights = listOf(
                    "Pengeluaran terbesar: Nonton dan makan malam (Rp 1.100.000).",
                    "Rata-rata pengeluaran harian Rp 137.097."
                ),
                isAuditLoading = false,
                onGenerateAudit = { auditClicks++ },
                isMonthlyLoading = false,
                onGenerateMonthly = { monthlyClicks++ },
                isOffline = true
            )
        }
        snap("15_ai_insights_card")
        val card = bounds("ai_insights_card")
        assertInsideRoot("ai_card", card)
        println("REKAP_METRIC ai_card_h=${card.height / composeRule.density.density}")
        composeRule.onNodeWithText(str(R.string.ux_ai_offline_notice), useUnmergedTree = true).assertIsDisplayed()
        // Satu pintu masuk: tombol "Analisis AI" >= 48dp.
        val analyze = bounds("ai_analyze_button")
        assertTrue("tombol analisis AI >=48dp", analyze.height >= px(48f) - 0.5f)
        // Ketuk → menu pilihan laporan (bulanan / audit keuangan).
        composeRule.onNodeWithTag("ai_analyze_button").performClick()
        composeRule.waitForIdle()
        val audit = bounds("ai_audit_button")
        val monthly = bounds("ai_monthly_button")
        assertTrue("item audit >=48dp", audit.height >= px(48f) - 0.5f)
        assertTrue("item bulanan >=48dp", monthly.height >= px(48f) - 0.5f)
        snap("15b_ai_menu_open")
        composeRule.onNodeWithTag("ai_audit_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, auditClicks)
        assertEquals(0, monthlyClicks)
        composeRule.onNodeWithTag("ai_analyze_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ai_monthly_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, monthlyClicks)
    }

    // ── 16. Full screen dark riwayat ───────────────────────────────────────

    @Test
    fun `simulasi rekap penuh mode gelap riwayat`() {
        setFullRekap(initialIndex = 4, dark = true)
        snap("16_full_dark_history")
        composeRule.onNodeWithTag("rekap_filter_header").assertIsDisplayed()
        composeRule.onNodeWithTag("transaction_item_2").assertIsDisplayed()
        assertInsideRoot("dark_tx", bounds("transaction_item_2"))
    }

    // ── 17. Full screen narrow 320dp font 1.5x ─────────────────────────────

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `simulasi rekap penuh layar sempit 320dp font 1 5x`() {
        setFullRekap(fontScale = 1.5f)
        snap("17_full_narrow_320_font15")
        val banner = bounds("balance_banner_card")
        assertInsideRoot("banner_narrow", banner)
        val root = rootBounds()
        assertTrue("banner tidak melebihi layar sempit", banner.width <= root.width)
        println("REKAP_METRIC narrow_banner_h=${banner.height / composeRule.density.density}")
        println("REKAP_METRIC narrow_root_w=${root.width / composeRule.density.density}")
        composeRule.onNodeWithTag("fab_add_transaction").assertIsDisplayed()
    }

    // ── 18. Komponen ekstrem: 320dp font 2x ────────────────────────────────

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `simulasi komponen rekap layar sempit font 2x`() {
        setScene(fontScale = 2f) {
            TransactionItemCard(
                transaction = tx(
                    210, Constants.TransactionTypes.EXPENSE,
                    "Kategori dengan nama yang sangat panjang sekali", 1_234_567_890.0,
                    "Deskripsi transaksi yang juga sangat panjang untuk menguji pembungkusan",
                    "Bendahara", ts(2025, 3, 16, 7, 5)
                ),
                onDelete = {}, onEdit = {}, currencyFormat = fmt
            )
            RekapEmptyState(isFiltered = true)
        }
        snap("18_narrow_320_font20")
        val root = rootBounds()
        val card = bounds("transaction_item_210")
        assertInsideRoot("tx_font2", card)
        assertTrue("kartu transaksi muat di 320dp font 2x", card.width <= root.width)
        println("REKAP_METRIC font2_tx_h=${card.height / composeRule.density.density}")
        // Tombol hapus filter tetap >= target sentuh.
        val clear = bounds("rekap_clear_filter_button")
        assertTrue("tombol hapus filter font 2x >=48dp", clear.height >= px(48f) - 0.5f)
        assertInsideRoot("clear_filter_font2", clear)
    }

    // ── 19. Full screen RTL ────────────────────────────────────────────────

    @Test
    fun `simulasi rekap penuh tata letak RTL`() {
        setFullRekap(initialIndex = 4, rtl = true)
        snap("19_full_rtl")
        val header = bounds("rekap_filter_header")
        val card = bounds("transaction_item_2")
        assertInsideRoot("rtl_header", header)
        assertInsideRoot("rtl_tx", card)
        assertTrue("kartu RTL muat layar", card.width <= rootBounds().width)
    }

    // ── 20. Full screen: budget & recurring di-expand ──────────────────────

    @Test
    fun `simulasi rekap penuh bagian anggaran dan berulang terbuka`() {
        setFullRekap()
        // Rekap v2: pita anggaran ringkas di bawah ringkasan → tap membuka
        // rincian penuh di tempat yang sama (satu ketuk).
        composeRule.onNodeWithTag("budget_status_strip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("budget_section_card").assertIsDisplayed()
        assertInsideRoot("budget_expanded", bounds("budget_section_card"))
        // Transaksi berulang ada di bagian "Wawasan" setelah riwayat → gulir.
        composeRule.onNodeWithTag("rekap_list")
            .performScrollToNode(hasText(str(R.string.rekap_recurring_section_title)))
        composeRule.waitForIdle()
        composeRule.onNodeWithText(str(R.string.rekap_recurring_section_title), useUnmergedTree = true)
            .performClick()
        composeRule.waitForIdle()
        // Kartu ter-expand ke bawah header; gulir agar seluruh kartu terlihat.
        composeRule.onNodeWithTag("rekap_list")
            .performScrollToNode(hasTestTag("recurring_section_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("recurring_section_card").assertIsDisplayed()
        snap("20_full_budget_recurring_expanded")
        assertInsideRoot("recurring_expanded", bounds("recurring_section_card"))
    }

    // ── 21. Drill-down detail dari banner saldo ────────────────────────────

    @Test
    fun `simulasi detail dari banner saldo pengeluaran pemasukan dan total`() {
        val state = RekapScreenState().apply { selectedMonth = 2025 to 3 }
        setFullRekap(state = state)
        // Pengeluaran
        composeRule.onNodeWithTag("balance_detail_expense").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rekap_detail_overlay").assertIsDisplayed()
        composeRule.onNodeWithText("Belanja sembako mingguan di pasar", useUnmergedTree = true)
            .assertIsDisplayed()
        assertTrue(
            "nominal pengeluaran tampil di detail",
            composeRule.onAllNodesWithText(fmt.format(4_250_000.0), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        snap("21_detail_expense")
        // Filter riwayat dari detail pengeluaran
        composeRule.onNodeWithTag("rekap_detail_filter").performClick()
        composeRule.waitForIdle()
        assertEquals(1, state.selectedFilterTab)
        assertTrue(
            "overlay tertutup setelah filter",
            composeRule.onAllNodesWithTag("rekap_detail_overlay", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
        // Pemasukan: buka lagi, cek judul + transaksi gaji.
        // ("Buka di riwayat" menggulir daftar ke header riwayat — kembali ke banner dulu.)
        composeRule.onNodeWithTag("rekap_list")
            .performScrollToNode(hasTestTag("balance_detail_income"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("balance_detail_income").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Gaji bulanan", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("rekap_detail_close").performClick()
        composeRule.waitForIdle()
        // Total saldo
        composeRule.onNodeWithTag("balance_detail_balance").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rekap_detail_overlay").assertIsDisplayed()
        assertTrue(
            "detail saldo memuat transaksi pemasukan & pengeluaran",
            composeRule.onAllNodesWithText("Belanja sembako mingguan di pasar", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Gaji bulanan", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        )
        composeRule.onNodeWithTag("rekap_detail_close").performClick()
    }

    // ── 22. Drill-down detail dari kategori pengeluaran ────────────────────

    @Test
    fun `simulasi detail dari kategori pengeluaran dan filter riwayat`() {
        val state = RekapScreenState().apply { selectedMonth = 2025 to 3 }
        setFullRekap(state = state, initialIndex = 3)
        composeRule.onNodeWithTag("category_row_${Constants.Categories.GROCERIES}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rekap_detail_overlay").assertIsDisplayed()
        // Teks yang sama bisa juga masih ter-compose di riwayat belakang overlay
        // (Rekap v2 menaruh riwayat tepat setelah kategori) → cukup pastikan ada.
        assertTrue(
            "transaksi kategori tampil di panel detail",
            composeRule.onAllNodesWithText("Belanja sembako mingguan di pasar", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        composeRule.onNodeWithTag("rekap_detail_tx_2").assertIsDisplayed()
        snap("22_detail_category")
        composeRule.onNodeWithTag("rekap_detail_filter").performClick()
        composeRule.waitForIdle()
        assertEquals(Constants.Categories.GROCERIES, state.selectedCategory)
        assertEquals(1, state.selectedFilterTab)
        assertTrue(
            "overlay tertutup setelah filter kategori",
            composeRule.onAllNodesWithTag("rekap_detail_overlay", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
        // "Buka di riwayat": gulir ke header riwayat + chip filter kategori tampil.
        composeRule.onNodeWithTag("rekap_category_filter_chip").assertIsDisplayed()
    }

    // ── 23. Drill-down detail dari bulan pada tren ─────────────────────────

    @Test
    fun `simulasi detail dari bulan pada grafik tren`() {
        val state = RekapScreenState().apply { selectedMonth = 2025 to 3 }
        setFullRekap(state = state)
        // Rekap v2: tren 6 bulan ada di bagian "Wawasan" setelah riwayat.
        // Gulir sampai kartu tren tidak tertutup FAB (dekat dasar layar).
        composeRule.onNodeWithTag("rekap_list")
            .performScrollToNode(hasTestTag("ai_insights_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("trend_month_2025_3").assertIsDisplayed()
        composeRule.onNodeWithTag("trend_month_2025_3").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rekap_detail_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("rekap_detail_tx_8").assertIsDisplayed()
        snap("23_detail_month")
        composeRule.onNodeWithTag("rekap_detail_filter").performClick()
        composeRule.waitForIdle()
        assertEquals(2025 to 3, state.selectedMonth)
        assertEquals(0, state.selectedFilterTab)
        assertTrue(
            "overlay tertutup setelah filter bulan",
            composeRule.onAllNodesWithTag("rekap_detail_overlay", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        )
    }

}
