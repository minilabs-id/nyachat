package com.startupmini.nyachat.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.firebase.auth.FirebaseAuth
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.remote.E2eeSyncManager
import com.startupmini.nyachat.data.remote.FirestoreSyncManager
import com.startupmini.nyachat.data.remote.MembershipManager
import com.startupmini.nyachat.data.remote.ReceiptInfo
import com.startupmini.nyachat.data.remote.SyncStatus
import com.startupmini.nyachat.data.remote.receiptStats
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.local.ChatMessage
import com.startupmini.nyachat.data.remote.ImageFileUtil
import com.startupmini.nyachat.ui.AppSnackbar
import com.startupmini.nyachat.ui.theme.LocalSemanticColors
import com.startupmini.nyachat.ui.theme.Motion
import com.startupmini.nyachat.ui.util.dayLabel
import com.startupmini.nyachat.ui.util.isSameDay
import java.io.File
import kotlinx.coroutines.launch

/** Baris chat: pemisah tanggal atau pesan (dengan flag header grup pengirim). */
private sealed interface ChatRow {
    data class Header(val label: String, val key: String) : ChatRow
    data class MessageRow(val message: ChatMessage, val showSenderHeader: Boolean) : ChatRow
}

/**
 * Kekakuan spring FAB jump-to-bottom & geser chips (r1.2.0) — dipakai bersama
 * supaya kemunculan FAB dan pergeseran chips selalu sinkron. Awalnya 600f
 * (≈ settle ±1 detik), diturunkan ke 1600f (≈ ±600ms) oleh audit motion
 * 2026-08-12: tetap soft (Motion.elastic — damping 0.88, tanpa overshoot
 * berlebihan) tapi lebih responsif — fade-in 300ms kini berakhir hampir
 * bersamaan dengan slide.
 */
