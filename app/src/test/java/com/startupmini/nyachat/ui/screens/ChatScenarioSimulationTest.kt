package com.startupmini.nyachat.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.ChatMessage
import com.startupmini.nyachat.data.remote.BitmapCache
import com.startupmini.nyachat.data.remote.ReceiptStats
import com.startupmini.nyachat.ui.theme.CoupleFinanceTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Simulasi menyeluruh semua model bubble chat (r1.7.7): teks pendek/panjang,
 * URL/emoji, nominal tunggal/multi/campuran, balasan/edit, seluruh status
 * pengiriman, dokumen A/B/C, foto murni/caption/kecil/loading/gagal/placeholder
 * cloud, AI memproses & laporan AI panjang, thread gelap, 320dp font 1,5x,
 * serta tablet. Setiap skenario dirender (golden) SEKALIGUS diuji invariant
 * layout-nya (lebar bubble, tidak ada anak yang keluar dari bubble, dsb.).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ChatScenarioSimulationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val ts = 1_783_800_000_000L

    @Before
    fun setup() {
        BitmapCache.clearForTest()
    }

    @After
    fun tearDown() {
        BitmapCache.clearForTest()
    }

    // ── Helper render / snapshot ─────────────────────────────────────────────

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
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) { content() }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun snap(name: String) {
        val path = "src/test/snapshots/screens/sim/$name.png"
        File(path).parentFile?.mkdirs()
        composeRule.onRoot().captureRoboImage(path)
    }

    private fun capture(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        content: @Composable () -> Unit
    ) {
        setScene(dark = dark, fontScale = fontScale, content = content)
        snap(name)
    }

    private fun px(dp: Float): Float = dp * composeRule.density.density

    private fun bubbleBounds(id: Long) =
        composeRule.onNodeWithTag("chat_bubble_$id").fetchSemanticsNode().boundsInRoot

    private fun assertNodeInsideBubble(id: Long, label: String, text: String) {
        val b = bubbleBounds(id)
        val n = composeRule.onNodeWithText(text, substring = true, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "$label harus di dalam bubble (left=${n.left}, right=${n.right}, bubble=${b.left}..${b.right})",
            n.left >= b.left - px(1f) && n.right <= b.right + px(1f)
        )
        assertTrue(
            "$label tidak boleh melebar melewati bubble (width=${n.width}, bubbleWidth=${b.width})",
            n.width <= b.width + px(1f)
        )
    }

    private fun fakeImage(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(AndroidColor.rgb(247, 247, 242))
        val header = Paint().apply { color = AndroidColor.rgb(46, 125, 92) }
        canvas.drawRect(0f, 0f, w.toFloat(), h * 0.22f, header)
        val line = Paint().apply {
            color = AndroidColor.rgb(130, 130, 130)
            strokeWidth = 2f
        }
        var y = h * 0.34f
        while (y < h * 0.92f) {
            canvas.drawLine(w * 0.12f, y, w * 0.88f, y, line)
            y += h * 0.11f
        }
        return bmp
    }

    private fun seedImage(path: String, w: Int, h: Int) {
        BitmapCache.putMediaForTest(path, 1100, fakeImage(w, h))
    }

    private fun waitForImages(count: Int) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("Foto nota", useUnmergedTree = true)
                .fetchSemanticsNodes().size >= count
        }
    }

    // ── 1. Teks pendek & pengelompokan pengirim ─────────────────────────────

    @Test
    fun `simulasi teks pendek dan pesan berurutan pengirim sama`() {
        setScene {
            DateSeparator("Hari ini")
            ChatMessageBubble(
                message = ChatMessage(id = 1, sender = "Istri", messageText = "Ya", timestamp = ts),
                currentActiveSender = "Suami",
                showHeader = true
            )
            ChatMessageBubble(
                message = ChatMessage(id = 2, sender = "Istri", messageText = "OTW 10 menit", timestamp = ts + 60_000),
                currentActiveSender = "Suami",
                showHeader = false
            )
            ChatMessageBubble(
                message = ChatMessage(id = 3, sender = "Suami", messageText = "Siap", timestamp = ts + 120_000),
                currentActiveSender = "Suami",
                delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 1, read = 1, totalOthers = 1)
            )
        }
        snap("01_short_grouped")
        // Pendek tapi tetap punya footer waktu (semua bubble) — 1 waktu per bubble.
        assertTrue(
            composeRule.onAllNodesWithText("Ya", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            "bubble pendek tetap punya jam",
            composeRule.onAllNodesWithText(
                java.text.SimpleDateFormat("HH:mm", java.util.Locale.forLanguageTag("id-ID"))
                    .format(java.util.Date(ts)),
                useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
        )
        val b1 = bubbleBounds(1)
        val b3 = bubbleBounds(3)
        assertTrue("bubble pendek tidak boleh melebihi 280dp", b1.width <= px(280.5f))
        assertTrue("bubble teks pendek tetap ringkas (<70dp)", b1.height <= px(70f))
        assertTrue("bubble pendek milik sendiri ringkas (<70dp)", b3.height <= px(70f))
    }

    // ── 2. Teks panjang mengalir alami ──────────────────────────────────────

    @Test
    fun `simulasi teks panjang multi baris`() {
        val longText = "Rekap belanja bulan ini: sayuran, buah, daging ayam, ikan kembung, " +
            "bumbu dapur, susu, telur, dan kebutuhan kebersihan rumah. Totalnya masih aman, " +
            "tapi tolong ingatkan aku kalau sudah mendekati anggaran bulanan ya."
        setScene {
            ChatMessageBubble(
                message = ChatMessage(id = 10, sender = "Suami", messageText = longText, timestamp = ts),
                currentActiveSender = "Suami",
                delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 1, read = 1, totalOthers = 1)
            )
        }
        snap("02_long_paragraph")
        val b = bubbleBounds(10)
        val text = composeRule.onNodeWithText(longText, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("lebar bubble dibatasi <= 280dp", b.width <= px(280.5f))
        assertTrue("pesan panjang tidak dipotong 2 baris (tinggi=${text.height}px)", text.height > px(70f))
        assertTrue("teks di dalam bubble", text.left >= b.left - px(1f) && text.right <= b.right + px(1f))
    }

    // ── 3. URL/emoji panjang tanpa spasi ───────────────────────────────────

    @Test
    fun `simulasi teks URL panjang tanpa spasi dan emoji`() {
        val url = "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz0123456789/view?usp=sharing"
        val text = "$url 😂😂😂😂 #nota#belanja#bulanan"
        setScene {
            ChatMessageBubble(
                message = ChatMessage(id = 11, sender = "Istri", messageText = text, timestamp = ts),
                currentActiveSender = "Suami",
                showHeader = true
            )
        }
        snap("03_long_url_emoji")
        val b = bubbleBounds(11)
        val n = composeRule.onNodeWithText(text, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("URL panjang tidak boleh melebihi lebar bubble", n.left >= b.left - px(1f) && n.right <= b.right + px(1f))
        assertTrue("bubble tetap <= 280dp", b.width <= px(280.5f))
        assertTrue("semua teks tampil utuh (bukan 2 baris terpotong)", n.height > px(40f))
    }

    // ── 4. Varian nominal finansial ─────────────────────────────────────────

    @Test
    fun `simulasi badge nominal tunggal pemasukan pengeluaran dan multi campuran`() {
        setScene {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 20, sender = "Suami", messageText = "Beli nasi padang 50.000", timestamp = ts,
                    isFinancial = true, detectedAmount = 50_000.0,
                    detectedCategory = "Makanan & Minuman",
                    detectedType = Constants.TransactionTypes.EXPENSE, detectedBy = "HEURISTIK"
                ),
                currentActiveSender = "Suami",
                onOpenTransaction = {}
            )
            ChatMessageBubble(
                message = ChatMessage(
                    id = 21, sender = "Istri", messageText = "Gaji masuk 5.000.000", timestamp = ts + 60_000,
                    isFinancial = true, detectedAmount = 5_000_000.0,
                    detectedCategory = "Gaji & Pemasukan",
                    detectedType = Constants.TransactionTypes.INCOME, detectedBy = "AI"
                ),
                currentActiveSender = "Suami", showHeader = true,
                onOpenTransaction = {}
            )
            ChatMessageBubble(
                message = ChatMessage(
                    id = 22, sender = "Istri", messageText = "Bayar listrik 75.000, beli sayur 20.000, bensin 30.000", timestamp = ts + 120_000,
                    isFinancial = true, detectedAmount = 125_000.0,
                    detectedCategory = "Tagihan & Utilitas",
                    detectedType = Constants.TransactionTypes.EXPENSE,
                    detectedCount = 3, hasMixedTypes = true, detectedBy = "AI"
                ),
                currentActiveSender = "Suami", showHeader = false,
                onOpenTransaction = {}
            )
        }
        snap("04_financial_variants")
        assertTrue("nominal ringkas Rp50rb", composeRule.onAllNodesWithText("Rp50rb", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("nominal ringkas Rp5jt", composeRule.onAllNodesWithText("Rp5jt", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("multi ringkas 3x Rp125rb", composeRule.onAllNodesWithText("3x", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertNodeInsideBubble(20, "badge pengeluaran", "Rp50rb")
        assertNodeInsideBubble(21, "badge pemasukan", "Rp5jt")
        assertNodeInsideBubble(22, "badge multi", "3x")
    }

    // ── 5. Badge + banyak pembaca + edit (uji overflow footer) ─────────────

    @Test
    fun `simulasi badge finansial dengan banyak titik baca dan edit`() {
        setScene {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 23, sender = "Suami", messageText = "Bayar arisan keluarga 250.000", timestamp = ts,
                    isFinancial = true, detectedAmount = 250_000.0,
                    detectedCategory = "Keluarga & Sosial",
                    detectedType = Constants.TransactionTypes.EXPENSE,
                    editedAt = ts + 30_000, detectedBy = "HEURISTIK"
                ),
                currentActiveSender = "Suami",
                delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 6, read = 3, totalOthers = 6),
                onOpenTransaction = {}
            )
        }
        snap("05_financial_many_readers")
        val b = bubbleBounds(23)
        val badge = composeRule.onNodeWithTag("financial_badge_23").fetchSemanticsNode().boundsInRoot
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.forLanguageTag("id-ID")).format(java.util.Date(ts))
        val timeBounds = composeRule.onNodeWithText(time, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("badge tidak melewati bubble", badge.right <= b.right + px(1f))
        assertTrue("waktu tidak melewati bubble", timeBounds.right <= b.right + px(1f))
        assertTrue("badge cukup lebar untuk nominal (${badge.width}px)", badge.width >= px(90f))
        val overlap = badge.right > timeBounds.left && timeBounds.right > badge.left &&
            badge.bottom > timeBounds.top && timeBounds.bottom > badge.top
        assertTrue("badge & waktu tidak tumpang tindih (boleh wrap baris)", !overlap)
    }

    // ── 6. Balasan + diedit ────────────────────────────────────────────────

    @Test
    fun `simulasi balasan kutipan panjang dan penanda diedit`() {
        val msg = ChatMessage(
            id = 30, sender = "Istri", messageText = "Oke, besok aku transfer ya", timestamp = ts,
            replyToSender = "Suami",
            replyToText = "Bayar kontrakan 1.500.000 jatuh tempo besok pagi sebelum jam sembilan",
            editedAt = ts + 60_000
        )
        setScene {
            ChatMessageBubble(message = msg, currentActiveSender = "Suami", showHeader = true)
        }
        snap("06_reply_edited")
        val b = bubbleBounds(30)
        val quote = composeRule.onNodeWithText(msg.replyToText!!, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("kutipan 1 baris (tinggi=${quote.height}px)", quote.height <= px(24f))
        assertTrue("kutipan di dalam bubble", quote.left >= b.left - px(1f) && quote.right <= b.right + px(1f))
        // Ikon pensil "diedit" ada di footer.
        assertTrue(
            "ikon diedit ada",
            composeRule.onAllNodesWithContentDescription("diedit", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
    }

    // ── 7. Seluruh status pengiriman ───────────────────────────────────────

    @Test
    fun `simulasi status pending retrying dan gagal terkirim`() {
        setScene {
            ChatMessageBubble(
                message = ChatMessage(id = 40, sender = "Suami", messageText = "Pesan pending", timestamp = ts),
                currentActiveSender = "Suami", delivery = DeliveryStatus.PENDING
            )
            ChatMessageBubble(
                message = ChatMessage(id = 41, sender = "Suami", messageText = "Pesan retrying", timestamp = ts + 60_000),
                currentActiveSender = "Suami", delivery = DeliveryStatus.RETRYING
            )
            ChatMessageBubble(
                message = ChatMessage(id = 42, sender = "Suami", messageText = "Pesan gagal", timestamp = ts + 120_000),
                currentActiveSender = "Suami", delivery = DeliveryStatus.FAILED
            )
        }
        snap("07_delivery_states")
        assertTrue(
            composeRule.onAllNodesWithContentDescription("Menunggu pengiriman", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            composeRule.onAllNodesWithContentDescription(
                "Masih menunggu jaringan, pesan akan dikirim otomatis", useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            composeRule.onAllNodesWithContentDescription("Gagal terkirim", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
    }

    // ── 8. Lampiran dokumen A/B/C ──────────────────────────────────────────

    @Test
    fun `simulasi lampiran dokumen pdf xlsx docx dan nama panjang`() {
        val docs = listOf(
            Triple("Invoice-Listrik-Januari-2026.pdf", "Invoice-Listrik-Januari-2026.pdf", "Suami"),
            Triple("Laporan-Keuangan-Keluarga-Maret-2026-dengan-nama-sangat-panjang.xlsx", "Laporan-Keuangan-Keluarga-Maret-2026-dengan-nama-sangat-panjang.xlsx", "Istri"),
            Triple("Nota-Warung-Bu-Sri.jpg", "Nota-Warung-Bu-Sri.jpg", "Istri"),
            Triple("/storage/doc/no-name", null, "Suami")
        )
        setScene {
            docs.forEachIndexed { i, (path, name, sender) ->
                ChatMessageBubble(
                    message = ChatMessage(
                        id = 50L + i, sender = sender, messageText = "Lampiran ${'A' + i}",
                        timestamp = ts + i * 60_000, filePath = path, fileName = name
                    ),
                    currentActiveSender = "Suami",
                    showHeader = i == 0 || sender != docs[i - 1].third
                )
            }
        }
        snap("08_attachments_docs")
        assertTrue("label ekstensi XLSX tampil", composeRule.onAllNodesWithText("XLSX", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("label ekstensi JPG tampil", composeRule.onAllNodesWithText("JPG", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        docs.forEachIndexed { i, (_, name, _) ->
            val label = name ?: "Dokumen terlampir"
            val nodes = composeRule.onAllNodesWithContentDescription(label, substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertTrue("kartu lampiran ${i + 1} tampil", nodes.isNotEmpty())
            val card = nodes.first().boundsInRoot
            assertTrue("kartu lampiran ${i + 1} satu baris (tinggi=${card.height}px)", card.height <= px(38f))
            val b = bubbleBounds(50L + i)
            assertTrue("kartu lampiran ${i + 1} di dalam bubble", card.right <= b.right + px(1f))
        }
    }

    // ── 9. Foto murni masuk & sendiri ──────────────────────────────────────

    @Test
    fun `simulasi foto murni masuk dan sendiri dengan waktu overlay`() {
        seedImage("sim_nota_240", 240, 160)
        setScene {
            ChatMessageBubble(
                message = ChatMessage(id = 60, sender = "Istri", messageText = "", timestamp = ts, imagePath = "sim_nota_240"),
                currentActiveSender = "Suami", showHeader = true
            )
            ChatMessageBubble(
                message = ChatMessage(id = 61, sender = "Suami", messageText = "", timestamp = ts + 30_000, imagePath = "sim_nota_240"),
                currentActiveSender = "Suami", delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 1, read = 1, totalOthers = 1)
            )
        }
        waitForImages(2)
        snap("09_image_pure_incoming_own")
        val imgs = composeRule.onAllNodesWithContentDescription("Foto nota", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("dua foto tampil", imgs.size == 2)
        imgs.forEach {
            assertTrue("foto <= 270x320dp", it.boundsInRoot.width <= px(270.5f) && it.boundsInRoot.height <= px(320.5f))
        }
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.forLanguageTag("id-ID")).format(java.util.Date(ts))
        val timeNodes = composeRule.onAllNodesWithText(time, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(
            "waktu overlay tampil untuk foto masuk & sendiri (count=${timeNodes.size})",
            timeNodes.size == 2
        )
    }

    // ── 10. Foto KECIL + caption + badge (uji overflow) ───────────────────

    @Test
    fun `simulasi foto kecil dengan caption dan badge finansial`() {
        seedImage("sim_nota_kecil", 80, 110)
        setScene {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 62, sender = "Suami", messageText = "Nota kecil struk warung 25.000",
                    timestamp = ts, imagePath = "sim_nota_kecil",
                    isFinancial = true, detectedAmount = 25_000.0,
                    detectedCategory = "Makanan & Minuman",
                    detectedType = Constants.TransactionTypes.EXPENSE
                ),
                currentActiveSender = "Suami", delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 1, read = 1, totalOthers = 1),
                onOpenTransaction = {}
            )
        }
        waitForImages(1)
        snap("10_image_small_caption_badge")
        val b = bubbleBounds(62)
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.forLanguageTag("id-ID")).format(java.util.Date(ts))
        val caption = composeRule.onNodeWithText("Nota kecil struk warung 25.000", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val badge = composeRule.onNodeWithTag("financial_badge_62").fetchSemanticsNode().boundsInRoot
        val timeBounds = composeRule.onNodeWithText(time, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("badge harus di dalam bubble", badge.left >= b.left - px(1f) && badge.right <= b.right + px(1f))
        assertTrue("badge nominal harus terbaca, tidak tergencet (${badge.width}px)", badge.width >= px(85f))
        assertTrue("waktu harus di dalam bubble", timeBounds.right <= b.right + px(1f))
        assertTrue("caption harus di dalam bubble", caption.left >= b.left - px(1f) && caption.right <= b.right + px(1f))
    }

    // ── 11. Placeholder foto cloud ─────────────────────────────────────────

    @Test
    fun `simulasi placeholder foto belum terunduh`() {
        setScene {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 70, sender = "Istri", messageText = "",
                    timestamp = ts, imageUrl = "https://firebasestorage.example/nota.jpg"
                ),
                currentActiveSender = "Suami", showHeader = true
            )
        }
        snap("11_image_cloud_placeholder")
        assertTrue(
            composeRule.onAllNodesWithText("Foto", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
    }

    // ── 12. Foto gagal dimuat ──────────────────────────────────────────────

    @Test
    fun `simulasi foto gagal dimuat`() {
        BitmapCache.testDecoder = { _, _ -> null }
        setScene {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 71, sender = "Istri", messageText = "Nota rusak",
                    timestamp = ts, imagePath = "path/tidak-ada.jpg"
                ),
                currentActiveSender = "Suami", showHeader = true
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Gagal memuat foto", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        snap("12_image_failed")
        assertTrue(
            composeRule.onAllNodesWithText("Gagal memuat foto", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        val b = bubbleBounds(71)
        val err = composeRule.onNodeWithText("Gagal memuat foto", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("pesan gagal di dalam bubble", err.left >= b.left - px(1f) && err.right <= b.right + px(1f))
    }

    // ── 13. Foto sedang dimuat (loading placeholder) ───────────────────────

    @Test
    fun `simulasi foto sedang dimuat`() {
        val started = CountDownLatch(1)
        val gate = CountDownLatch(1)
        BitmapCache.testDecoder = { _, _ ->
            started.countDown()
            gate.await(3, TimeUnit.SECONDS)
            fakeImage(240, 160)
        }
        try {
            setScene {
                ChatMessageBubble(
                    message = ChatMessage(
                        id = 72, sender = "Istri", messageText = "",
                        timestamp = ts, imagePath = "path/lambat.jpg"
                    ),
                    currentActiveSender = "Suami", showHeader = true
                )
            }
            assertTrue("decoder mulai", started.await(3, TimeUnit.SECONDS))
            composeRule.waitForIdle()
            assertTrue(
                "caption placeholder tampil saat loading",
                composeRule.onAllNodesWithText("Foto tanpa keterangan", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            )
            snap("13_image_loading")
        } finally {
            gate.countDown()
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("Foto nota", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    // ── 14. AI memproses + laporan AI panjang ─────────────────────────────

    @Test
    fun `simulasi AI memproses dan laporan AI panjang`() {
        val report = "Ringkasan keuangan bulan ini:\n" +
            (1..10).joinToString("\n") { i ->
                "• Pos $i: pengeluaran Rp${i}50.000 untuk kebutuhan rumah tangga bulan ini"
            } +
            "\n\nSaran: sisihkan Rp500.000 untuk dana darurat dan kurangi jajan mingguan."
        setScene {
            ChatMessageBubble(
                message = ChatMessage(id = 80, sender = "Suami", messageText = "Rekap pengeluaran bulan ini", timestamp = ts),
                currentActiveSender = "Suami", isProcessing = true
            )
            ChatMessageBubble(
                message = ChatMessage(id = 81, sender = Constants.Sender.AI, messageText = report, timestamp = ts + 60_000),
                currentActiveSender = "Suami", showHeader = true
            )
        }
        snap("14_ai_processing_and_report")
        val b = bubbleBounds(81)
        val collapsedText = composeRule.onNodeWithText(report, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("laporan AI panjang dilipat 8 baris (tinggi=${collapsedText.height}px)", collapsedText.height <= px(180f))
        assertTrue(
            "tombol Selengkapnya muncul",
            composeRule.onAllNodesWithText("Selengkapnya", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        )
        composeRule.onNodeWithTag("chat_ai_toggle_81", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        snap("14b_ai_report_expanded")
        val expandedText = composeRule.onNodeWithText(report, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "laporan AI terbuka penuh setelah Selengkapnya (${collapsedText.height} -> ${expandedText.height}px)",
            expandedText.height > collapsedText.height + px(20f)
        )
        assertTrue(
            "tombol Lebih sedikit muncul",
            composeRule.onAllNodesWithText("Lebih sedikit", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue("laporan AI di dalam bubble", expandedText.left >= b.left - px(1f) && expandedText.right <= b.right + px(1f))
        assertTrue("bubble AI masih <= 280dp", b.width <= px(280.5f))
        // Indikator AI memproses ada.
        assertTrue(
            composeRule.onAllNodesWithContentDescription("AI sedang memproses…", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        val aiTime = java.text.SimpleDateFormat("HH:mm", java.util.Locale.forLanguageTag("id-ID"))
            .format(java.util.Date(ts + 60_000))
        assertTrue(
            "bubble AI juga menampilkan waktu di footer",
            composeRule.onAllNodesWithText(aiTime, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        )
    }

    // ── 15. Dark mode untuk campuran elemen ───────────────────────────────

    @Test
    fun `simulasi thread campuran mode gelap`() {
        seedImage("sim_nota_dark", 240, 160)
        setScene(dark = true) {
            DateSeparator("Hari ini")
            ChatMessageBubble(
                message = ChatMessage(
                    id = 90, sender = "Istri", messageText = "Beli bensin 20.000", timestamp = ts,
                    isFinancial = true, detectedAmount = 20_000.0,
                    detectedCategory = "Transportasi",
                    detectedType = Constants.TransactionTypes.EXPENSE, detectedBy = "HEURISTIK"
                ),
                currentActiveSender = "Suami", showHeader = true,
                onOpenTransaction = {}
            )
            ChatMessageBubble(
                message = ChatMessage(
                    id = 91, sender = "Suami", messageText = "Oke, nanti aku ganti", timestamp = ts + 60_000,
                    replyToSender = "Istri", replyToText = "Beli bensin 20.000",
                    editedAt = ts + 90_000, imagePath = "sim_nota_dark"
                ),
                currentActiveSender = "Suami", delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 1, read = 1, totalOthers = 1)
            )
        }
        waitForImages(1)
        snap("15_dark_mixed_thread")
        assertTrue(
            "mode gelap merender bubble",
            composeRule.onAllNodesWithTag("chat_bubble_90").fetchSemanticsNodes().isNotEmpty()
        )
    }

    // ── 16. Layar sempit 320dp, font 1,5x ─────────────────────────────────

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `simulasi layar sempit 320dp font 1 5x`() {
        setScene(fontScale = 1.5f) {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 100, sender = "Suami", messageText = "Bayar listrik 125.000", timestamp = ts,
                    isFinancial = true, detectedAmount = 125_000.0,
                    detectedCategory = "Tagihan & Utilitas",
                    detectedType = Constants.TransactionTypes.EXPENSE, detectedBy = "AI",
                    editedAt = ts + 30_000
                ),
                currentActiveSender = "Suami", delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 3, read = 2, totalOthers = 3),
                onOpenTransaction = {}
            )
            ChatMessageBubble(
                message = ChatMessage(
                    id = 101, sender = "Istri",
                    messageText = "Nota bulan ini sudah kuterima, besok kita cek bersama",
                    timestamp = ts + 60_000,
                    filePath = "/storage/Nota-Bulanan-Januari-2026.pdf",
                    fileName = "Nota-Bulanan-Januari-2026.pdf"
                ),
                currentActiveSender = "Suami", showHeader = true
            )
        }
        snap("16_narrow_320_font15")
        val rootWidth = composeRule.onRoot().fetchSemanticsNode().boundsInRoot.width
        listOf(100L, 101L).forEach { id ->
            val b = bubbleBounds(id)
            assertTrue("bubble $id muat di layar sempit (${b.width} <= $rootWidth)", b.width <= rootWidth - px(16f) + 1f)
        }
        val badge = composeRule.onNodeWithTag("financial_badge_100").fetchSemanticsNode().boundsInRoot
        val b100 = bubbleBounds(100)
        assertTrue("badge muat di bubble 320dp", badge.right <= b100.right + px(1f))
        assertTrue("badge terbaca di 320dp font 1,5x (${badge.width}px)", badge.width >= px(90f))
        assertNodeInsideBubble(101, "nama lampiran", "Nota-Bulanan-Januari-2026.pdf")
    }

    // ── 17. Tablet lebar ──────────────────────────────────────────────────

    @Test
    @Config(qualifiers = "w840dp-h1180dp")
    fun `simulasi tablet lebar bubble tidak melar`() {
        setScene {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 110, sender = "Suami", messageText = "Pesan di tablet", timestamp = ts,
                    isFinancial = true, detectedAmount = 1_250_000.0,
                    detectedCategory = "Hiburan & Belanja",
                    detectedType = Constants.TransactionTypes.EXPENSE, detectedBy = "AI"
                ),
                currentActiveSender = "Suami", delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 1, read = 1, totalOthers = 1),
                onOpenTransaction = {}
            )
        }
        snap("17_tablet_wide")
        val b = bubbleBounds(110)
        assertTrue("bubble tablet tetap <= 280dp (width=${b.width}px)", b.width <= px(280.5f))
        assertNodeInsideBubble(110, "nominal tablet", "Rp1,3jt")
    }

    // ── 18. Font 2x di layar 320dp (batas ekstrem) ────────────────────────

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun `simulasi font 2x di layar 320dp`() {
        setScene(fontScale = 2f) {
            ChatMessageBubble(
                message = ChatMessage(
                    id = 120, sender = "Suami", messageText = "Bayar listrik 125.000", timestamp = ts,
                    isFinancial = true, detectedAmount = 125_000.0,
                    detectedCategory = "Tagihan & Utilitas",
                    detectedType = Constants.TransactionTypes.EXPENSE, detectedBy = "AI",
                    editedAt = ts + 30_000
                ),
                currentActiveSender = "Suami", delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 6, read = 3, totalOthers = 6),
                onOpenTransaction = {}
            )
            ChatMessageBubble(
                message = ChatMessage(
                    id = 121, sender = "Istri",
                    messageText = "Nota sudah kuterima", timestamp = ts + 40_000,
                    replyToSender = "Suami", replyToText = "Bayar listrik 125.000",
                    filePath = "/storage/Nota-Listrik.pdf", fileName = "Nota-Listrik.pdf"
                ),
                currentActiveSender = "Suami", showHeader = true
            )
        }
        snap("18_narrow_320_font20")
        val rootWidth = composeRule.onRoot().fetchSemanticsNode().boundsInRoot.width
        listOf(120L, 121L).forEach { id ->
            val b = bubbleBounds(id)
            assertTrue("bubble $id muat di 320dp font 2x", b.width <= rootWidth - px(16f) + 1f)
        }
        val b120 = bubbleBounds(120)
        val badge = composeRule.onNodeWithTag("financial_badge_120").fetchSemanticsNode().boundsInRoot
        assertTrue("badge muat di bubble font 2x", badge.left >= b120.left - px(1f) && badge.right <= b120.right + px(1f))
        assertTrue("badge terbaca di font 2x (${badge.width}px)", badge.width >= px(80f))
        assertNodeInsideBubble(121, "nama lampiran font 2x", "Nota-Listrik.pdf")
    }

    // ── 19. Tata letak RTL ────────────────────────────────────────────────

    @Test
    fun `simulasi tata letak RTL`() {
        setScene(rtl = true) {
            DateSeparator("Hari ini")
            ChatMessageBubble(
                message = ChatMessage(
                    id = 130, sender = "Istri", messageText = "Beli bensin 20.000", timestamp = ts,
                    isFinancial = true, detectedAmount = 20_000.0,
                    detectedCategory = "Transportasi",
                    detectedType = Constants.TransactionTypes.EXPENSE, detectedBy = "HEURISTIK"
                ),
                currentActiveSender = "Suami", showHeader = true,
                onOpenTransaction = {}
            )
            ChatMessageBubble(
                message = ChatMessage(
                    id = 131, sender = "Suami", messageText = "Oke, nanti aku ganti", timestamp = ts + 60_000,
                    replyToSender = "Istri", replyToText = "Beli bensin 20.000",
                    editedAt = ts + 90_000
                ),
                currentActiveSender = "Suami", delivery = DeliveryStatus.SYNCED,
                receiptStats = ReceiptStats(delivered = 1, read = 1, totalOthers = 1)
            )
        }
        snap("19_rtl_layout")
        listOf(130L, 131L).forEach { id ->
            val b = bubbleBounds(id)
            assertTrue("bubble $id tetap <= 280dp di RTL", b.width <= px(280.5f))
        }
        val b130 = bubbleBounds(130)
        val badge = composeRule.onNodeWithTag("financial_badge_130").fetchSemanticsNode().boundsInRoot
        assertTrue("badge di dalam bubble RTL", badge.left >= b130.left - px(1f) && badge.right <= b130.right + px(1f))
    }
}