private const val FAB_SPRING_STIFFNESS = 1600f

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    activeSender: String,
    isAiThinking: Boolean,
    quickSuggestions: List<String>,
    onSendMessage: (String, String?, String?, String?, String?, String?) -> Unit,
    onEditMessage: (Long, String) -> Unit,
    onAskAiClicked: (String) -> Unit,
    onDeleteMessage: (Long) -> Unit,
    onOpenTransaction: (ChatMessage) -> Unit = {},
    // M9: PIN workspace aktif — lampiran (foto nota/dokumen) disimpan di folder
    // khusus per-workspace supaya ganti workspace tidak merusak foto workspace lama.
    workspacePin: String? = null,
    // BUG-2: draf chat DI-HOIST ke MainActivity (`rememberSaveable`) — AnimatedContent
    // menghancurkan state ChatScreen saat pindah tab, sehingga rememberSaveable lokal
    // di sini tidak cukup. Nilai + callback datang dari pemilik state.
    draftText: String = "",
    onDraftChange: (String) -> Unit = {},
    // BUG-08: reset draf saat dialog transaksi manual (dari tab Chat) ditutup —
    // diproses MainActivity (pemilik state), tidak lagi di sini.
    resetChatInputTrigger: Int = 0,
    // r1.2.3 (P1): map nama-tampilan → path foto avatar (untuk header bubble
    // pesan masuk). Dibangun MainActivity dari daftar member + foto diri sendiri.
    senderAvatarPaths: Map<String, String> = emptyMap(),
    // Audit UX H2: callback "Kirim ulang". Tidak ada callback resend eksplisit
    // dari pemilik state; default-nya memakai mekanisme sinkronisasi terdekat
    // (FirestoreSyncManager.syncMessage — queue-aware dengan retry offline).
    // Ditaruh PALING AKHIR + default agar pemanggil/test lama tetap kompilasi.
    onRetrySend: ((ChatMessage) -> Unit)? = null,
    // r1.9 (UX): onboarding di empty state, hapus pesan dengan opsi transaksi,
    // dan jumlah transaksi terkait untuk dialog konfirmasi yang spesifik.
    onOpenSettings: (() -> Unit)? = null,
    onDeleteMessageWithOptions: ((Long, Boolean) -> Unit)? = null,
    linkedTransactionCount: (ChatMessage) -> Int = { 0 }
) {
    // isDark dari token semantik (single source of truth) — pola luminance()
    // yang rapuh sudah ditinggalkan (audit konsistensi 2026-08-11).
    val isDark = LocalSemanticColors.current.isDark
    var pendingDelete by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingImagePath by remember { mutableStateOf<String?>(null) }
    var pendingFilePath by remember { mutableStateOf<String?>(null) }
    var pendingFileName by remember { mutableStateOf<String?>(null) }
    // Audit response (2026-08-12): umpan balik saat menyimpan lampiran (foto/PDF) —
    // sebelumnya proses berjalan senyap; sekarang baris info menampilkan
    // "Menyimpan lampiran…" sampai file selesai disalin.
    var isSavingAttachment by remember { mutableStateOf(false) }
    var replyTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var cameraTempUri by remember { mutableStateOf<Uri?>(null) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    // Viewer foto full-screen (audit gestur 2026-08-13): sentuh sekali pada
    // bubble GAMBAR membuka foto diperbesar — bukan menu (menu = tahan lama).
    var viewerMessage by remember { mutableStateOf<ChatMessage?>(null) }
    // r1.7.1: dialog "Info Pesan" — daftar anggota yang menerima/membaca.
    var infoMessage by remember { mutableStateOf<ChatMessage?>(null) }
    // R2-B7: id pesan yang sedang dicoba kirim ulang → indikator RETRYING.
    var retryingIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    // B6: guard sekali-ketuk untuk konfirmasi hapus/edit pesan.
    var messageActionInFlight by remember { mutableStateOf(false) }
    // r1.9: pencarian pesan + windowing daftar (muat bertahap) untuk chat panjang.
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var visibleRowLimit by rememberSaveable { mutableIntStateOf(80) }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var lastKnownCount by remember { mutableIntStateOf(-1) }
    // Indeks tempat auto-scroll terakhir berhenti. Dipakai untuk tahu apakah user
    // masih "menempel" di dasar (lastVisible == lastAnchorIndex) — kalau iya,
    // konten baru tetap diikuti ke bawah, meski posisi sudah tidak "dekat dasar"
    // karena sync menyisipkan pesan bertahap (lihat LaunchedEffect rows.size).
    var lastAnchorIndex by remember { mutableIntStateOf(-1) }

    val inputFocusRequester = remember { FocusRequester() }
    val context = LocalContext.current

    // R2-H5: SATU kanal umpan balik global (AppSnackbar) — SnackbarHost lokal
    // dihapus; MainActivity memasang host-nya.
    val attachmentSaveFailedLabel = stringResource(R.string.ux_attachment_save_failed)
    val copiedLabel = stringResource(R.string.ux_copied)
    val resendPendingLabel = stringResource(R.string.ux_resend_pending)
    val resendSuccessLabel = stringResource(R.string.ux_resend_success)
    val showSnack: (String) -> Unit = { message -> AppSnackbar.show(message) }
    // Audit UX H2: sinkronisasi gagal dipakai untuk menandai pesan FAILED.
    val syncStatus by FirestoreSyncManager.syncStatus.collectAsState()

    // BUG-08: reset draf tetap diproses di sini (nulis ke state hoisted) —
    // karakter sisa (mis. titik ribuan dari kolom nominal) tidak menempel.
    LaunchedEffect(resetChatInputTrigger) {
        if (resetChatInputTrigger > 0) onDraftChange("")
    }
    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = cameraTempUri
        cameraTempUri = null
        if (success && uri != null) {
            coroutineScope.launch {
                // try/finally: kalau simpan melempar (IO/disk penuh), indikator
                // "Menyimpan…" tidak boleh macet selamanya (reviewer response audit).
                try {
                    isSavingAttachment = true
                    val savedPath = ImageFileUtil.saveImageFromUri(context, uri, workspacePin)
                    if (savedPath != null) {
                        pendingImagePath = savedPath
                    } else {
                        // Audit UX H2: simpan gagal (disk penuh / IO error) → snackbar.
                        showSnack(attachmentSaveFailedLabel)
                    }
                } finally {
                    isSavingAttachment = false
                }
            }
        }
    }
    val pickGalleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    isSavingAttachment = true
                    val savedPath = ImageFileUtil.saveImageFromUri(context, uri, workspacePin)
                    if (savedPath != null) {
                        pendingImagePath = savedPath
                    } else {
                        // Audit UX H2: simpan gagal (disk penuh / IO error) → snackbar.
                        showSnack(attachmentSaveFailedLabel)
                    }
                } finally {
                    isSavingAttachment = false
                }
            }
        }
    }
    val pickPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    isSavingAttachment = true
                    val saved = ImageFileUtil.saveFileFromUri(context, uri, workspacePin)
                    if (saved != null) {
                        pendingFilePath = saved.path
                        pendingFileName = saved.name
                    } else {
                        // Audit UX H2: simpan PDF gagal → snackbar (jangan senyap).
                        showSnack(attachmentSaveFailedLabel)
                    }
                } finally {
                    isSavingAttachment = false
                }
            }
        }
    }

    val todayLabel = stringResource(R.string.today_label)
    val yesterdayLabel = stringResource(R.string.yesterday_label)
    val normalizedSearch = searchQuery.trim().lowercase()
    val searchMatchedMessages = remember(messages, normalizedSearch) {
        if (normalizedSearch.isEmpty()) messages else messages.filter { msg ->
            msg.messageText.lowercase().contains(normalizedSearch) ||
                msg.sender.lowercase().contains(normalizedSearch) ||
                (msg.detectedCategory?.lowercase()?.contains(normalizedSearch) == true) ||
                (msg.detectedAmount != null &&
                    msg.detectedAmount.toString().contains(normalizedSearch))
        }
    }
    val rows = remember(searchMatchedMessages, todayLabel, yesterdayLabel) {
        buildChatRows(searchMatchedMessages, todayLabel, yesterdayLabel)
    }
    val displayedRows = remember(rows, visibleRowLimit) {
        if (rows.size > visibleRowLimit) rows.takeLast(visibleRowLimit) else rows
    }

    // r1.4.0 (indikator AI memproses): bubble pesan TERAKHIR milik user yang
    // sedang diproses AI. Pesan anggota lain yang tiba belakangan TIDAK
    // diindikasi (aman lintas perangkat). null saat tidak ada proses berjalan
    // → tidak ada titik di bubble mana pun.
    val processingMessageId = if (isAiThinking) {
        messages.lastOrNull { it.sender == activeSender }?.id
    } else null

    // r1.7.1 (tanda terima/baca): marker `receipts/{cloudId}` per pesan
    // terenkripsi → titik abu (diterima) / hijau (dibaca) / pelangi (semua
    // baca). Pengganti centang ✓/✓✓ (r1.7.0) yang hanya tahu "semua menerima".
    val receipts by FirestoreSyncManager.receipts.collectAsState()
    // UID akun sendiri + himpunan anggota lain → titik menghitung anggota lain
    // (device pengirim di-exclude), konsisten dengan model delivery/read.
    // Jangan di-remember tanpa key: setelah login/akun berganti, nilai null
    // yang tersimpan akan membuat titik baca menghitung UID sendiri sebagai
    // "anggota lain" (status baca tidak pernah lengkap).
    val myUid = runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()
    val members by MembershipManager.members.collectAsState()
    val otherUids = remember(members, myUid) {
        members.filter { it.uid.isNotBlank() && it.uid != myUid }.map { it.uid }.toSet()
    }
    // Label tampilan (nama/alias) per UID → dialog "Info Pesan".
    val memberLabels = remember(members) {
        members.associate { it.uid to (it.label.ifBlank { it.name }.ifBlank { it.uid }) }
    }

    // r1.7.1 (anti-degradasi #2): workspace terenkripsi tapi kunci belum siap →
    // banner kecil di atas input menjelaskan mengapa pesan baru tertunda.
    val e2eeStatus by E2eeSyncManager.status.collectAsState()

    // Tombol "lompat ke pesan terbaru" muncul saat user tidak di dasar obrolan.
    val shouldShowJumpButton by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible < info.totalItemsCount - 4
        }
    }

    // Audit UX M3: "di bawah" sekarang berarti item TERAKHIR benar-benar terlihat
    // DAN menempel di tepi bawah viewport — bukan lagi "dalam 4 item terakhir"
    // (threshold lama menarik user yang sedang membaca pesan di atasnya).
    fun lastVisibleFlushWithBottom(): Boolean {
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return false
        return last.offset + last.size >= info.viewportEndOffset - 8
    }

    fun isTrulyAtBottom(): Boolean {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return true
        val last = info.visibleItemsInfo.lastOrNull() ?: return false
        return last.index == info.totalItemsCount - 1 && lastVisibleFlushWithBottom()
    }

    /** Ikuti pesan baru hanya bila user masih menempel di dasar (atau di posisi
     *  anchor terakhir yang ditinggalkan saat sync bertahap menyisipkan pesan). */
    fun shouldFollowLatest(): Boolean {
        val info = listState.layoutInfo
        if (info.totalItemsCount == 0) return true
        val last = info.visibleItemsInfo.lastOrNull() ?: return false
        if (!lastVisibleFlushWithBottom()) return false
        return last.index == info.totalItemsCount - 1 ||
            (lastAnchorIndex >= 0 && last.index == lastAnchorIndex)
    }

    // Auto-scroll: halus kalau sudah di bawah & ada konten baru; instan saat pertama
    // dibuka; TIDAK menarik user yang sedang membaca riwayat di atas.
    //
    // Race sync bertahap (r1.7.1): saat app dibuka, Room memancarkan pesan
    // bertahap dari sync Firestore (0 → N1 → N2 → ...). Batch pertama di-anchor
    // ke dasar (index N1-1), tapi begitu batch N2>N1 tiba posisi itu "jauh dari
    // dasar" → gate nearBottom lama menolak follow → chat berhenti di area atas.
    // Solusi: selama user belum sengaja scroll menjauh dari posisi yang kita
    // tinggalkan (lastVisible == lastAnchorIndex), terus ikuti ke pesan terbaru.
    LaunchedEffect(normalizedSearch) {
        if (normalizedSearch.isNotEmpty() && displayedRows.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(displayedRows.size, isAiThinking, normalizedSearch) {
        if (normalizedSearch.isNotEmpty()) return@LaunchedEffect
        if (displayedRows.isNotEmpty()) {
            val firstOpen = lastKnownCount == -1
            // Audit UX M3: atBottom kini mensyaratkan item terakhir benar-benar
            // terlihat di tepi bawah; anchor lama hanya diikuti bila masih flush.
            if (firstOpen || shouldFollowLatest()) {
                if (firstOpen) {
                    listState.scrollToItem(displayedRows.size - 1)
                } else {
                    listState.animateScrollToItem(displayedRows.size - 1)
                }
                lastAnchorIndex = displayedRows.size - 1
            }
            lastKnownCount = displayedRows.size
        }
    }

    // r1.7.1 (umpan balik tester): buka app → chat harus mendarat di pesan
    // TERBARU, bukan di posisi terakhir. Komposisi ChatScreen TIDAK dibongkar
    // saat app ke background (lastKnownCount & scroll state diingat), jadi tanpa
    // ini posisi menempel di tempat lama. Tidak menarik user yang sedang membaca
    // riwayat: re-anchor hanya bila masih "menempel" di dasar / di posisi yang
    // kita tinggalkan — kalau user sengaja scroll ke atas, posisi dihormati
    // (juga membuat kembali dari picker foto/PDF tidak melompat).
    // r1.7.1 (mark-as-read): hanya tandai pesan DIBACA saat layar chat benar
    // aktif (resumed) — app di background / tab lain tidak boleh menandai baca.
    var isChatResumed by remember { mutableStateOf(false) }
    // r1.7.1 (tanda terima/baca): cloudId yang SUDAH mencapai titik pelangi
    // (semua anggota lain baca) — diingat sesi ini karena server menghapus
    // marker begitu semua baca; tanpa ini titik pelangi "turun" jadi abu lagi.
    var rainbowIdsState by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Audit UX M2: key rows.size — effect lama meng-capture `rows` dari
    // komposisi pertama, sehingga pesan yang tiba saat app di background tidak
    // pernah di-scroll ke bawah saat resume.
    LifecycleResumeEffect(displayedRows.size) {
        isChatResumed = true
        coroutineScope.launch {
            // B10: delay(120) "magic number" dihapus — re-anchor langsung saat
            // resume, tanpa menunggu frame yang tidak deterministik.
            if (normalizedSearch.isEmpty() && displayedRows.isNotEmpty() && shouldFollowLatest()) {
                listState.scrollToItem(displayedRows.size - 1)
                lastAnchorIndex = displayedRows.size - 1
            }
        }
        onPauseOrDispose { isChatResumed = false }
    }

    // Re-anchor saat keyboard (IME) muncul: viewport menyusut sehingga pesan yang
    // tadinya menempel di dasar ikut "naik". Kalau user memang sedang di dekat dasar,
    // kembalikan posisi ke pesan terbaru supaya tetap terlihat tepat di atas input.
    val imeVisible = WindowInsets.isImeVisible
    // Audit UX M2: rows.size ikut jadi key — keyboard muncul bersamaan dengan
    // pesan baru tidak lagi memakai snapshot `rows` yang sudah basi.
    LaunchedEffect(imeVisible, displayedRows.size) {
        if (imeVisible && normalizedSearch.isEmpty() && displayedRows.isNotEmpty() && shouldFollowLatest()) {
            listState.scrollToItem(displayedRows.size - 1)
        }
    }

    val sendMessage = {
        val text = draftText.trim()
        val image = pendingImagePath
        val file = pendingFilePath
        val fileName = pendingFileName
        if (text.isNotBlank() || image != null || file != null) {
            onSendMessage(
                text, image, file, fileName,
                replyTarget?.sender, replyTarget?.messageText
            )
            onDraftChange("")
            pendingImagePath = null
            pendingFilePath = null
            pendingFileName = null
            replyTarget = null
        }
    }

    // Audit UX H2: tidak ada callback resend khusus dari pemilik state →
    // jalur terdekat adalah FirestoreSyncManager.syncMessage (queue-aware,
    // otomatis di-retry saat online). Bisa dioverride via onRetrySend.
    val retrySend: (ChatMessage) -> Unit = { target ->
        // B6: guard anti double-submit (tanpa labeled return — lambda val tidak
        // punya implicit label yang bisa dipakai return@).
        if (target.id !in retryingIds) {
            // R2-B7: info "menunggu" ditampilkan SEGERA, indikator RETRYING.
            retryingIds = retryingIds + target.id
            showSnack(resendPendingLabel)
            coroutineScope.launch {
                val override = onRetrySend
                if (override != null) {
                    val ok = runCatching { override(target) }.isSuccess
                    if (ok) showSnack(resendSuccessLabel) else showSnack(resendPendingLabel)
                } else {
                    // syncMessage() suspend Unit & menelan error — sukses hanya
                    // dibuktikan receipt server, bukan return value ini.
                    FirestoreSyncManager.syncMessage(target)
                    showSnack(resendPendingLabel)
                }
                retryingIds = retryingIds - target.id
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Tekstur grid halus di area chat (2026-08-11) — pola kotak-kotak
            // sangat tipis & alpha rendah supaya background hampir terlihat
            // polos tapi ada depth; tetap di belakang semua elemen chat.
            // Audit warna (2026-08-11): dark memakai surfaceVariant (hue
            // menyatu dengan palet gelap kehijauan, bukan putih murni yang
            // tadinya nyaris seterang surface saat di-blend).
            .chatGridBackground(
                if (isDark) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.06f)
                } else {
                    Color.Black.copy(alpha = 0.04f)
                }
            )
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // TELEGRAM-STYLE (2026-08-12): daftar pesan mengisi SELURUH Box
            // (fillMaxSize) — batas scroll TURUN ke kolom input, bukan lagi di atas
            // chips. Chips saran & FAB jump-to-bottom melayang sebagai OVERLAY di
            // dasar Box, DI ATAS pesan yang lewat di belakangnya (chips & FAB dibuat
            // memudar — CHIP_FILL_ALPHA — supaya pesan tetap samar terbaca).
            //
            // contentPadding bottom DINAMIS: CHIP_ROW_HEIGHT + 8dp saat draf kosong
            // (pesan terakhir berhenti tepat di atas zona chips/FAB → selalu terbaca
            // penuh, dan FAB tak pernah menutupi bubble terakhir), 16dp saat mengetik
            // (chips tersembunyi → pesan terakhir rapat ke input, tanpa gap kosong).
            // ANIMASI (reviewer 2026-08-12): padding di-animasi supaya peralihan
            // 64↔16dp saat mulai/berhenti mengetik tidak "lompat" — sinkron dengan
            // naik/turunnya chips & keyboard (motion language: soft, tidak snap).
            // r1.9 (UX P0): bar pencarian pesan — tampil di atas daftar saat aktif.
            if (searchOpen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_search_field"),
                        placeholder = {
                            Text(
                                stringResource(R.string.chat_search_placeholder),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        } else null,
                        singleLine = true,
                        shape = RoundedCornerShape(Constants.Ui.CORNER_M.dp),
                        textStyle = MaterialTheme.typography.bodyMedium
                    )
                    IconButton(onClick = {
                        searchOpen = false
                        searchQuery = ""
                    }) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.chat_search_close)
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val listBottomPadding by animateDpAsState(
                    targetValue = if (draftText.isBlank()) CHIP_ROW_HEIGHT + 8.dp else 16.dp,
                    animationSpec = Motion.base(),
                    label = "listBottomPadding"
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 12.dp, end = 12.dp, top = 12.dp, bottom = listBottomPadding
                    )
                ) {
                if (messages.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
                        ) {
                            if (isAiThinking) {
                                // Audit UX M4: riwayat kosong + AI memproses →
                                // jangan biarkan background kosong tanpa umpan balik.
                                CircularProgressIndicator(
                                    modifier = Modifier.size(40.dp),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    stringResource(R.string.ux_ai_thinking_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.ChatBubbleOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(64.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    stringResource(R.string.chat_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    stringResource(R.string.chat_empty_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                // r1.9 (UX P0): checklist onboarding + contoh cepat.
                                Surface(
                                    shape = RoundedCornerShape(Constants.Ui.CORNER_L.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 20.dp)
                                        .testTag("chat_onboarding_card")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            stringResource(R.string.chat_onboarding_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        listOf(
                                            R.string.chat_onboarding_step_invite,
                                            R.string.chat_onboarding_step_backup,
                                            R.string.chat_onboarding_step_ai
                                        ).forEach { stepRes ->
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    stringResource(stepRes),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        if (onOpenSettings != null) {
                                            Surface(
                                                onClick = onOpenSettings,
                                                shape = RoundedCornerShape(Constants.Ui.CORNER_M.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer
                                            ) {
                                                Text(
                                                    stringResource(R.string.chat_onboarding_open_settings),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            stringResource(R.string.chat_onboarding_try),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(
                                                R.string.chat_onboarding_example_expense,
                                                R.string.chat_onboarding_example_income
                                            ).forEach { sampleRes ->
                                                val sample = stringResource(sampleRes)
                                                Surface(
                                                    onClick = {
                                                        onDraftChange(sample)
                                                        inputFocusRequester.requestFocus()
                                                    },
                                                    shape = RoundedCornerShape(20.dp),
                                                    color = MaterialTheme.colorScheme.surfaceVariant
                                                ) {
                                                    Text(
                                                        sample,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (normalizedSearch.isNotEmpty() && displayedRows.isEmpty()) {
                    item(key = "chat_search_empty") {
                        Text(
                            stringResource(R.string.chat_search_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 48.dp)
                        )
                    }
                }

                if (rows.size > visibleRowLimit) {
                    item(key = "load_older") {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            TextButton(onClick = { visibleRowLimit += 80 }) {
                                Text(stringResource(R.string.chat_load_older))
                            }
                        }
                    }
                }

                items(displayedRows, key = { row ->
                    when (row) {
                        is ChatRow.Header -> row.key
                        is ChatRow.MessageRow -> "msg_${row.message.id}"
                    }
                }) { row ->
                    when (row) {
                        is ChatRow.Header -> DateSeparator(label = row.label)

                        is ChatRow.MessageRow -> {
                            var menuOpen by remember { mutableStateOf(false) }
                            val clipboard = LocalClipboardManager.current
                            val msg = row.message
                            // r1.7.1: status titik baca/diterima per bubble milik user
                            // (pengganti centang ✓/✓✓ r1.7.0).
                            // Audit UX H1 (status honesty): FinanceRepository menulis
                            // delivery=SYNCED + cloudId SEBELUM sinkronisasi berhasil.
                            // Karena repository tidak bisa diubah di sini, selama
                            // belum ada deliveredBy/readBy dari server pesan TIDAK
                            // boleh tampil sebagai "diterima 0 dari N" — pakai jam
                            // PENDING sampai receipt nyata tersedia.
                            val receipt = msg.cloudId?.let { receipts[it] }
                            val hasServerReceipt = receipt != null &&
                                (receipt.deliveredBy.isNotEmpty() || receipt.readBy.isNotEmpty())
                            // Semua anggota lain sudah baca → titik pelangi. Server
                            // menghapus marker begitu itu terjadi (cleanupReceipt),
                            // jadi status pelangi diINGAT sesi ini supaya tidak
                            // "turun" lagi jadi titik abu setelah marker hilang.
                            val rainbowIds = rainbowIdsState
                            val isRainbow = msg.cloudId != null && msg.cloudId in rainbowIds
                            // Audit UX H2: ChatMessage tidak punya flag failed → turunan
                            // dari status sinkronisasi global saat belum ada receipt.
                            val isSyncFailed = syncStatus == SyncStatus.ERROR
                            val delivery = when {
                                msg.sender != activeSender -> null
                                // R2-B7: sedang kirim ulang → indikator RETRYING.
                                msg.id in retryingIds -> DeliveryStatus.RETRYING
                                msg.cloudId.isNullOrBlank() -> DeliveryStatus.PENDING
                                // Audit UX H2: syncStatus ERROR → FAILED + "Kirim ulang".
                                isSyncFailed && !hasServerReceipt && !isRainbow -> DeliveryStatus.FAILED
                                !hasServerReceipt && !isRainbow -> DeliveryStatus.PENDING
                                else -> DeliveryStatus.SYNCED
                            }
                            val dotsStats = if (delivery == DeliveryStatus.SYNCED && msg.cloudId != null) {
                                val stats = receiptStats(receipt, otherUids)
                                if (stats.allRead || isRainbow) stats.copy(allRead = true) else stats
                            } else null
                            // r1.7.1: tandai pesan anggota lain DIBACA begitu bubble
                            // tampil di layar (chat resumed). Sekali per komposisi;
                            // arrayUnion idempoten → aman meski di-recompose.
                            LaunchedEffect(msg.cloudId, isChatResumed) {
                                val cid = msg.cloudId
                                if (isChatResumed && !cid.isNullOrBlank() &&
                                    msg.sender != Constants.Sender.AI &&
                                    msg.senderUid != null && msg.senderUid != myUid
                                ) {
                                    FirestoreSyncManager.markRead(cid)
                                }
                            }
                            // r1.7.1: ingat status pelangi sebelum marker dihapus
                            // server (cleanupReceipt) — sekali pelangi, tetap pelangi.
                            LaunchedEffect(msg.cloudId, dotsStats?.allRead) {
                                val cid = msg.cloudId
                                if (dotsStats?.allRead == true && cid != null) {
                                    if (cid !in rainbowIdsState) {
                                        rainbowIdsState = rainbowIdsState + cid
                                    }
                                }
                            }
                            // Grouping pengirim sama (item 6): jarak rapat antar
                            // pesan berurutan dari pengirim yang sama; jarak penuh
                            // hanya di awal grup (header pengirim baru).
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = if (row.showSenderHeader) 10.dp else 2.dp)
                            ) {
                                ChatMessageBubble(
                                    message = msg,
                                    currentActiveSender = activeSender,
                                    showHeader = row.showSenderHeader,
                                    onLongPress = { menuOpen = true },
                                    // Sentuh sekali pada bubble GAMBAR → buka viewer
                                    // full-screen; bubble teks tidak punya aksi tap
                                    // (menu hanya via tahan lama).
                                    onOpenImage = if (msg.imagePath != null) {
                                        { viewerMessage = msg }
                                    } else null,
                                    onReply = { replyTarget = msg },
                                    onOpenFile = { openAttachedFile(context, msg) },
                                    onOpenTransaction = { onOpenTransaction(msg) },
                                    senderAvatarPath = senderAvatarPaths[msg.sender],
                                    isProcessing = processingMessageId == msg.id,
                                    delivery = delivery,
                                    receiptStats = dotsStats,
                                    modifier = Modifier.animateItem()
                                )
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.chat_reply)) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null) },
                                        onClick = {
                                            replyTarget = msg
                                            menuOpen = false
                                        }
                                    )
                                    if (msg.sender == activeSender && msg.sender != Constants.Sender.AI) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.chat_edit)) },
                                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                            onClick = {
                                                editingMessage = msg
                                                menuOpen = false
                                            }
                                        )
                                        // Audit UX H2: ajakan kirim ulang untuk pesan
                                        // milik sendiri yang belum terkonfirmasi server.
                                        // Review: syncMessage() no-op bila cloudId kosong
                                        // (pesan legacy/restore) — jangan tawarkan aksi yang
                                        // tidak melakukan apa pun.
                                        if ((delivery == DeliveryStatus.FAILED ||
                                                delivery == DeliveryStatus.PENDING) &&
                                            !msg.cloudId.isNullOrBlank()
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.ux_retry_send)) },
                                                leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                                onClick = {
                                                    retrySend(msg)
                                                    menuOpen = false
                                                }
                                            )
                                        }
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.chat_copy)) },
                                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                        onClick = {
                                            clipboard.setText(AnnotatedString(msg.messageText))
                                            // Audit UX M5: konfirmasi ringan "Disalin".
                                            showSnack(copiedLabel)
                                            menuOpen = false
                                        }
                                    )
                                    if (receipt != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.chat_message_info)) },
                                            leadingIcon = { Icon(Icons.Rounded.Info, contentDescription = null) },
                                            onClick = {
                                                infoMessage = msg
                                                menuOpen = false
                                            }
                                        )
                                    }
                                    if (msg.sender == activeSender || msg.sender == Constants.Sender.AI) {
                                        // Konsisten dengan izin edit: hanya pesan milik sendiri
                                        // (dan bubble AI bersama) yang boleh dihapus — pesan
                                        // anggota lain tidak bisa dihapus dari perangkat ini.
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.chat_delete)) },
                                            leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                            onClick = {
                                                pendingDelete = msg
                                                menuOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                }

                // Chips saran cepat — kini OVERLAY di dasar Box (align
                // BottomCenter), MELAYANG DI ATAS daftar pesan (Telegram-style):
                // pesan scroll penuh di belakangnya dan tetap samar terbaca karena
                // chips memudar (CHIP_FILL_ALPHA). BUG-05 (r1.2.0): AnimatedVisibility
                // dari compose-bom 2026.06 meng-komposisi content tapi TIDAK
                // me-layout-nya — dipakai if biasa.
                //
                // ANIMASI GESER (r1.2.0): FAB jump-to-bottom di ujung KIRI baris
                // chips. Saat FAB muncul, chips bergeser ELASTIS ke kanan
                // (startPadding 0 → 64dp) dengan spring — bukan lompat instan —
                // sehingga FAB dan chips saling memberi ruang tanpa menimpa.
                val chipShift by animateDpAsState(
                    targetValue = if (shouldShowJumpButton) 64.dp else 0.dp,
                                    // r1.2.0 (masukan user): geser chips LEBIH LEMBUT —
                    // elastic stiffness FAB_SPRING_STIFFNESS (±600ms sejak
                    // audit motion 2026-08-12; damping dinaikkan 0.88 oleh audit
                    // elastisitas 2026-08-12 → overshoot nyaris tak terlihat)
                    // sinkron dengan slide-in FAB.
                    // Reduced-motion: springOrSnap → settle instan (sistem
                    // "Hapus animasi" aktif).
                    animationSpec = Motion.springOrSnap(
                        Motion.elastic(FAB_SPRING_STIFFNESS)
                    ),
                    label = "chipShiftForFab"
                )
                if (draftText.isBlank() && quickSuggestions.isNotEmpty()) {
                    QuickSuggestionRow(
                        suggestions = quickSuggestions,
                        // Audit UX M6: isi draf lalu alihkan fokus ke kolom input
                        // supaya user bisa langsung mengetik/mengirim.
                        onSuggestionClicked = {
                            onDraftChange(it)
                            inputFocusRequester.requestFocus()
                        },
                        startPadding = chipShift,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }

            // Tombol lompat ke pesan terbaru (muncul saat scroll ke atas) —
            // OVERLAY di pojok KIRI-bawah Box, sejajar baris chips (keduanya
            // melayang DI ATAS daftar pesan, Telegram-style). Saat FAB muncul,
            // chips bergeser elastis ke kanan (startPadding animasi) memberi
            // ruang — jadi tidak saling menimpa. Pesan yang scroll di belakangnya
            // tetap samar terbaca karena fill-nya memudar (CHIP_FILL_ALPHA).
            //
            // Desain (2026-08-11, masukan user): FAB di ujung KIRI baris chips,
            // ukuran 40dp (= tinggi chip), pusat SEJAJAR baris chips (bukan lebih
            // rendah). Posisi kiri karena chips mengalir dari kiri ke kanan — FAB
            // tidak "memaksa" di ujung kanan.
            // Catatan: pakai nama lengkap (bukan import) untuk memaksa overload
            // generik tanpa receiver — di dalam Box, resolver Kotlin justru memilih
            // ColumnScope.AnimatedVisibility dari receiver Column di luar dan gagal
            // ("cannot be called in this context with an implicit receiver").
            androidx.compose.animation.AnimatedVisibility(
                // Sembunyikan juga saat mengetik: baris chips tersembunyi saat draf
                // terisi, sehingga jika FAB tetap tampil ia akan melayang DI ATAS
                // daftar pesan lagi (menutupi bubble). Saat mengetik FAB tak perlu
                // tampil — user sedang menulis, bukan menavigasi riwayat.
                visible = shouldShowJumpButton && draftText.isBlank(),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    // bottom 8dp: baris chips total 56dp (pad 4 + row 48 + pad 4),
                    // FAB 40dp bottom-aligned → pusat FAB 8dp lebih rendah dari
                    // pusat chips; padding bottom menyamakan pusat keduanya.
                    .padding(start = 12.dp, bottom = 8.dp),
                // MASUK DARI KIRI (2026-08-11, masukan user): FAB slide dari luar
                // tepi kiri layar (initialOffsetX = -width) + fade — bukan muncul
                // dari bawah. Keluar juga ke kiri.
                // r1.2.0 (masukan user #3): kemunculan LEBIH SOFT — elastic
                // stiffness FAB_SPRING_STIFFNESS (±600ms sejak audit motion
                // 2026-08-12; damping 0.88 → tanpa overshoot liar).
                enter = fadeIn(animationSpec = Motion.nav()) +
                    slideInHorizontally(
                        initialOffsetX = { -it },
                        animationSpec = Motion.springOrSnap(
                            Motion.elastic(FAB_SPRING_STIFFNESS)
                        )
                    ),
                exit = fadeOut(animationSpec = Motion.base()) +
                    slideOutHorizontally(
                        targetOffsetX = { -it },
                        animationSpec = Motion.base()
                    )
            ) {
                // FAB BERLATAR & MEMUDAR (2026-08-12, permintaan user): gaya
                // DISERAGAMKAN dengan chip rekomendasi — fill surfaceVariant
                // dengan alpha SAMA (CHIP_FILL_ALPHA) karena keduanya kini
                // melayang DI ATAS pesan yang scroll di belakangnya (bukan frame
                // transparan, BUKAN shadow). Ikon panah primary tetap penanda
                // aksi. Ripple ter-clip lingkaran (clip sebelum clickable).
                // Penyempurnaan (2026-08-12): alpha dinaikkan ke 0.92/0.90
                // (transparansi ±8-10%) supaya teks chat di belakang tidak lagi
                // tembus mengganggu; border tipis glass-edge menyamakan karakter
                // dengan chip (fill tinggi + border outline, tanpa shadow).
                val fabFill = MaterialTheme.colorScheme.surfaceVariant.copy(
                    alpha = if (isDark) CHIP_FILL_ALPHA_DARK else CHIP_FILL_ALPHA_LIGHT
                )
                val fabBorder = MaterialTheme.colorScheme.outlineVariant.copy(
                    alpha = CHIP_GLASS_BORDER_ALPHA
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        // Audit UX M1: visual 40dp, area sentuh ≥48dp.
                        .heightIn(min = 48.dp).widthIn(min = 48.dp)
                        .clip(CircleShape)
                        .background(fabFill, CircleShape)
                        // clickable SEBELUM border (reviewer 2026-08-12): ripple
                        // digambar di atas modifier sebelumnya, jadi border harus
                        // datang SETELAH clickable agar glass-edge tetap terlihat
                        // saat tombol ditekan (tidak tertutup ripple).
                        .clickable { coroutineScope.launch { listState.animateScrollToItem(rows.size - 1) } }
                        .border(1.dp, fabBorder, CircleShape)
                        .testTag("jump_to_bottom"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.chat_jump_bottom_desc),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            } // end Box (daftar chat + FAB overlay)

            // Pratinjau dokumen (PDF) sebelum dikirim
            ChatFilePreviewBar(
                fileName = pendingFileName,
                onRemove = {
                    pendingFilePath = null
                    pendingFileName = null
                }
            )

            // Pratinjau foto lampiran (nota belanja) sebelum dikirim
            ChatImagePreviewBar(
                imagePath = pendingImagePath,
                onRemove = { pendingImagePath = null }
            )

            // Info lampiran: saat menyimpan tampil "Menyimpan lampiran…", setelah
            // selesai berganti info bahwa lampiran tidak ikut sinkron antar perangkat.
            AnimatedVisibility(
                visible = pendingImagePath != null || pendingFilePath != null || isSavingAttachment,
                enter = fadeIn(animationSpec = Motion.fast()),
                exit = fadeOut(animationSpec = Motion.quick())
            ) {
                Text(
                    text = stringResource(
                        if (isSavingAttachment) R.string.chat_attach_saving else R.string.chat_attach_no_sync
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }

            // r1.7.1 (#2): E2EE aktif tapi kunci lokal belum siap → kirim pesan
            // BARU ditunda (tidak diam-diam turun ke plaintext). Audit M9: status
            // UNKNOWN saat startup juga diblokir & HARUS ditampilkan — sebelumnya
            // banner tidak muncul sehingga pesan terlihat terkirim padahal hanya
            // masuk antrean lokal.
            val e2eeChecking = E2eeSyncManager.activationState ==
                com.startupmini.nyachat.data.remote.E2eeSyncManager.ActivationState.UNKNOWN
            if (e2eeChecking || (e2eeStatus.active && !e2eeStatus.ready)) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                when {
                                    e2eeChecking -> R.string.chat_e2ee_checking
                                    // r1.9: anggota yang belum menerima wrap grup key
                                    // dari owner melihat pesan menunggu yang jelas,
                                    // bukan "mempersiapkan" tanpa akhir.
                                    e2eeStatus.active && !e2eeStatus.ready ->
                                        R.string.chat_e2ee_waiting_key
                                    else -> R.string.chat_e2ee_preparing
                                }
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            // Chat Input Box — Telegram-style: Plus | TextField (auto-expand) | Send
            ChatInputBar(
                value = draftText,
                onValueChange = { onDraftChange(it) },
                isDark = isDark,
                canSend = draftText.isNotBlank() || pendingImagePath != null || pendingFilePath != null,
                onAttachClick = { showAttachmentSheet = true },
                onSend = { sendMessage() },
                onAskAi = {
                    if (draftText.isNotBlank()) {
                        onAskAiClicked(draftText)
                        onDraftChange("")
                    }
                },
                inputFocusRequester = inputFocusRequester,
                // Quote balasan menempel DI DALAM pill composer (gaya Telegram)
                replyTarget = replyTarget,
                onReplyDismiss = { replyTarget = null }
            )

            // ModalBottomSheet untuk pilihan lampiran (Telegram-style)
            if (showAttachmentSheet) {
                ChatAttachmentSheet(
                    onDismiss = { showAttachmentSheet = false },
                    onCamera = {
                        showAttachmentSheet = false
                        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                        val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        cameraTempUri = uri
                        runCatching { takePictureLauncher.launch(uri) }
                    },
                    onGallery = {
                        showAttachmentSheet = false
                        pickGalleryLauncher.launch("image/*")
                    },
                    onPdf = {
                        showAttachmentSheet = false
                        pickPdfLauncher.launch(arrayOf("application/pdf"))
                    }
                )
            } // end ModalBottomSheet if-block
        } // end Column

        // r1.9 (UX P0): tombol cari pesan — hanya saat ada pesan & pencarian tutup.
        if (!searchOpen && messages.isNotEmpty()) {
            Surface(
                onClick = { searchOpen = true },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.chat_search_open),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(20.dp)
                )
            }
        }

        // Konfirmasi hapus pesan — B6: inFlight guard + tombol nonaktif.
        // onDeleteMessage adalah callback fire-and-forget (Unit) dari pemilik
        // state: tidak ada hasil yang bisa diumumkan tanpa mengarang "sukses".
        pendingDelete?.let { msg ->
            // r1.9 (UX P0): dialog konfirmasi spesifik — tahu jumlah transaksi
            // terkait dan bisa memilih menyimpan transaksi di Rekap.
            val linkedCount = linkedTransactionCount(msg)
            val runDelete: (Boolean) -> Unit = { deleteLinked ->
                if (!messageActionInFlight) {
                    messageActionInFlight = true
                    if (onDeleteMessageWithOptions != null) {
                        onDeleteMessageWithOptions.invoke(msg.id, deleteLinked)
                    } else {
                        onDeleteMessage(msg.id)
                    }
                    messageActionInFlight = false
                    pendingDelete = null
                    inputFocusRequester.requestFocus() // B11
                }
            }
            AlertDialog(
                onDismissRequest = {
                    if (!messageActionInFlight) {
                        pendingDelete = null
                        inputFocusRequester.requestFocus() // B11
                    }
                },
                title = { Text(stringResource(R.string.confirm_delete_message_title)) },
                text = {
                    Text(
                        if (linkedCount > 0) {
                            stringResource(R.string.confirm_delete_message_text_with_tx, linkedCount)
                        } else {
                            stringResource(R.string.confirm_delete_message_text)
                        }
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = !messageActionInFlight,
                        onClick = { runDelete(true) }
                    ) {
                        Text(
                            if (linkedCount > 0) stringResource(R.string.confirm_delete_message_and_tx)
                            else stringResource(R.string.action_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
                dismissButton = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (linkedCount > 0) {
                            TextButton(
                                enabled = !messageActionInFlight,
                                onClick = { runDelete(false) }
                            ) {
                                Text(stringResource(R.string.confirm_delete_message_only))
                            }
                        }
                        TextButton(
                            onClick = {
                                pendingDelete = null
                                inputFocusRequester.requestFocus() // B11
                            },
                            enabled = !messageActionInFlight
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    }
                }
            )
        }

        // Dialog edit pesan
        editingMessage?.let { msg ->
            var editText by remember(msg.id) { mutableStateOf(msg.messageText) }

            // F3 (audit focus order): fokus langsung ke kolom teks saat dialog edit dibuka.
            // Audit UX M7: Requester & effect di-key by msg.id — membuka edit pesan
            // lain tidak lagi memakai Requester/FocusEffect dari pesan sebelumnya.
            val editFocusRequester = remember(msg.id) { FocusRequester() }
            // B10: fokus tanpa delay(120) "magic number".
            LaunchedEffect(msg.id) {
                editFocusRequester.requestFocus()
            }

            AlertDialog(
                onDismissRequest = {
                    if (!messageActionInFlight) {
                        editingMessage = null
                        inputFocusRequester.requestFocus() // B11
                    }
                },
                title = { Text(stringResource(R.string.chat_edit_title)) },
                text = {
                    Column {
                        Text(
                            text = stringResource(R.string.chat_edit_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = editText,
                            onValueChange = { if (it.length <= MAX_MESSAGE_LENGTH) editText = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(editFocusRequester),
                            maxLines = 5
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = editText.isNotBlank() && !messageActionInFlight,
                        onClick = {
                            if (messageActionInFlight) return@TextButton
                            messageActionInFlight = true
                            onEditMessage(msg.id, editText)
                            messageActionInFlight = false
                            editingMessage = null
                            inputFocusRequester.requestFocus() // B11
                        }
                    ) {
                        Text(stringResource(R.string.chat_save_edit))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            editingMessage = null
                            inputFocusRequester.requestFocus() // B11
                        },
                        enabled = !messageActionInFlight
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        // Viewer foto full-screen — sentuh sekali pada bubble gambar (bukan menu).
        viewerMessage?.let { msg ->
            msg.imagePath?.let { path ->
                ImageViewerDialog(
                    imagePath = path,
                    onDismiss = {
                        viewerMessage = null
                        inputFocusRequester.requestFocus() // B11
                    }
                )
            }
        }

        // r1.7.1: "Info Pesan" — siapa yang sudah menerima/membaca (ala WhatsApp).
        infoMessage?.let { msg ->
            val r = receipts[msg.cloudId]
            if (r != null) {
                MessageInfoDialog(
                    receipt = r,
                    memberLabels = memberLabels,
                    onDismiss = {
                        infoMessage = null
                        inputFocusRequester.requestFocus() // B11
                    }
                )
            }
        }
    }
}

// ---- Tekstur background chat ----

/**
 * Grid kotak-kotak halus untuk area chat (2026-08-11) — tekstur subtle,
 * bukan wallpaper. Garis 0.5dp dengan alpha sangat rendah sehingga background
 * hampir terlihat polos; grid digambar lewat drawBehind (sekali per ukuran
 * layar, efisien — tidak ada bitmap pattern).
 *
 * [gridColor] diteruskan dari caller (yang punya akses MaterialTheme):
 *  - light: Black α0.04 — garis gelap tipis di atas latar terang.
 *  - dark : surfaceVariant α0.06 — hue MENYATU dengan palet gelap kehijauan
 *    (audit 2026-08-11). Sebelumnya White murni α0.03 yang saat di-blend ke
 *    background #101414 menghasilkan #171B1B — nyaris seterang surface
 *    (selisih 5-6 level) sehingga grid terasa "berbeda dari warna gelap lain".
 */
private fun Modifier.chatGridBackground(gridColor: Color): Modifier = this.drawBehind {
    val gridLine = gridColor
    val cellSize = 32.dp.toPx()
    val stroke = 0.5.dp.toPx()
    var x = 0f
    while (x <= size.width) {
        drawLine(gridLine, Offset(x, 0f), Offset(x, size.height), strokeWidth = stroke)
        x += cellSize
    }
    var y = 0f
    while (y <= size.height) {
        drawLine(gridLine, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
        y += cellSize
    }
}

// ---- Helpers pembangun baris chat ----

private fun buildChatRows(
    messages: List<ChatMessage>,
    todayLabel: String,
    yesterdayLabel: String
): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    messages.forEachIndexed { index, msg ->
        val prev = messages.getOrNull(index - 1)
        if (prev == null || !isSameDay(prev.timestamp, msg.timestamp)) {
            rows.add(
                ChatRow.Header(
                    label = dayLabel(msg.timestamp, todayLabel, yesterdayLabel),
                    key = "day_${msg.timestamp}"
                )
            )
        }
        rows.add(ChatRow.MessageRow(msg, prev?.sender != msg.sender))
    }
    return rows
}

// ---- Dialog "Info Pesan" (r1.7.1) ----

/**
 * Dialog ala WhatsApp: daftar anggota yang sudah menerima / membaca pesan
 * terenkripsi (marker `receipts/{cloudId}`). Nama diambil dari label/alias
 * member; anggota yang sudah meninggalkan keluarga di-lewati (mapNotNull).
 */
@Composable
private fun MessageInfoDialog(
    receipt: ReceiptInfo,
    memberLabels: Map<String, String>,
    onDismiss: () -> Unit
) {
    val delivered = receipt.deliveredBy.mapNotNull { memberLabels[it] }
    val read = receipt.readBy.mapNotNull { memberLabels[it] }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_message_info)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.chat_info_delivered),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (delivered.isEmpty()) {
                        stringResource(R.string.chat_info_nobody)
                    } else {
                        delivered.joinToString(", ")
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.chat_info_read),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (read.isEmpty()) {
                        stringResource(R.string.chat_info_nobody)
                    } else {
                        read.joinToString(", ")
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}
