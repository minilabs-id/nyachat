package com.startupmini.nyachat.data.remote

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.storage.StorageMetadata
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.backup.DataExporter
import com.startupmini.nyachat.data.crypto.WorkspaceCrypto
import com.startupmini.nyachat.data.analytics.RecurringSchedule
import com.startupmini.nyachat.data.local.BudgetDao
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.RecurringRule
import com.startupmini.nyachat.data.local.RecurringRuleDao
import com.startupmini.nyachat.data.local.ChatMessage
import com.startupmini.nyachat.data.local.ChatMessageDao
import com.startupmini.nyachat.data.local.FinancialTransaction
import com.startupmini.nyachat.data.local.PendingOp
import com.startupmini.nyachat.data.local.PendingOpDao
import com.startupmini.nyachat.data.local.TransactionDao
import com.startupmini.nyachat.data.local.normalizeAmount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Representasi dokumen Firestore (data tanpa id lokal Room). */
data class CloudMessage(
    val cloudId: String = "",
    val sender: String = "",
    val messageText: String = "",
    val timestamp: Long = 0L,
    // BUG-1 (P0): property Kotlin Boolean berawalan "is" menghasilkan getter JVM
    // `isFinancial()` — CustomClassMapper Firestore menurunkan nama field jadi
    // "financial" (strip prefix "is"), sehingga field cloud "isFinancial" TIDAK
    // pernah terbaca → toObject() selalu memberi false walau cloud menyimpan true.
    // Dampak: badge finansial hilang dari bubble ~5-10 detik setelah kirim pesan
    // (snapshot listener me-merge ulang dari cloud dengan isFinancial=false;
    // detectedAmount tetap tersimpan karena field-nya tidak kena masalah ini).
    // @get:PropertyName memaksa nama field eksplisit agar round-trip benar.
    @get:PropertyName("isFinancial")
    val isFinancial: Boolean = false,
    val detectedAmount: Double? = null,
    val detectedCategory: String? = null,
    val detectedType: String? = null,
    // r1.4.0 (audit Finance AI): jumlah transaksi dari pesan ini (badge
    // multi-transaksi tanpa netting).
    val detectedCount: Int? = null,
    // r1.4.0 (badge campuran): true jika pesan berisi PEMASUKAN DAN
    // PENGELUARAN sekaligus — badge pelangi di chat.
    val hasMixedTypes: Boolean? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    val editedAt: Long? = null,
    // M7: asal deteksi — "AI" atau "HEURISTIK" (fallback offline).
    val detectedBy: String? = null,
    // r1.6.1 (audit pesan): path file foto di Firebase Storage — diisi oleh
    // pengirim saat upload berhasil; penerima memakainya untuk mengunduh.
    val imageUrl: String? = null,
    // r1.6.1 (audit pesan): uid Firebase penulis pesan (FCM self-skip per-uid &
    // binding rules). null untuk pesan lama.
    val senderUid: String? = null,
    // r1.7.0 (E2EE): ciphertext AES-GCM `ivB64.ctB64` (lihat WorkspaceCrypto).
    // Saat msgVersion=ENCRYPTED, messageText & field finansial KOSONG — server
    // hanya melihat `enc`. null untuk pesan plaintext lama (msgVersion=LEGACY).
    val enc: String? = null,
    // r1.7.0 (E2EE): versi format — Constants.MsgVersion.LEGACY (0) atau
    // ENCRYPTED (1). Wajib ada; pesan lama tanpa field dianggap 0.
    val msgVersion: Int = Constants.MsgVersion.LEGACY,
    // M4: waktu terakhir ditulis di server Firestore. Tipe Timestamp (bukan Long)
    // karena serverTimestamp() tersimpan sebagai com.google.firebase.Timestamp di
    // cloud — Long? membuat toObject() crash dengan "Could not deserialize object".
    // Dikonversi ke millis (toMillis) saat disimpan ke Room.
    val serverUpdatedAt: com.google.firebase.Timestamp? = null
)

/** Representasi dokumen Firestore untuk transaksi. */
data class CloudTransaction(
    val cloudId: String = "",
    val type: String = "",
    val category: String = "",
    val amount: Double = 0.0,
    val description: String = "",
    val loggedBy: String = "",
    val timestamp: Long = 0L,
    val chatMessageId: Long? = null,
    val editedAt: Long? = null,
    val sourceMessageCloudId: String? = null, // Cross-device lookup key
    // r1.7.0 (E2EE): ciphertext konten transaksi (`ivB64.ctB64`) — saat
    // msgVersion=ENCRYPTED, field type/category/amount/description KOSONG.
    val enc: String? = null,
    // r1.7.0 (E2EE): versi format (lihat CloudMessage.msgVersion).
    val msgVersion: Int = Constants.MsgVersion.LEGACY,
    // M4: lihat CloudMessage — tipe Timestamp agar toObject() tidak crash;
    // dikonversi ke millis saat disimpan ke Room.
    val serverUpdatedAt: com.google.firebase.Timestamp? = null
)

/** FASE 3.1 — representasi dokumen Firestore untuk anggaran per kategori. */
data class CloudBudget(
    val category: String = "",
    val monthlyLimitAmount: Double = 0.0,
    val alertThresholdPercent: Int = 80,
    val updatedAt: Long = 0L,
    val authorUid: String? = null,
    val enc: String? = null,
    val msgVersion: Int = Constants.MsgVersion.LEGACY,
    val serverUpdatedAt: com.google.firebase.Timestamp? = null
)

/** FASE 3.2 — representasi dokumen Firestore untuk aturan transaksi berulang. */
data class CloudRecurring(
    val id: String = "",
    val title: String = "",
    val amount: Double = 0.0,
    val type: String = "",
    val category: String = "",
    val cadence: String = "",
    val dayOfCycle: Int = 1,
    val nextRunAt: Long = 0L,
    val autoPost: Boolean = true,
    val isActive: Boolean = true,
    val loggedBy: String? = null,
    val createdAt: Long = 0L,
    val enc: String? = null,
    val msgVersion: Int = Constants.MsgVersion.LEGACY,
    val updatedAt: Long = 0L,
    val authorUid: String? = null,
    val serverUpdatedAt: com.google.firebase.Timestamp? = null
)

/** Status sinkronisasi nyata untuk indikator UI (P2-16). */
enum class SyncStatus { SYNCED, SYNCING, OFFLINE, ERROR }

/** r1.7.0/r1.8: status ACK pesan terakhir milik user — dipantau UI untuk
 *  menampilkan centang ala WhatsApp: ✓ (tersinkron ke server) dan ✓✓ (semua
 *  anggota lain sudah menerima; riwayat pesan tetap tersimpan). */
data class DeliveryState(
    val cloudId: String = "",
    val acked: Int = 0,
    val members: Int = 0
) {
    /**
     * Semua anggota LAIN sudah menulis ACK. Pengirim tidak pernah menulis ACK
     * untuk pesannya sendiri (lihat writeAck), jadi targetnya members - 1.
     */
    val allAcked: Boolean get() = members > 1 && acked >= members - 1
}

/**
 * r1.7.1 (anti-degradasi senyap): mode kirim pesan/transaksi/foto.
 * - PLAINTEXT: marker E2EE belum ada → workspace memang belum terenkripsi
 *   (legacy, kompatibilitas versi lama).
 * - ENCRYPT  : workspace terenkripsi & kunci lokal siap.
 * - BLOCK    : workspace TERENKRIPSI tapi kunci lokal belum siap (mis. baru
 *   reinstall) — TIDAK boleh jatuh diam-diam ke plaintext; kirim ditunda dan
 *   di-retry otomatis begitu kunci pulih (banner UI menjelaskan).
 */
internal enum class SendMode { PLAINTEXT, ENCRYPT, BLOCK }

internal fun sendMode(active: Boolean, ready: Boolean): SendMode = when {
    !active -> SendMode.PLAINTEXT
    ready -> SendMode.ENCRYPT
    else -> SendMode.BLOCK
}

/**
 * Audit M9: status E2EE belum terselesaikan (marker belum dibaca saat startup)
 * harus dianggap BLOCK, BUKAN PLAINTEXT. `sendMode(active, ready)` dipertahankan
 * apa adanya untuk kompatibilitas test; semua jalur kirim produksi memakai fungsi
 * ini agar tidak ada jendela pesan plaintext sebelum status E2EE diketahui.
 */
internal fun currentSendMode(): SendMode = when {
    E2eeSyncManager.activationState == E2eeSyncManager.ActivationState.UNKNOWN -> SendMode.BLOCK
    !E2eeSyncManager.isActive() -> SendMode.PLAINTEXT
    E2eeSyncManager.isReady() -> SendMode.ENCRYPT
    else -> SendMode.BLOCK
}

/** r1.7.1 (tanda terima/baca): marker `receipts/{cloudId}` — array uid
 *  (TANPA konten). Dibaca via snapshot listener; drive titik abu/hijau/pelangi. */
data class ReceiptInfo(
    val cloudId: String = "",
    val deliveredBy: Set<String> = emptySet(),
    val readBy: Set<String> = emptySet()
)

/** r1.7.1: turunan status baca/diterima UNTUK PESAN MILIK USER (exclude diri
 *  sendiri & member non-anggota lagi). Dihitung murni → unit-testable. */
data class ReceiptStats(
    val delivered: Int = 0,
    val read: Int = 0,
    val totalOthers: Int = 0,
    /** Semua anggota lain sudah membaca (dan pasti sudah menerima) → titik
     *  pelangi tunggal menggantikan deretan titik. */
    val allRead: Boolean = false
)

/** r1.7.1: hitung statistik titik dari receipt + himpunan uid anggota LAIN.
 *  Receipt null (belum ada) → semua nol (belum ada yang menerima). */
internal fun receiptStats(receipt: ReceiptInfo?, otherUids: Set<String>): ReceiptStats {
    val others = if (otherUids.isEmpty()) emptySet() else otherUids
    if (receipt == null) return ReceiptStats(totalOthers = others.size)
    val delivered = receipt.deliveredBy.intersect(others)
    val read = receipt.readBy.intersect(others)
    val total = others.size
    return ReceiptStats(
        delivered = delivered.size,
        read = read.size,
        totalOthers = total,
        allRead = total > 0 && read.size >= total
    )
}

// P5: FamilyMember, JoinRequest, MembershipStatus, JoinRequestResult,
// OwnerSetupResult & seluruh alur keanggotaan pindah ke MembershipManager.kt.

/**
 * Sinkronisasi dua arah dengan Firestore:
 * - Tulis: setiap pesan/transaksi baru (dan hapus/clear) dipush ke cloud.
 * - Baca: snapshot listener realtime — perubahan dari perangkat lain langsung
 *   dimerge ke Room lokal (offline-first tetap jalan kalau gak ada internet).
 * Workspace diidentifikasi oleh PIN keluarga (document id di koleksi "families").
 */
object FirestoreSyncManager {

    private const val TAG = "FirestoreSync"
    private const val COLLECTION_FAMILIES = Constants.Collections.FAMILIES
    /** Throttle snackbar op gagal permanen (jangan spam bila banyak op sekaligus). */
    private const val PERM_FAILURE_NOTICE_THROTTLE_MS = 5_000L
    @Volatile private var lastPermFailureNoticeAt = 0L
    // Konstanta peran memakai MembershipManager.ROLE_* (satu sumber kebenaran — P4.5).
    /** Jenis operasi antrian pending (retry offline). */
    const val OP_SYNC_MESSAGE = "SYNC_MESSAGE"
    const val OP_DELETE_MESSAGE = "DELETE_MESSAGE"
    const val OP_SYNC_TRANSACTION = "SYNC_TRANSACTION"
    const val OP_DELETE_TRANSACTION = "DELETE_TRANSACTION"
    const val OP_CLEAR_FAMILY = "CLEAR_FAMILY"
    // FASE 3.1: antrean operasi anggaran per kategori.
    const val OP_SYNC_BUDGET = "SYNC_BUDGET"
    const val OP_DELETE_BUDGET = "DELETE_BUDGET"
    // FASE 3.2: antrean operasi aturan transaksi berulang.
    const val OP_SYNC_RECURRING = "SYNC_RECURRING"
    const val OP_DELETE_RECURRING = "DELETE_RECURRING"
    /** Delay awal untuk retry — berlipat dua setiap percobaan (max 32 detik). */
    private const val MIN_RETRY_DELAY_MS = 1_000L
    private const val MAX_RETRY_DELAY_MS = 32_000L
    @Volatile private var familyId: String = ""
    @Volatile private var role: String = MembershipManager.ROLE_MEMBER
    @Volatile private var chatDao: ChatMessageDao? = null
    @Volatile private var transDao: TransactionDao? = null
    @Volatile private var pendingDao: PendingOpDao? = null
    @Volatile private var budgetDao: BudgetDao? = null
    @Volatile private var recurringDao: RecurringRuleDao? = null
    // r1.6.1 (audit pesan): konteks untuk mengunduh foto lampiran ke penyimpanan
    // lokal penerima (upsertMessage). Di-set dari SyncLifecycle saat workspace
    // aktif; null di unit test → unduhan dilewati.
    @Volatile private var appContext: android.content.Context? = null
    // r1.7.0 (E2EE): cloudId pesan/transaksi terenkripsi yang SEMPAT tiba saat
    // grup key belum siap lokal (mis. member belum di-wrap) — diproses ulang
    // begitu kunci tersedia (E2eeSyncManager.notifyReady → onE2eeKeyReady).
    private val missedEncryptedMessages = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val missedEncryptedTransactions = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val missedEncryptedBudgets = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val missedEncryptedRecurring = java.util.Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var messagesListener: ListenerRegistration? = null
    @Volatile private var transactionsListener: ListenerRegistration? = null
    @Volatile private var budgetsListener: ListenerRegistration? = null
    @Volatile private var recurringListener: ListenerRegistration? = null
    // BUG-06 lanjutan (P0): status jaringan dari NetworkMonitor. null = belum
    // diketahui (app baru mulai / callback belum menembak) → perilaku lama.
    @Volatile private var networkAvailable: Boolean? = null
    /** Status sinkronisasi yang jujur untuk indikator UI (P2-16). */
    private val _syncStatus = MutableStateFlow(SyncStatus.SYNCED)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()
    /** Waktu terakhir sinkron berhasil (FASE 3 item 3.8) — banner Rekap menampilkan
     *  "Tersinkron · HH:mm". null = belum pernah sinkron di sesi ini. */
    private val _lastSyncedAt = MutableStateFlow<Long?>(null)
    val lastSyncedAt: StateFlow<Long?> = _lastSyncedAt.asStateFlow()
    /** Event sekali-jalan saat koneksi pulih (OFFLINE/ERROR → SYNCED) — UI
     *  menampilkan Snackbar singkat supaya user tahu status merah/kuning sudah
     *  selesai dan data kembali sinkron (audit #6). */
    private val _recoveryEvents = MutableSharedFlow<String>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val recoveryEvents: SharedFlow<String> = _recoveryEvents.asSharedFlow()
    // r1.7.0 (chat ephemeral): status ACK pesan yang sedang dipantau (pesan
    // terakhir milik user) → centang ✓ / ✓✓ di bubble.
    private val _deliveryState = MutableStateFlow<DeliveryState?>(null)
    val deliveryState: StateFlow<DeliveryState?> = _deliveryState.asStateFlow()
    @Volatile private var trackedCloudId: String? = null
    @Volatile private var deliveryListener: ListenerRegistration? = null
    // r1.7.1 (tanda terima/baca): status baca/diterima per pesan terenkripsi —
    // key = cloudId, value = array uid yang menerima/membaca. Dipantau dari
    // koleksi `families/{PIN}/receipts` (marker ringan, tanpa konten).
    private val _receipts = MutableStateFlow<Map<String, ReceiptInfo>>(emptyMap())
    val receipts: StateFlow<Map<String, ReceiptInfo>> = _receipts.asStateFlow()
    @Volatile private var receiptsListener: ListenerRegistration? = null
    // r1.7.1: cloudId pesan TERENKRIPSI yang pernah di-merge → markRead hanya
    // menulis receipt untuk pesan seperti ini (bukan legacy plaintext).
    private val encryptedCloudIds = ConcurrentHashMap.newKeySet<String>()
    /** Sinyal "ada op baru di antrian" — drain tidur di sini (bukan polling 2s). */
    private val opsSignal = Channel<Unit>(Channel.CONFLATED)
    /** Listener dijeda saat app di background (P2-12) — hemat baterai/kuota. */
    @Volatile private var paused = false
    /** Scope tunggal utk retry & merge hasil listener — dibatalkan di stop(). */
    @Volatile private var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Cek apakah sudah login dengan akun Google (wajib sebelum sync).
     * Login Google dilakukan dari UI (PinConnectScreen) via Credential Manager —
     * di sini kita tidak pernah login anonim lagi.
     */
    fun isSignedIn(): Boolean = FirebaseAuth.getInstance().currentUser != null

    /**
     * Peran berubah di tengah sesi (P1-1 audit keanggotaan) — dipanggil saat
     * snapshot members mendeteksi role diri sendiri berubah (di-demote/promote
     * oleh owner lain). Menjaga keputusan owner-only konsisten dengan peran baru.
     */
    fun setRole(role: String) {
        this.role = role
    }

    /**
     * Pasang DAO antrian pending sejak awal (dipanggil saat repository dibuat),
     * supaya operasi yang dikirim SEBELUM start() selesai (familyId masih kosong)
     * tetap bisa di-antri — tidak hilang.
     */
    fun setPendingOpDao(dao: PendingOpDao) {
        pendingDao = dao
    }

    /** r1.6.1 (audit pesan): konteks aplikasi untuk mengunduh foto lampiran
     *  chat dari Storage ke penyimpanan lokal penerima. Dipanggil SyncLifecycle. */
    fun setAppContext(context: android.content.Context) {
        appContext = context.applicationContext
    }

    /** UID Firebase pengguna yang login (null bila belum login / bukan Google).
     *  Dipakai menulis senderUid di pesan (FCM self-skip per-uid & rules). */
    private fun uid(): String? =
        runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()

    /** Aktifkan sinkronisasi untuk workspace PIN tertentu. */
    fun start(
        pin: String,
        role: String = MembershipManager.ROLE_MEMBER,
        chatMessageDao: ChatMessageDao,
        transactionDao: TransactionDao,
        pendingOpDao: PendingOpDao,
        budgetDao: BudgetDao? = null,
        recurringRuleDao: RecurringRuleDao? = null
    ) {
        stop()
        paused = false
        familyId = pin
        this.role = role
        chatDao = chatMessageDao
        transDao = transactionDao
        pendingDao = pendingOpDao
        this.budgetDao = budgetDao
        this.recurringDao = recurringRuleDao
        ensureFamilyDoc()
        listenMessages()
        listenTransactions()
        listenReceipts()
        if (budgetDao != null) listenBudgets()
        if (recurringRuleDao != null) listenRecurring()
        startPendingDrain()
        // P4-1: PIN adalah password bersama workspace — jangan pernah dicatat
        // apa adanya ke log (meski Log.d sudah di-strip R8 di build release).
        Log.d(TAG, "Cloud sync aktif untuk keluarga: ${redactSecret(pin)} (role=$role)")
    }

    /** Hentikan semua listener + batalkan retry/merge + reset state (saat logout). */
    fun stop() {
        paused = false
        // Listener & state keanggotaan ditangani MembershipManager (P5) — reset
        // daftar anggota di sana supaya login ke workspace berbeda tidak
        // menampilkan anggota workspace lama (P4-1).
        MembershipManager.stop()
        messagesListener?.remove(); messagesListener = null
        transactionsListener?.remove(); transactionsListener = null
        budgetsListener?.remove(); budgetsListener = null
        recurringListener?.remove(); recurringListener = null
        deliveryListener?.remove(); deliveryListener = null
        receiptsListener?.remove(); receiptsListener = null
        trackedCloudId = null
        _deliveryState.value = null
        _receipts.value = emptyMap()
        encryptedCloudIds.clear()
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        familyId = ""
        role = MembershipManager.ROLE_MEMBER
        chatDao = null
        transDao = null
        pendingDao = null
        budgetDao = null
        recurringDao = null
        missedEncryptedMessages.clear()
        missedEncryptedTransactions.clear()
        missedEncryptedBudgets.clear()
        missedEncryptedRecurring.clear()
        // Jangan biarkan status lama (ERROR/OFFLINE) menempel di singleton setelah
        // logout — kalau tidak, workspace berikutnya sempat menampilkan indikator
        // sinkronisasi yang salah (P2-16).
        _syncStatus.value = SyncStatus.SYNCED
        _lastSyncedAt.value = null
    }

    /**
     * Jeda listener realtime saat app masuk background (P2-12) — data tetap utuh
     * di cache lokal; saat resume, listener dipasang ulang & menerima snapshot baru.
     */
    fun pauseListeners() {
        if (paused) return
        paused = true
        messagesListener?.remove(); messagesListener = null
        transactionsListener?.remove(); transactionsListener = null
        budgetsListener?.remove(); budgetsListener = null
        recurringListener?.remove(); recurringListener = null
        deliveryListener?.remove(); deliveryListener = null
        receiptsListener?.remove(); receiptsListener = null
    }

    /** Aktifkan kembali listener saat app kembali ke foreground. */
    fun resumeListeners() {
        if (!paused) return
        paused = false
        if (familyId.isEmpty() || chatDao == null) return
        listenMessages()
        listenTransactions()
        listenReceipts()
        if (budgetDao != null) listenBudgets()
        if (recurringDao != null) listenRecurring()
        // r1.7.0: pantau ulang pesan yang tadinya dipantau (ACK / centang ✓✓).
        val tracked = trackedCloudId
        if (tracked != null) trackDeliveries(tracked)
    }

    /**
     * r1.7.1 (tanda terima/baca): pantau SEMUA marker `families/{PIN}/receipts`
     * → peta cloudId → (deliveredBy, readBy) untuk titik abu/hijau/pelangi.
     * Marker TIDAK memuat konten; konten pesan sudah dihapus server begitu
     * semua device menerima. Doc dihapus cloud function saat semua membaca /
     * TTL 14 hari → otomatis hilang dari peta (snapshot REMOVED).
     */
    private fun listenReceipts(retryDelayMs: Long = MIN_RETRY_DELAY_MS) {
        receiptsListener = receiptsRef().addSnapshotListener { snapshot, error ->
            if (paused) return@addSnapshotListener
            if (error != null) {
                Log.w(TAG, "Listen receipts gagal: ${error.message}")
                if (error.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    receiptsListener?.remove(); receiptsListener = null
                    return@addSnapshotListener
                }
                onSyncFailure(error)
                receiptsListener?.remove(); receiptsListener = null
                scope.launch {
                    retryWithBackoff(
                        label = "receipts",
                        delayMs = retryDelayMs,
                        action = { listenReceipts((retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)) }
                    )
                }
                return@addSnapshotListener
            }
            snapshot ?: return@addSnapshotListener
            markSynced()
            scope.launch {
                val next = hashMapOf<String, ReceiptInfo>()
                for (doc in snapshot.documents) {
                    val delivered = (doc.get(Constants.Fields.RECEIPT_DELIVERED_BY) as? List<*>)
                        ?.filterIsInstance<String>()?.toSet() ?: emptySet()
                    val read = (doc.get(Constants.Fields.RECEIPT_READ_BY) as? List<*>)
                        ?.filterIsInstance<String>()?.toSet() ?: emptySet()
                    next[doc.id] = ReceiptInfo(cloudId = doc.id, deliveredBy = delivered, readBy = read)
                }
                _receipts.value = next
            }
        }
    }

    /**
     * r1.7.1 (tanda terima/baca): tandai pesan [cloudId] SUDAH DIBACA oleh
     * perangkat ini. Dipanggil ChatScreen saat bubble pesan anggota lain tampil
     * di layar (chat aktif). arrayUnion idempoten; hanya pesan TERENKRIPSI
     * yang di-track (encryptedCloudIds). Ikut menulis deliveredBy — menjamin
     * receipt selalu memenuhi rules (uid ada di deliveredBy) walau write
     * delivery belum sempat tiba.
     */
    suspend fun markRead(cloudId: String) {
        if (familyId.isEmpty() || cloudId.isBlank()) return
        if (!encryptedCloudIds.contains(cloudId)) return
        val uid = uid() ?: return
        runCatching {
            receiptsRef().document(cloudId).set(
                mapOf(
                    Constants.Fields.RECEIPT_DELIVERED_BY to FieldValue.arrayUnion(uid),
                    Constants.Fields.RECEIPT_READ_BY to FieldValue.arrayUnion(uid),
                    Constants.Fields.RECEIPT_UPDATED_AT to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
        }.onFailure { Log.w(TAG, "Tandai baca pesan $cloudId gagal: ${it.message}") }
    }

    /** r1.7.1/r1.8: mulai/hentikan pantauan ACK sebuah pesan (dipanggil
     *  ChatScreen untuk pesan terakhir milik user). Setelah SEMUA anggota lain
     *  menulis ACK, `deliveryState.allAcked` menjadi true → UI menampilkan ✓✓
     *  (riwayat chat tidak dihapus). Null → hentikan pantauan. */
    fun trackDeliveries(cloudId: String?) {
        deliveryListener?.remove(); deliveryListener = null
        trackedCloudId = cloudId
        if (cloudId.isNullOrBlank() || familyId.isEmpty()) {
            _deliveryState.value = null
            return
        }
        // runCatching: di unit test (tanpa FirebaseApp) langsung berhenti tenang.
        runCatching {
            deliveryListener = messagesRef().document(cloudId)
                .collection(Constants.Collections.DELIVERIES)
                .addSnapshotListener { snap, err ->
                    if (err != null || paused) return@addSnapshotListener
                    // FASE 2.2: hitung anggota UNIK yang sudah ACK (satu anggota
                    // bisa punya beberapa dokumen ACK per-perangkat).
                    val ackedUids = snap?.documents?.map { d ->
                        d.getString(Constants.Fields.UID)?.takeIf { it.isNotBlank() } ?: d.id
                    }?.toSet()?.size ?: 0
                    _deliveryState.value = DeliveryState(
                        cloudId = cloudId,
                        acked = ackedUids,
                        members = MembershipManager.members.value.size
                    )
                }
            _deliveryState.value = DeliveryState(
                cloudId = cloudId,
                acked = 0,
                members = MembershipManager.members.value.size
            )
        }
    }

    /**
     * Catat kepemilikan workspace di dokumen keluarga (id = PIN) dan pastikan
     * member doc diri sendiri ada (bootstrap & migrasi workspace lama).
     * Hanya PEMILIK (yang membuat PIN) yang menulis ownerId — anggota tidak
     * pernah menimpa. Fondasi model otorisasi: dokumen mencatat siapa pembuat
     * workspace, dan keanggotaan di-enforce oleh rules Firestore.
     */
    private fun ensureFamilyDoc() {
        if (role != MembershipManager.ROLE_OWNER) return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        scope.launch {
            runCatching {
                val famRef = db().collection(COLLECTION_FAMILIES).document(familyId)
                famRef.set(
                    mapOf(
                        Constants.Fields.OWNER_ID to uid,
                        Constants.Fields.CREATED_AT to FieldValue.serverTimestamp(),
                        // r1.6.0: default nama & plan workspace baru. SetOptions.merge()
                        // → workspace lama tidak tertimpa.
                        Constants.Fields.NAME to Constants.Defaults.FAMILY_NAME,
                        Constants.Fields.PLAN to Constants.Plans.FREE
                    ),
                    SetOptions.merge()
                ).await()
                // Satu implementasi member doc (deduplikasi P3 audit keanggotaan) —
                // hidup di MembershipManager.
                MembershipManager.ensureSelfMemberDoc(famRef, uid, MembershipManager.ROLE_OWNER)
            }.onFailure { Log.w(TAG, "Catat ownerId/member gagal: ${it.message}") }
        }
    }

    /**
     * Masking nilai rahasia untuk log — tampilkan 2 karakter pertama + terakhir
     * saja supaya jejak tetap bisa dibedakan tanpa membocorkan nilai penuh.
     */
    private fun redactSecret(secret: String): String =
        if (secret.length <= 4) "****" else secret.take(2) + "••••" + secret.takeLast(2)

    private fun db() = FirebaseFirestore.getInstance()

    /** True bila error = PERMISSION_DENIED (member dihapus / kehilangan akses
     *  workspace) — operasi tidak akan pernah sukses lagi (P2-2 audit keanggotaan). */
    private fun isPermissionDenied(e: Throwable): Boolean =
        e is com.google.firebase.firestore.FirebaseFirestoreException &&
            e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED

    private fun messagesRef() =
        db().collection(Constants.Collections.FAMILIES).document(familyId).collection(Constants.Collections.MESSAGES)

    private fun transactionsRef() =
        db().collection(Constants.Collections.FAMILIES).document(familyId).collection(Constants.Collections.TRANSACTIONS)
    private fun budgetsRef() =
        db().collection(Constants.Collections.FAMILIES).document(familyId).collection(Constants.Collections.BUDGETS)
    private fun recurringRef() =
        db().collection(Constants.Collections.FAMILIES).document(familyId).collection(Constants.Collections.RECURRING_RULES)
    private fun receiptsRef() =
        db().collection(Constants.Collections.FAMILIES).document(familyId).collection(Constants.Collections.RECEIPTS)

    // ---------- Baca: snapshot listener realtime ----------

    private fun listenMessages(retryDelayMs: Long = MIN_RETRY_DELAY_MS) {
        var reconciled = false
        messagesListener = messagesRef().addSnapshotListener { snapshot, error ->
            if (paused) return@addSnapshotListener // app di background
            if (error != null) {
                Log.w(TAG, "Listen messages gagal: ${error.message}. Retry dalam ${retryDelayMs / 1000}s...")
                // Belum jadi anggota → ditolak rules; jangan retry selamanya.
                if (error.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    Log.w(TAG, "Listen messages: PERMISSION_DENIED (bukan anggota) — berhenti.")
                    messagesListener?.remove(); messagesListener = null
                    return@addSnapshotListener
                }
                onSyncFailure(error)
                messagesListener?.remove()
                messagesListener = null
                scope.launch {
                    retryWithBackoff(
                        label = "messages",
                        delayMs = retryDelayMs,
                        action = { listenMessages((retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)) }
                    )
                }
                return@addSnapshotListener
            }
            snapshot ?: return@addSnapshotListener
            markSynced()
            scope.launch {
                val dao = chatDao ?: return@launch
                for (change in snapshot.documentChanges) {
                    try {
                        // M4: serverUpdatedAt tersimpan sebagai Timestamp di cloud —
                        // toObject langsung memetakannya (tipe DTO = Timestamp).
                        // toObject di dalam try/catch: skema yang tak dikenal dari
                        // data lama/backup tidak boleh mematikan proses (crash).
                        val cloud = change.document.toObject(CloudMessage::class.java)
                        when (change.type) {
                            DocumentChange.Type.ADDED, DocumentChange.Type.MODIFIED ->
                                upsertMessage(dao, cloud)
                            DocumentChange.Type.REMOVED -> {
                                // r1.8: riwayat chat persisten di cloud — REMOVED
                                // berarti hapus manual/workspace, jadi hapus juga
                                // salinan lokal di semua perangkat.
                                dao.deleteByCloudId(cloud.cloudId)
                                encryptedCloudIds.remove(cloud.cloudId)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Merge pesan gagal: ${e.message}")
                    }
                }
                // Rekonsiliasi snapshot awal non-cache: buang baris cloud-origin
                // yang sudah dihapus di perangkat lain saat perangkat ini offline
                // (snapshot initial tidak mengirim event REMOVED untuk dokumen yang
                // sudah tidak ada).
                if (!reconciled && !snapshot.metadata.isFromCache) {
                    reconciled = true
                    reconcileMissingCloudRows(
                        label = "messages",
                        local = dao.getCloudMessagesOnce().map { it.cloudId.orEmpty() to it.serverUpdatedAt },
                        remoteIds = snapshot.documents.map { it.id }.toSet(),
                        deleteById = { id ->
                            dao.deleteByCloudId(id)
                            encryptedCloudIds.remove(id)
                        }
                    )
                }
            }
        }
    }

    private fun listenTransactions(retryDelayMs: Long = MIN_RETRY_DELAY_MS) {
        var reconciled = false
        transactionsListener = transactionsRef().addSnapshotListener { snapshot, error ->
            if (paused) return@addSnapshotListener // app di background
            if (error != null) {
                Log.w(TAG, "Listen transactions gagal: ${error.message}. Retry dalam ${retryDelayMs / 1000}s...")
                if (error.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    Log.w(TAG, "Listen transactions: PERMISSION_DENIED (bukan anggota) — berhenti.")
                    transactionsListener?.remove(); transactionsListener = null
                    return@addSnapshotListener
                }
                onSyncFailure(error)
                transactionsListener?.remove()
                transactionsListener = null
                scope.launch {
                    retryWithBackoff(
                        label = "transactions",
                        delayMs = retryDelayMs,
                        action = { listenTransactions((retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)) }
                    )
                }
                return@addSnapshotListener
            }
            snapshot ?: return@addSnapshotListener
            markSynced()
            scope.launch {
                val dao = transDao ?: return@launch
                for (change in snapshot.documentChanges) {
                    try {
                        // M4: serverUpdatedAt tersimpan sebagai Timestamp di cloud —
                        // toObject langsung memetakannya (tipe DTO = Timestamp).
                        // toObject di dalam try/catch: skema tak dikenal tidak boleh
                        // mematikan proses (crash) — log & lanjutkan.
                        val cloud = change.document.toObject(CloudTransaction::class.java)
                        when (change.type) {
                            DocumentChange.Type.ADDED, DocumentChange.Type.MODIFIED ->
                                upsertTransaction(dao, cloud)
                            DocumentChange.Type.REMOVED -> dao.deleteByCloudId(cloud.cloudId)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Merge transaksi gagal: ${e.message}")
                    }
                }
                if (!reconciled && !snapshot.metadata.isFromCache) {
                    reconciled = true
                    reconcileMissingCloudRows(
                        label = "transactions",
                        local = dao.getCloudTransactionsOnce().map { it.cloudId.orEmpty() to it.serverUpdatedAt },
                        remoteIds = snapshot.documents.map { it.id }.toSet(),
                        deleteById = { id -> dao.deleteByCloudId(id) }
                    )
                }
            }
        }
    }

    /** FASE 3.1: pantau koleksi anggaran per kategori (realtime, termasuk E2EE). */
    private fun listenBudgets(retryDelayMs: Long = MIN_RETRY_DELAY_MS) {
        var reconciled = false
        budgetsListener = budgetsRef().addSnapshotListener { snapshot, error ->
            if (paused) return@addSnapshotListener
            if (error != null) {
                Log.w(TAG, "Listen budgets gagal: ${error.message}. Retry dalam ${retryDelayMs / 1000}s...")
                if (error.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    budgetsListener?.remove(); budgetsListener = null
                    return@addSnapshotListener
                }
                onSyncFailure(error)
                budgetsListener?.remove(); budgetsListener = null
                scope.launch {
                    retryWithBackoff(
                        label = "budgets",
                        delayMs = retryDelayMs,
                        action = { listenBudgets((retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)) }
                    )
                }
                return@addSnapshotListener
            }
            snapshot ?: return@addSnapshotListener
            scope.launch {
                val dao = budgetDao ?: return@launch
                for (change in snapshot.documentChanges) {
                    try {
                        val doc = change.document
                        val cloud = doc.toObject(CloudBudget::class.java)
                        when (change.type) {
                            DocumentChange.Type.ADDED, DocumentChange.Type.MODIFIED ->
                                upsertBudget(dao, doc.id, cloud)
                            DocumentChange.Type.REMOVED -> {
                                dao.deleteByCategory(doc.id)
                                missedEncryptedBudgets.remove(doc.id)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Merge anggaran gagal: ${e.message}")
                    }
                }
                if (!reconciled && !snapshot.metadata.isFromCache) {
                    reconciled = true
                    reconcileMissingCloudRows(
                        label = "budgets",
                        local = dao.getAllBudgetsOnce().map { it.category to it.serverUpdatedAt },
                        remoteIds = snapshot.documents.map { it.id }.toSet(),
                        deleteById = { id -> dao.deleteByCategory(id) }
                    )
                }
            }
        }
    }

    /** FASE 3.2: pantau koleksi aturan transaksi berulang (realtime, termasuk E2EE). */
    private fun listenRecurring(retryDelayMs: Long = MIN_RETRY_DELAY_MS) {
        var reconciled = false
        recurringListener = recurringRef().addSnapshotListener { snapshot, error ->
            if (paused) return@addSnapshotListener
            if (error != null) {
                Log.w(TAG, "Listen recurring gagal: ${error.message}. Retry dalam ${retryDelayMs / 1000}s...")
                if (error.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    recurringListener?.remove(); recurringListener = null
                    return@addSnapshotListener
                }
                onSyncFailure(error)
                recurringListener?.remove(); recurringListener = null
                scope.launch {
                    retryWithBackoff(
                        label = "recurring",
                        delayMs = retryDelayMs,
                        action = { listenRecurring((retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)) }
                    )
                }
                return@addSnapshotListener
            }
            snapshot ?: return@addSnapshotListener
            scope.launch {
                val dao = recurringDao ?: return@launch
                for (change in snapshot.documentChanges) {
                    try {
                        val doc = change.document
                        val cloud = doc.toObject(CloudRecurring::class.java)
                        when (change.type) {
                            DocumentChange.Type.ADDED, DocumentChange.Type.MODIFIED ->
                                upsertRecurringRule(dao, doc.id, cloud)
                            DocumentChange.Type.REMOVED -> {
                                dao.deleteByCloudId(doc.id)
                                missedEncryptedRecurring.remove(doc.id)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Merge aturan berulang gagal: ${e.message}")
                    }
                }
                if (!reconciled && !snapshot.metadata.isFromCache) {
                    reconciled = true
                    reconcileMissingCloudRows(
                        label = "recurring",
                        local = dao.getCloudRulesOnce().map { it.cloudId to it.serverUpdatedAt },
                        remoteIds = snapshot.documents.map { it.id }.toSet(),
                        deleteById = { id ->
                            dao.deleteByCloudId(id)
                            missedEncryptedRecurring.remove(id)
                        }
                    )
                }
            }
        }
    }

    /**
     * Menunggu dengan exponential backoff sebelum memanggil ulang [action].
     * Setiap pemanggil meneruskan delayMs yang sudah berlipat dua, sehingga
     * urutan delay: 1s → 2s → 4s → 8s → 16s → 32s (cap).
     * Berhenti otomatis jika familyId kosong (listener sudah di-stop via logout).
     */
    private suspend fun retryWithBackoff(label: String, delayMs: Long = MIN_RETRY_DELAY_MS, action: () -> Unit) {
        if (familyId.isEmpty() || paused) return // logout / app di background
        Log.d(TAG, "[$label] Retry dalam ${delayMs / 1000}s (next: ${(delayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS) / 1000}s)...")
        delay(delayMs)
        if (familyId.isEmpty() || paused) return
        action()
    }

    /**
     * Waktu efektif untuk resolusi konflik: saat terakhir diedit, atau waktu
     * dibuat kalau belum pernah diedit. Dipakai upsert supaya edit bersamaan
     * di dua perangkat dimenangkan penulis terakhir berbasis WAKTU — bukan
     * urutan tibanya snapshot listener.
     */
    internal fun effectiveSortTime(editedAt: Long?, timestamp: Long): Long = editedAt ?: timestamp

    /**
     * M4 — tie-break deterministik berbasis waktu SERVER.
     *
     * Klien menulis `serverUpdatedAt = FieldValue.serverTimestamp()` setiap sync,
     * sehingga perbandingan konflik tidak lagi bergantung murni pada jam lokal
     * (yang bisa selisih antar-perangkat → edit "baru" bisa tampak "tua").
     * Aturan (satu definisi, dipakai juga oleh dedupeByCloudId via
     * [lastWriterCompare]):
     *  1) Dua-duanya punya serverUpdatedAt  → bandingkan waktu server (menang yang
     *     akhir ditulis ke server; sama-sama → terima cloud agar konvergen).
     *  2) Minimal satu sisi belum punya (data lama / belum pernah sync) → fallback
     *     ke waktu lokal (perilaku lama, kompatibel dengan data migrasi v10-).
     */
    internal fun cloudIsNewer(
        existingEditedAt: Long?,
        existingTimestamp: Long,
        existingServerUpdatedAt: Long?,
        cloudEditedAt: Long?,
        cloudTimestamp: Long,
        cloudServerUpdatedAt: Long?
    ): Boolean =
        lastWriterCompare(
            cloudServerUpdatedAt, cloudEditedAt, cloudTimestamp,
            existingServerUpdatedAt, existingEditedAt, existingTimestamp
        ) >= 0

    internal fun cloudIsNewer(existing: ChatMessage, c: CloudMessage): Boolean =
        cloudIsNewer(
            existing.editedAt, existing.timestamp, existing.serverUpdatedAt,
            c.editedAt, c.timestamp, c.serverUpdatedAt.toMillis()
        )

    internal fun cloudIsNewer(existing: FinancialTransaction, c: CloudTransaction): Boolean =
        cloudIsNewer(
            existing.editedAt, existing.timestamp, existing.serverUpdatedAt,
            c.editedAt, c.timestamp, c.serverUpdatedAt.toMillis()
        )

    /** Konversi Timestamp Firestore → millis epoch (null aman). */
    internal fun com.google.firebase.Timestamp?.toMillis(): Long? = this?.toDate()?.time

    internal suspend fun upsertMessage(dao: ChatMessageDao, c: CloudMessage) {
        // r1.7.0 (E2EE): pesan terenkripsi (msgVersion=ENCRYPTED) didekripsi
        // dulu sebelum dibandingkan/di-merge. Tidak bisa didekripsi sekarang →
        // batal (diproses ulang begitu kunci tersedia, lihat onE2eeKeyReady).
        val c2 = decryptCloudMessage(c) ?: return
        val existing = dao.getByCloudId(c2.cloudId)
        if (existing != null) {
            // Last-writer-by-time: snapshot listener bisa tiba dalam urutan apa
            // pun, jadi versi cloud yang lebih tua tidak boleh menimpa edit
            // lokal yang lebih baru. M4: kalau kedua sisi sudah punya waktu SERVER
            // (serverUpdatedAt), bandingkan itu dulu — imun terhadap selisih jam
            // antar-perangkat; kalau belum (data lama), jatuh ke waktu lokal.
            if (!cloudIsNewer(existing, c2)) return
        }
        var local = if (existing != null) {
            ChatMessage(
                id = existing.id,
                sender = c2.sender,
                messageText = c2.messageText,
                timestamp = c2.timestamp,
                isFinancial = c2.isFinancial,
                detectedAmount = c2.detectedAmount,
                detectedCategory = c2.detectedCategory,
                detectedType = c2.detectedType,
                detectedCount = c2.detectedCount,
                hasMixedTypes = c2.hasMixedTypes,
                replyToSender = c2.replyToSender,
                replyToText = c2.replyToText,
                editedAt = c2.editedAt,
                detectedBy = c2.detectedBy,
                serverUpdatedAt = c2.serverUpdatedAt.toMillis(),
                // Lampiran: path lokal dipertahankan (foto/dokumen milik perangkat
                // ini — mis. pengirim asli atau hasil unduhan sebelumnya). Di
                // r1.6.1 foto kini DIUNGGKAH ke Storage (imageUrl), jadi perangkat
                // penerima bisa mengunduhnya (lihat downloadMessageImage di bawah).
                imagePath = existing.imagePath,
                filePath = existing.filePath,
                fileName = existing.fileName,
                cloudId = c2.cloudId,
                // r1.6.1 (audit pesan): acuan foto di Storage + uid penulis.
                imageUrl = c2.imageUrl,
                senderUid = c2.senderUid
            )
        } else {
            ChatMessage(
                sender = c2.sender,
                messageText = c2.messageText,
                timestamp = c2.timestamp,
                isFinancial = c2.isFinancial,
                detectedAmount = c2.detectedAmount,
                detectedCategory = c2.detectedCategory,
                detectedType = c2.detectedType,
                detectedCount = c2.detectedCount,
                hasMixedTypes = c2.hasMixedTypes,
                replyToSender = c2.replyToSender,
                replyToText = c2.replyToText,
                editedAt = c2.editedAt,
                detectedBy = c2.detectedBy,
                serverUpdatedAt = c2.serverUpdatedAt.toMillis(),
                cloudId = c2.cloudId,
                // r1.6.1 (audit pesan): foto datang lewat Storage — unduh ke
                // penyimpanan lokal & isi imagePath supaya bubble langsung tampil.
                imageUrl = c2.imageUrl,
                senderUid = c2.senderUid
            )
        }
        // r1.6.1 (audit pesan): foto dari perangkat lain perlu DIUNDUH dulu —
        // imageUrl ada di cloud tapi file lokal belum (belum pernah diunduh).
        // File di-cache per cloudId (idempoten): unduhan ulang tidak menimpa.
        var attachmentReady = true
        if (local.imageUrl != null && local.imagePath == null) {
            val downloaded = downloadMessageImage(local.imageUrl!!)
            if (downloaded != null) {
                local = local.copy(imagePath = downloaded)
            } else {
                attachmentReady = false
            }
        }
        dao.insertMessage(local)
        // r1.7.0/r1.8: tandai "sudah diterima" di server untuk status ✓✓ dan
        // marker receipts. Riwayat chat E2EE PERSISTEN — ACK tidak memicu hapus
        // pesan. ACK hanya ditulis SETELAH foto tersimpan lokal supaya centang
        // terkirim jujur; unduhan gagal → lewati ACK, snapshot berikutnya
        // mengulang unduhan lalu ACK.
        if (c2.msgVersion == Constants.MsgVersion.ENCRYPTED) {
            encryptedCloudIds.add(c2.cloudId)
            if (attachmentReady) {
                writeAck(c2)
            } else {
                Log.w(TAG, "Foto pesan ${c2.cloudId} belum terunduh — ACK ditunda")
            }
        }
    }

    /**
     * r1.7.0 (E2EE): dekripsi [CloudMessage] terenkripsi → pesan polos.
     * - Plaintext (msgVersion=LEGACY) → diteruskan apa adanya.
     * - Kunci belum tersedia lokal → catat cloudId utk diproses ulang & null.
     * - Dekripsi gagal (kunci salah) → log & null (tidak dimasukkan ke Room).
     */
    private suspend fun decryptCloudMessage(c: CloudMessage): CloudMessage? {
        if (c.msgVersion != Constants.MsgVersion.ENCRYPTED) return c
        var key = E2eeSyncManager.currentGroupKey()
        if (key == null) {
            E2eeSyncManager.heal() // mungkin kunci baru saja tersedia (self-heal)
            key = E2eeSyncManager.currentGroupKey()
        }
        if (key == null) {
            missedEncryptedMessages.add(c.cloudId)
            Log.w(TAG, "Pesan terenkripsi ${c.cloudId} ditunda (grup key belum siap)")
            return null
        }
        val enc = c.enc ?: run { missedEncryptedMessages.add(c.cloudId); return null }
        // Audit L1: AAD mengikat ciphertext ke family/cloudId/pengirim/versi.
        // decryptContentForSync otomatis fallback ke format legacy tanpa AAD.
        val plain = E2eeSyncManager.decryptContentForSync(
            key, enc,
            aadFamilyId = familyId,
            aadCloudId = c.cloudId,
            aadSenderUid = c.senderUid ?: c.sender,
            aadMsgVersion = c.msgVersion
        ) ?: run {
            noteDecryptFailure(c.cloudId, missedEncryptedMessages)
            Log.w(TAG, "Dekripsi pesan ${c.cloudId} gagal (kunci tidak cocok?)")
            return null
        }
        return runCatching {
            val m = DataExporter.messageFromJson(JSONObject(String(plain)))
            c.copy(
                // Metadata plaintext dari server tetap tepercaya (sender/uid/jam)
                // — hanya konten yang diambil dari ciphertext.
                messageText = m.messageText,
                isFinancial = m.isFinancial,
                detectedAmount = m.detectedAmount,
                detectedCategory = m.detectedCategory,
                detectedType = m.detectedType,
                detectedCount = m.detectedCount,
                hasMixedTypes = m.hasMixedTypes,
                replyToSender = m.replyToSender,
                replyToText = m.replyToText,
                editedAt = m.editedAt ?: c.editedAt,
                detectedBy = m.detectedBy
            )
        }.getOrNull()
    }

    /** r1.7.0/1.7.1/r1.8: ACK "sudah diterima" — tulis `deliveries/{uid_deviceId}`
     *  (status ✓✓) + marker `receipts/{cloudId}` deliveredBy (titik baca).
     *  Pesan milik SENDIRI tidak di-ACK (titik menghitung anggota lain). */
    private suspend fun writeAck(c: CloudMessage) {
        val uid = uid() ?: return
        if (familyId.isEmpty() || c.cloudId.isBlank()) return
        if (c.senderUid == uid) return
        val cloudId = c.cloudId
        runCatching {
            // FASE 2.2: ACK per-perangkat `{uid}_{deviceId}` (server menunggu
            // semua perangkat aktif anggota). Fallback legacy `{uid}` bila
            // deviceId belum tersedia.
            val deviceId = runCatching { E2eeSyncManager.currentDeviceId() }.getOrNull().orEmpty()
            val deliveryDocId = if (deviceId.isNotBlank()) "${uid}_$deviceId" else uid
            val ackPayload: Map<String, Any> = if (deviceId.isNotBlank()) {
                mapOf(
                    Constants.Fields.UID to uid,
                    "deviceId" to deviceId,
                    Constants.Fields.DELIVERED_AT to FieldValue.serverTimestamp()
                )
            } else {
                mapOf(Constants.Fields.DELIVERED_AT to FieldValue.serverTimestamp())
            }
            messagesRef().document(cloudId)
                .collection(Constants.Collections.DELIVERIES).document(deliveryDocId)
                .set(ackPayload)
                .await()
            receiptsRef().document(cloudId).set(
                mapOf(
                    Constants.Fields.RECEIPT_DELIVERED_BY to FieldValue.arrayUnion(uid),
                    // Audit M11: JANGAN tulis readBy di sini. Dulu field ini di-set
                    // ke [] dengan merge, sehingga begitu ada anggota yang markRead()
                    // (arrayUnion), ACK anggota lain DITOLAK rules grow-only
                    // (firestore.rules: readBy.size() tidak boleh menyusut) →
                    // deliveredBy berhenti bertambah & status ✓✓/pelangi salah.
                    // Status baca sepenuhnya ditulis oleh markRead().
                    // Pengirim dipakai cloud function cleanupReceipt untuk
                    // menentukan "semua ANGGOTA LAIN sudah baca" (pengirim tidak
                    // pernah menandai pesannya sendiri dibaca).
                    Constants.Fields.SENDER_UID to (c.senderUid ?: ""),
                    Constants.Fields.RECEIPT_UPDATED_AT to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
        }.onFailure { Log.w(TAG, "Tulis ACK pesan ${cloudId} gagal: ${it.message}") }
    }

    /**
     * r1.7.0 (E2EE): grup key siap — proses ulang pesan/transaksi terenkripsi
     * yang sempat ditunda (dipanggil E2eeSyncManager saat kunci diperoleh).
     */
    internal fun onE2eeKeyReady() {
        val missedMsgs = drainMissed(missedEncryptedMessages)
        val missedTxs = drainMissed(missedEncryptedTransactions)
        val missedBudgets = drainMissed(missedEncryptedBudgets)
        val missedRules = drainMissed(missedEncryptedRecurring)
        // r1.9: bangunkan antrian pending agar pesan/transaksi yang tertunda
        // karena BLOCK (kunci belum siap) langsung dikirim tanpa menunggu backoff.
        opsSignal.trySend(Unit)
        if (familyId.isEmpty()) return
        if (missedMsgs.isEmpty() && missedTxs.isEmpty() &&
            missedBudgets.isEmpty() && missedRules.isEmpty()
        ) return
        scope.launch {
            val chatDao = chatDao
            for (cid in missedMsgs) {
                runCatching {
                    val snap = messagesRef().document(cid).get().await()
                    if (snap.exists()) {
                        val cloud = snap.toObject(CloudMessage::class.java)
                        if (cloud != null) chatDao?.let { upsertMessage(it, cloud) }
                    }
                }
            }
            val tDao = transDao
            for (cid in missedTxs) {
                runCatching {
                    val snap = transactionsRef().document(cid).get().await()
                    if (snap.exists()) {
                        val cloud = snap.toObject(CloudTransaction::class.java)
                        if (cloud != null) tDao?.let { upsertTransaction(it, cloud) }
                    }
                }
            }
            val bDao = budgetDao
            for (cid in missedBudgets) {
                runCatching {
                    val snap = budgetsRef().document(cid).get().await()
                    if (snap.exists()) {
                        val cloud = snap.toObject(CloudBudget::class.java)
                        if (cloud != null) bDao?.let { upsertBudget(it, snap.id, cloud) }
                    }
                }
            }
            val rDao = recurringDao
            for (cid in missedRules) {
                runCatching {
                    val snap = recurringRef().document(cid).get().await()
                    if (snap.exists()) {
                        val cloud = snap.toObject(CloudRecurring::class.java)
                        if (cloud != null) rDao?.let { upsertRecurringRule(it, snap.id, cloud) }
                    }
                }
            }
        }
    }

    private fun drainMissed(list: MutableList<String>): List<String> =
        synchronized(list) { list.toList().also { list.clear() } }.distinct()

    /** r1.9: catat cloudId yang gagal didekripsi agar diulang saat kunci di-refresh. */
    private fun noteDecryptFailure(cloudId: String, target: MutableList<String>) {
        synchronized(target) {
            if (cloudId !in target) target.add(cloudId)
        }
        scope.launch { E2eeSyncManager.requestKeyRefresh() }
    }

    /**
     * Unduh foto lampiran pesan dari Firebase Storage ke penyimpanan lokal
     * (attachments/<PIN>/remote_<cloudId>.jpg) — r1.6.1 (audit pesan). Sebelum
     * ini foto hanya ada di perangkat pengirim; penerima butuh file lokal untuk
     * menampilkan bubble. Idempoten: kalau file sudah ada, langsung kembalikan
     * path-nya tanpa unduh ulang.
     */
    private suspend fun downloadMessageImage(storagePath: String): String? {
        if (familyId.isEmpty()) return null
        val ctx = appContext ?: return null
        val safePin = familyId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val dir = java.io.File(java.io.File(ctx.filesDir, "attachments"), safePin)
        val localFile = java.io.File(dir, "remote_${storagePath.substringAfterLast('/')}")
        if (localFile.exists() && localFile.length() > 0) return localFile.absolutePath
        return try {
            runCatching { dir.mkdirs() }
            val bytes = storage().getReference(storagePath).stream.await().stream.use { it.readBytes() }
            val groupKey = E2eeSyncManager.currentGroupKey()
            // r1.7.0 (E2EE): blob foto sejak aktivasi dienkripsi (mulai IV acak,
            // bukan magic JPEG). Blob LAMA (sebelum aktivasi) tetap JPEG murni —
            // dikenali dari magic FFD8 & dipakai apa adanya (kompatibilitas).
            val isLegacyJpeg = bytes.size > 1 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
            val plain = when {
                isLegacyJpeg -> bytes
                groupKey != null -> WorkspaceCrypto.decryptBytes(groupKey, bytes)
                else -> null
            }
            if (plain == null) {
                Log.w(TAG, "Foto pesan ${storagePath} belum bisa dibuka (kunci tidak siap/tidak cocok)")
                return null
            }
            localFile.writeBytes(plain)
            localFile.absolutePath
        } catch (e: Exception) {
            // Gagal (offline/size limit) → bubble tetap tampil dengan placeholder
            // "📷 Foto"; unduhan diulang saat snapshot berikutnya.
            Log.w(TAG, "Unduh foto pesan gagal (${storagePath}): ${e.message}")
            null
        }
    }

    /** Referensi Firebase Storage (r1.6.1) — bucket default project. */
    private fun storage() = com.google.firebase.storage.FirebaseStorage.getInstance()

    internal suspend fun upsertTransaction(dao: TransactionDao, c: CloudTransaction) {
        // r1.7.0 (E2EE): transaksi terenkripsi didekripsi dulu (lihat decryptCloudMessage).
        val c2 = decryptCloudTransaction(c) ?: return
        val existing = dao.getByCloudId(c2.cloudId)
        if (existing != null) {
            // Sama dengan upsertMessage — konflik edit transaksi dua perangkat
            // diselesaikan berbasis waktu edit, bukan urutan listener. M4: waktu
            // server (serverUpdatedAt) diprioritaskan bila tersedia di dua sisi.
            if (!cloudIsNewer(existing, c2)) return
        }
        val local = if (existing != null) {
            FinancialTransaction(
                id = existing.id,
                type = c2.type,
                category = c2.category,
                amount = normalizeAmount(c2.amount),
                description = c2.description,
                loggedBy = c2.loggedBy,
                timestamp = c2.timestamp,
                editedAt = c2.editedAt,
                chatMessageId = c2.chatMessageId,
                cloudId = c2.cloudId,
                sourceMessageCloudId = c2.sourceMessageCloudId,
                serverUpdatedAt = c2.serverUpdatedAt.toMillis()
            )
        } else {
            FinancialTransaction(
                type = c2.type,
                category = c2.category,
                amount = normalizeAmount(c2.amount),
                description = c2.description,
                loggedBy = c2.loggedBy,
                timestamp = c2.timestamp,
                editedAt = c2.editedAt,
                chatMessageId = c2.chatMessageId,
                cloudId = c2.cloudId,
                sourceMessageCloudId = c2.sourceMessageCloudId,
                serverUpdatedAt = c2.serverUpdatedAt.toMillis()
            )
        }
        dao.insertTransaction(local)
    }

    /**
     * r1.7.0 (E2EE): dekripsi [CloudTransaction] terenkripsi → transaksi polos.
     * Logika sama dengan decryptCloudMessage (kunci belum siap → antri ulang).
     */
    private suspend fun decryptCloudTransaction(c: CloudTransaction): CloudTransaction? {
        if (c.msgVersion != Constants.MsgVersion.ENCRYPTED) return c
        var key = E2eeSyncManager.currentGroupKey()
        if (key == null) {
            E2eeSyncManager.heal()
            key = E2eeSyncManager.currentGroupKey()
        }
        if (key == null) {
            missedEncryptedTransactions.add(c.cloudId)
            Log.w(TAG, "Transaksi terenkripsi ${c.cloudId} ditunda (grup key belum siap)")
            return null
        }
        // Audit L1: AAD transaksi (fallback legacy otomatis di decryptContentForSync).
        val plain = E2eeSyncManager.decryptContentForSync(
            key, c.enc ?: "",
            aadFamilyId = familyId,
            aadCloudId = c.cloudId,
            aadSenderUid = c.loggedBy,
            aadMsgVersion = c.msgVersion
        ) ?: run {
            noteDecryptFailure(c.cloudId, missedEncryptedTransactions)
            Log.w(TAG, "Dekripsi transaksi ${c.cloudId} gagal (kunci tidak cocok?)")
            return null
        }
        return runCatching {
            val t = DataExporter.transactionFromJson(JSONObject(String(plain)))
            c.copy(
                type = t.type,
                category = t.category,
                amount = t.amount,
                description = t.description,
                loggedBy = t.loggedBy,
                editedAt = t.editedAt ?: c.editedAt
            )
        }.getOrNull()
    }

    // ---------- FASE 3.1: merge & dekripsi anggaran ----------

    private fun cloudBudgetIsNewer(existing: CategoryBudget, c: CloudBudget): Boolean {
        val cs = c.serverUpdatedAt?.toMillis()
        val es = existing.serverUpdatedAt
        if (cs != null && es != null && cs != es) return cs > es
        return c.updatedAt >= existing.updatedAt
    }

    private suspend fun decryptCloudBudget(c: CloudBudget, docId: String): CloudBudget? {
        if (c.msgVersion != Constants.MsgVersion.ENCRYPTED) return c
        var key = E2eeSyncManager.currentGroupKey()
        if (key == null) {
            E2eeSyncManager.heal()
            key = E2eeSyncManager.currentGroupKey()
        }
        if (key == null) {
            missedEncryptedBudgets.add(docId)
            Log.w(TAG, "Anggaran terenkripsi $docId ditunda (grup key belum siap)")
            return null
        }
        val plain = E2eeSyncManager.decryptContentForSync(
            key,
            c.enc ?: "",
            aadFamilyId = familyId,
            aadCloudId = docId,
            aadSenderUid = c.authorUid ?: "",
            aadMsgVersion = c.msgVersion
        ) ?: run {
            noteDecryptFailure(docId, missedEncryptedBudgets)
            Log.w(TAG, "Dekripsi anggaran $docId gagal (kunci tidak cocok?)")
            return null
        }
        return runCatching {
            val o = JSONObject(String(plain, Charsets.UTF_8))
            c.copy(
                category = o.optString(Constants.Fields.CATEGORY, docId),
                monthlyLimitAmount = o.optDouble(Constants.Fields.BUDGET_MONTHLY_LIMIT, 0.0),
                alertThresholdPercent = o.optInt(Constants.Fields.BUDGET_ALERT_THRESHOLD, 80)
            )
        }.getOrNull()
    }

    internal suspend fun upsertBudget(dao: BudgetDao, docId: String, cloud: CloudBudget) {
        val c = decryptCloudBudget(cloud, docId) ?: return
        val category = c.category.ifBlank { docId }.trim()
        if (category.isEmpty() || c.monthlyLimitAmount <= 0.0 || !c.monthlyLimitAmount.isFinite()) return
        val existing = dao.getByCategory(category)
        if (existing != null && !cloudBudgetIsNewer(existing, c)) return
        dao.upsert(
            CategoryBudget(
                id = existing?.id ?: 0,
                category = category,
                monthlyLimitAmount = normalizeAmount(c.monthlyLimitAmount),
                alertThresholdPercent = c.alertThresholdPercent.coerceIn(1, 100),
                updatedAt = if (c.updatedAt > 0L) c.updatedAt else System.currentTimeMillis(),
                serverUpdatedAt = c.serverUpdatedAt?.toMillis(),
                authorUid = c.authorUid
            )
        )
    }

    // ---------- FASE 3.2: merge & dekripsi aturan berulang ----------

    private fun cloudRecurringIsNewer(existing: RecurringRule, c: CloudRecurring): Boolean {
        val cs = c.serverUpdatedAt?.toMillis()
        val es = existing.serverUpdatedAt
        if (cs != null && es != null && cs != es) return cs > es
        return c.updatedAt >= existing.updatedAt
    }

    private suspend fun decryptCloudRecurring(c: CloudRecurring, docId: String): RecurringRule? {
        if (c.msgVersion != Constants.MsgVersion.ENCRYPTED) {
            return RecurringRule(
                cloudId = docId,
                title = c.title,
                type = c.type,
                category = c.category,
                amount = c.amount,
                cadence = c.cadence,
                dayOfCycle = c.dayOfCycle,
                nextRunAt = c.nextRunAt,
                autoPost = c.autoPost,
                isActive = c.isActive,
                loggedBy = c.loggedBy ?: "",
                createdAt = if (c.createdAt > 0L) c.createdAt else System.currentTimeMillis(),
                updatedAt = if (c.updatedAt > 0L) c.updatedAt else System.currentTimeMillis(),
                serverUpdatedAt = c.serverUpdatedAt?.toMillis(),
                authorUid = c.authorUid
            )
        }
        var key = E2eeSyncManager.currentGroupKey()
        if (key == null) {
            E2eeSyncManager.heal()
            key = E2eeSyncManager.currentGroupKey()
        }
        if (key == null) {
            missedEncryptedRecurring.add(docId)
            Log.w(TAG, "Aturan berulang terenkripsi $docId ditunda (grup key belum siap)")
            return null
        }
        val plain = E2eeSyncManager.decryptContentForSync(
            key,
            c.enc ?: "",
            aadFamilyId = familyId,
            aadCloudId = docId,
            aadSenderUid = c.authorUid ?: "",
            aadMsgVersion = c.msgVersion
        ) ?: run {
            noteDecryptFailure(docId, missedEncryptedRecurring)
            Log.w(TAG, "Dekripsi aturan berulang $docId gagal (kunci tidak cocok?)")
            return null
        }
        return runCatching {
            val o = JSONObject(String(plain, Charsets.UTF_8))
            val r = DataExporter.recurringFromJson(o)
            r.copy(
                cloudId = docId,
                createdAt = if (r.createdAt > 0L) r.createdAt else if (c.createdAt > 0L) c.createdAt else System.currentTimeMillis(),
                updatedAt = if (c.updatedAt > 0L) c.updatedAt else r.updatedAt,
                serverUpdatedAt = c.serverUpdatedAt?.toMillis(),
                authorUid = c.authorUid
            )
        }.getOrNull()
    }

    internal suspend fun upsertRecurringRule(dao: RecurringRuleDao, docId: String, cloud: CloudRecurring) {
        val decrypted = decryptCloudRecurring(cloud, docId) ?: return
        val cadence = decrypted.cadence.trim().uppercase()
        val rule = decrypted.copy(
            cloudId = docId,
            title = decrypted.title.trim(),
            category = decrypted.category.trim(),
            amount = normalizeAmount(decrypted.amount),
            cadence = cadence,
            dayOfCycle = RecurringSchedule.clampDayOfCycle(cadence, decrypted.dayOfCycle),
            loggedBy = decrypted.loggedBy.trim()
        )
        if (!DataExporter.recurringIsValid(rule)) return
        val existing = dao.getByCloudId(docId)
        if (existing != null && !cloudRecurringIsNewer(existing, cloud)) return
        dao.upsert(rule.copy(id = existing?.id ?: 0))
    }

    // ---------- Tulis: push perubahan lokal ke cloud ----------

    /** Guard: jangan push/hapus apapun setelah logout (familyId kosong) atau tak login. */
    private fun canSync(): Boolean = familyId.isNotEmpty() && isSignedIn()

    // ---------- Tulis: push perubahan lokal ke cloud (dengan antrian retry) ----------
    //
    // Semua metode *public* di bawah ini bersifat "queue-aware": mencoba kirim
    // langsung, dan kalau gagal / workspace belum siap, operasi disimpan sebagai
    // pending op di Room. Antrian dikuras (drain) oleh startPendingDrain() dengan
    // exponential backoff selama app hidup, dan diproses lagi saat workspace yang
    // sama diaktifkan berikutnya — sehingga pesan/transaksi TIDAK hilang walau
    // app ditutup saat offline.

    suspend fun syncMessage(message: ChatMessage) {
        val cid = message.cloudId?.takeIf { it.isNotBlank() } ?: return
        if (canSync()) {
            val sent = try {
                syncMessageNow(message)
            } catch (e: Exception) {
                // P2-2: bukan anggota lagi (di-kick) — op tidak akan pernah sukses;
                // buang supaya tidak di-retry selamanya. Non-PD sudah ditelan
                // syncMessageNow (kembali false → di-antri).
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Sync pesan dibuang: PERMISSION_DENIED (bukan anggota lagi?)")
                    return
                }
                Log.w(TAG, "Sync pesan gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (sent) return
        }
        enqueueOp(OP_SYNC_MESSAGE, DataExporter.messageToJson(message).toString())
    }

    private suspend fun syncMessageNow(message: ChatMessage): Boolean {
        val cid = message.cloudId?.takeIf { it.isNotBlank() } ?: return false
        return try {
            // r1.6.1 (audit pesan): foto lampiran DIUNGGKAH ke Firebase Storage
            // saat pesan disinkronkan — sebelumnya hanya ada di perangkat pengirim,
            // jadi penerima tidak pernah melihatnya. Path upload & referensi dokumen
            // sama (cloudId). Kalau belum pernah di-upload (imageUrl null) dan file
            // lokal ada, upload dulu; kegagalan upload = sync dianggap gagal (di-antri,
            // diulang saat online — payload pending op membawa imagePath). File lokal
            // sudah hilang → lanjut sync teks saja (foto tak bisa dipulihkan).
            val imageUrl: String? = if (message.imageUrl.isNullOrBlank() && message.imagePath != null) {
                val file = java.io.File(message.imagePath!!)
                if (file.exists() && file.length() > 0L) {
                    uploadMessageImage(cid, message.imagePath!!) ?: return false
                } else {
                    null
                }
            } else {
                message.imageUrl
            }
            // Firestore menolak nilai null di dalam map set() — filter dulu.
            // Nama field memakai Constants.Fields.* (kontrak cloud — nilai TIDAK
            // boleh berubah: data lintas perangkat & backup lama bergantung padanya;
            // dijaga ConstantsTest).
            // r1.7.1 (anti-degradasi): workspace TERENKRIPSI tapi kunci lokal belum
            // siap → TUNDA (return false → op diantri & di-retry), JANGAN jatuh
            // diam-diam ke plaintext. Keputusan berbasis marker server
            // (isActive), bukan isReady — member yang baru start tidak boleh
            // mengirim plaintext hanya karena marker listener belum menembak.
            val e2eeKey = when (currentSendMode()) {
                SendMode.ENCRYPT -> E2eeSyncManager.currentGroupKey()
                SendMode.PLAINTEXT -> null
                SendMode.BLOCK -> {
                    Log.w(TAG, "E2EE aktif tapi kunci belum siap — pesan ditunda (bukan plaintext)")
                    E2eeSyncManager.heal()
                    return false
                }
            }
            // Audit L1: uid penulis dipakai juga sebagai AAD ciphertext.
            val senderUidValue = message.senderUid ?: uid()
            // Metadata selalu plaintext (dibutuhkan sinkronisasi & routing tanpa
            // dekripsi): sender, senderUid, timestamp, imageUrl, editedAt, versi.
            val metadata = nonNullMap(
                Constants.Fields.CLOUD_ID to cid,
                Constants.Fields.SENDER to message.sender,
                // r1.6.1: uid penulis — rules mengikatnya ke request.auth.uid
                // (anggota tidak bisa mengatasnamakan orang lain) & FCM
                // self-skip presisi per-uid. Pesan lama/restore yang belum punya
                // senderUid diisi uid penulis saat ini (penulis ulang sah).
                Constants.Fields.SENDER_UID to senderUidValue,
                Constants.Fields.TIMESTAMP to message.timestamp,
                Constants.Fields.IMAGE_URL to imageUrl,
                // M4: penanda waktu SERVER — sampai di sini setiap perubahan
                // di-push, sehingga konflik di-resolve pakai jam Firestore
                // (deterministik) bukan jam perangkat.
                Constants.Fields.SERVER_UPDATED_AT to FieldValue.serverTimestamp()
            )
            val payload = if (e2eeKey != null) {
                // r1.7.0 (E2EE): seluruh KONTEN dienkripsi (teks, hasil AI, reply).
                // Server hanya melihat ciphertext `enc` + metadata di atas.
                metadata + mapOf(
                    Constants.Fields.ENC to E2eeSyncManager.encryptContentForSync(
                        e2eeKey,
                        DataExporter.messageToJson(message).toString().toByteArray(),
                        aadFamilyId = familyId,
                        aadCloudId = cid,
                        aadSenderUid = senderUidValue,
                        aadMsgVersion = Constants.MsgVersion.ENCRYPTED
                    ),
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.ENCRYPTED
                )
            } else {
                // Legacy plaintext (sebelum aktivasi E2EE / perangkat belum siap)
                // — tetap ditulis polos agar kompatibel dengan versi lama.
                metadata + nonNullMap(
                    Constants.Fields.MESSAGE_TEXT to message.messageText,
                    Constants.Fields.IS_FINANCIAL to message.isFinancial,
                    Constants.Fields.DETECTED_AMOUNT to message.detectedAmount,
                    Constants.Fields.DETECTED_CATEGORY to message.detectedCategory,
                    Constants.Fields.DETECTED_TYPE to message.detectedType,
                    Constants.Fields.DETECTED_COUNT to message.detectedCount,
                    Constants.Fields.HAS_MIXED_TYPES to message.hasMixedTypes,
                    Constants.Fields.REPLY_TO_SENDER to message.replyToSender,
                    Constants.Fields.REPLY_TO_TEXT to message.replyToText,
                    Constants.Fields.EDITED_AT to message.editedAt,
                    Constants.Fields.DETECTED_BY to message.detectedBy,
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.LEGACY
                )
            }
            messagesRef().document(cid).set(payload).await()
            true
        } catch (e: Exception) {
            // P2-2: biarkan PERMISSION_DENIED mengalir ke pemanggil (dibuang di
            // syncMessage) — jangan diantri & di-retry tanpa batas.
            if (isPermissionDenied(e)) throw e
            Log.w(TAG, "Sync pesan gagal: ${e.message}")
            onSyncFailure(e)
            false
        }
    }

    /**
     * Upload foto lampiran pesan ke Firebase Storage (r1.6.1 — audit pesan).
     * Path: families/{PIN}/messages/{cloudId}.jpg (satu sumber acuan dengan
     * dokumen pesan). File sudah dikompresi klien (ImageFileUtil: max 1280px,
     * JPEG 82). Sejak E2EE aktif (r1.7.0) blob diENKRIPSI AES-GCM (mulai IV
     * acak, bukan magic JPEG) — penerima mendekripsi saat unduh. Idempoten —
     * path deterministik, upload ulang menimpa.
     * Return path Storage, atau null kalau gagal (upload dipisah dari write
     * Firestore supaya pesan tanpa foto tetap sinkron).
     */
    private suspend fun uploadMessageImage(cloudId: String, localPath: String): String? {
        if (familyId.isEmpty()) return null
        val file = java.io.File(localPath)
        if (!file.exists() || file.length() == 0L) return null
        return try {
            val path = "${Constants.Collections.FAMILIES}/${familyId}/${Constants.Collections.MESSAGES}/$cloudId.jpg"
            val ref = storage().getReference(path)
            val groupKey = when (currentSendMode()) {
            SendMode.ENCRYPT -> E2eeSyncManager.currentGroupKey()
            SendMode.PLAINTEXT -> null
            SendMode.BLOCK -> {
                Log.w(TAG, "E2EE aktif tapi kunci belum siap — foto pesan ditunda")
                E2eeSyncManager.heal()
                return null
            }
        }
        // Audit L10: metadata uploaderUid dipakai storage.rules untuk membatasi
        // hapus foto hanya oleh pengunggah (atau owner workspace).
        val meta = StorageMetadata.Builder()
            .setContentType("image/jpeg")
            .setCustomMetadata("uploaderUid", uid().orEmpty())
            .build()
        if (groupKey != null) {
                val encrypted = WorkspaceCrypto.encryptBytes(groupKey, file.readBytes())
                ref.putBytes(encrypted, meta).await()
            } else {
                // Legacy (belum terenkripsi) — tetap JPEG murni supaya device
                // lama & foto lama kompatibel.
                ref.putFile(android.net.Uri.fromFile(file), meta).await()
            }
            path
        } catch (e: Exception) {
            // Upload gagal (offline / izin Storage) → syncMessageNow me-retry
            // (op di-antri); file di-upload ulang saat drain berikutnya.
            Log.w(TAG, "Upload foto pesan gagal ($cloudId): ${e.message}")
            onSyncFailure(e)
            null
        }
    }

    suspend fun deleteMessage(cloudId: String) {
        if (cloudId.isBlank()) return
        if (canSync()) {
            val done = try {
                deleteMessageNow(cloudId)
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Hapus pesan cloud dibuang: PERMISSION_DENIED (bukan anggota lagi?)")
                    return
                }
                Log.w(TAG, "Hapus pesan cloud gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (done) return
        }
        enqueueOp(OP_DELETE_MESSAGE, JSONObject().put(Constants.Fields.CLOUD_ID, cloudId).toString())
    }

    private suspend fun deleteMessageNow(cloudId: String): Boolean = try {
        messagesRef().document(cloudId).delete().await()
        // r1.6.1: hapus juga foto di Storage (kalau ada) — best-effort, jangan
        // menggagalkan hapus pesan kalau Storage error (mis. offline).
        if (familyId.isNotEmpty()) {
            runCatching {
                storage().getReference(
                    "${Constants.Collections.FAMILIES}/$familyId/${Constants.Collections.MESSAGES}/$cloudId.jpg"
                ).delete().await()
            }
        }
        true
    } catch (e: Exception) {
        if (isPermissionDenied(e)) throw e
        Log.w(TAG, "Hapus pesan cloud gagal: ${e.message}")
        onSyncFailure(e)
        false
    }

    suspend fun syncTransaction(transaction: FinancialTransaction) {
        val cid = transaction.cloudId?.takeIf { it.isNotBlank() } ?: return
        if (canSync()) {
            val sent = try {
                syncTransactionNow(transaction)
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Sync transaksi dibuang: PERMISSION_DENIED (bukan anggota lagi?)")
                    return
                }
                Log.w(TAG, "Sync transaksi gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (sent) return
        }
        enqueueOp(OP_SYNC_TRANSACTION, DataExporter.transactionToJson(transaction).toString())
    }

    private suspend fun syncTransactionNow(transaction: FinancialTransaction): Boolean {
        val cid = transaction.cloudId?.takeIf { it.isNotBlank() } ?: return false
        return try {
            // r1.7.0 (E2EE): transaksi (KONTEN: tipe/kategori/nominal/deskripsi/
            // pencatat) dienkripsi saat E2EE aktif — server hanya menyimpan
            // ciphertext `enc`; Rekap dihitung lokal di setiap perangkat dari
            // Room (yang tetap polos). Legacy plaintext untuk kompatibilitas.
            // r1.7.1: BLOCK saat aktif tapi kunci belum siap (jangan plaintext).
            val e2eeKey = when (currentSendMode()) {
                SendMode.ENCRYPT -> E2eeSyncManager.currentGroupKey()
                SendMode.PLAINTEXT -> null
                SendMode.BLOCK -> {
                    Log.w(TAG, "E2EE aktif tapi kunci belum siap — transaksi ditunda")
                    E2eeSyncManager.heal()
                    return false
                }
            }
            // M3: authorUid dipakai rules untuk mengizinkan non-owner mengubah/
            // menghapus transaksinya sendiri. Rules melarang authorUid berubah
            // pada update — jadi pada dokumen yang sudah ada nilainya WAJIB
            // dipertahankan (mis. owner mengedit transaksi anggota). Hanya
            // dokumen baru yang memakai uid() penulis saat ini.
            val existingAuthorUid = try {
                transactionsRef().document(cid).get().await()
                    .getString(Constants.Fields.AUTHOR_UID)
            } catch (_: Exception) {
                // r1.9 (offline): fallback cache Firestore — tanpa ini writer offline
                // memakai uid() sendiri, menimpa authorUid dokumen lama, lalu ditolak
                // rules saat online → edit transaksi anggota lain tidak pernah sinkron.
                runCatching {
                    transactionsRef().document(cid)
                        .get(com.google.firebase.firestore.Source.CACHE).await()
                        .getString(Constants.Fields.AUTHOR_UID)
                }.getOrNull()
            }
            val authorUidValue = existingAuthorUid?.takeIf { it.isNotBlank() } ?: uid()
            val metadata = nonNullMap(
                Constants.Fields.CLOUD_ID to cid,
                Constants.Fields.TIMESTAMP to transaction.timestamp,
                Constants.Fields.EDITED_AT to transaction.editedAt,
                // M3/AAD: wajib disimpan — decryptCloudTransaction memakai
                // loggedBy sebagai aadSenderUid. Tanpa ini AAD tidak cocok dan
                // SELURUH transaksi terenkripsi gagal didekripsi.
                Constants.Fields.LOGGED_BY to transaction.loggedBy,
                // M3: authorUid dipakai rules untuk mengizinkan non-owner
                // mengubah/menghapus transaksinya sendiri.
                Constants.Fields.AUTHOR_UID to authorUidValue,
                // M4: penanda waktu SERVER — resolusi konflik deterministik lintas
                // perangkat tanpa bergantung kalibrasi jam lokal.
                Constants.Fields.SERVER_UPDATED_AT to FieldValue.serverTimestamp()
            )
            val payload = if (e2eeKey != null) {
                metadata + mapOf(
                    Constants.Fields.ENC to E2eeSyncManager.encryptContentForSync(
                        e2eeKey,
                        DataExporter.transactionToJson(transaction).toString().toByteArray(),
                        aadFamilyId = familyId,
                        aadCloudId = cid,
                        aadSenderUid = transaction.loggedBy,
                        aadMsgVersion = Constants.MsgVersion.ENCRYPTED
                    ),
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.ENCRYPTED
                )
            } else {
                metadata + nonNullMap(
                    Constants.Fields.TYPE to transaction.type,
                    Constants.Fields.CATEGORY to transaction.category,
                    Constants.Fields.AMOUNT to transaction.amount,
                    Constants.Fields.DESCRIPTION to transaction.description,
                    Constants.Fields.LOGGED_BY to transaction.loggedBy,
                    Constants.Fields.CHAT_MESSAGE_ID to transaction.chatMessageId,
                    Constants.Fields.SOURCE_MESSAGE_CLOUD_ID to transaction.sourceMessageCloudId,
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.LEGACY
                )
            }
            transactionsRef().document(cid).set(payload).await()
            true
        } catch (e: Exception) {
            if (isPermissionDenied(e)) throw e
            Log.w(TAG, "Sync transaksi gagal: ${e.message}")
            onSyncFailure(e)
            false
        }
    }

    /** Bangun map Firestore tanpa kunci bernilai null (null membuat set() error). */
    private fun nonNullMap(vararg pairs: Pair<String, Any?>): Map<String, Any> {
        val result = linkedMapOf<String, Any>()
        pairs.forEach { (k, v) -> if (v != null) result[k] = v }
        return result
    }

    suspend fun deleteTransaction(cloudId: String) {
        if (cloudId.isBlank()) return
        if (canSync()) {
            val done = try {
                deleteTransactionNow(cloudId)
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Hapus transaksi cloud dibuang: PERMISSION_DENIED (bukan anggota lagi?)")
                    return
                }
                Log.w(TAG, "Hapus transaksi cloud gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (done) return
        }
        enqueueOp(OP_DELETE_TRANSACTION, JSONObject().put(Constants.Fields.CLOUD_ID, cloudId).toString())
    }

    private suspend fun deleteTransactionNow(cloudId: String): Boolean = try {
        transactionsRef().document(cloudId).delete().await()
        true
    } catch (e: Exception) {
        if (isPermissionDenied(e)) throw e
        Log.w(TAG, "Hapus transaksi cloud gagal: ${e.message}")
        onSyncFailure(e)
        false
    }

    /** Hapus semua data workspace keluarga dari cloud. */
    suspend fun clearFamilyData() {
        if (canSync()) {
            val done = try {
                clearFamilyDataNow()
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Bersihkan cloud dibuang: PERMISSION_DENIED (bukan anggota lagi?)")
                    return
                }
                Log.w(TAG, "Bersihkan cloud gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (done) return
        }
        enqueueOp(OP_CLEAR_FAMILY, JSONObject().toString())
    }

    /**
     * Hapus seluruh data cloud pakai WriteBatch (P2-9) — jauh lebih cepat & andal
     * daripada delete satu-per-satu (yang bisa berhenti di tengah & kena rate limit).
     */
    private suspend fun clearFamilyDataNow(): Boolean = try {
        deleteCollectionInBatches(messagesRef())
        deleteCollectionInBatches(transactionsRef())
        deleteCollectionInBatches(budgetsRef())
        deleteCollectionInBatches(recurringRef())
        true
    } catch (e: Exception) {
        if (isPermissionDenied(e)) throw e
        Log.w(TAG, "Bersihkan cloud gagal: ${e.message}")
        onSyncFailure(e)
        false
    }

    /**
     * r1.9 — Hapus SEMUA riwayat chat (koleksi messages) di cloud. Hanya owner
     * (rules delete pesan: penulis asli atau owner). Catatan transaksi, anggaran,
     * dan aturan berulang TIDAK ikut dihapus — hanya percakapan.
     */
    suspend fun deleteAllChatHistory(): Boolean {
        if (!canSync()) return false
        if (role != MembershipManager.ROLE_OWNER) return false
        return try {
            deleteCollectionInBatches(messagesRef())
            true
        } catch (e: Exception) {
            if (isPermissionDenied(e)) {
                Log.w(TAG, "Hapus riwayat chat ditolak: PERMISSION_DENIED")
                return false
            }
            Log.w(TAG, "Hapus riwayat chat gagal: ${e.message}")
            onSyncFailure(e)
            false
        }
    }

    /**
     * Hapus semua dokumen sebuah koleksi, per batch maks 400 (batas WriteBatch).
     * Query dibatasi per halaman ([com.google.firebase.firestore.Query.limit])
     * dan diulang sampai koleksi kosong — get() tunggal tanpa pagination bisa
     * terpangkas batas dokumen sehingga koleksi besar tidak terhapus semua.
     * Guard [maxPages] mencegah loop tak berujung bila commit terus gagal.
     */
    private suspend fun deleteCollectionInBatches(
        ref: com.google.firebase.firestore.CollectionReference,
        maxPages: Int = 1_000
    ) {
        var pages = 0
        while (pages < maxPages) {
            val docs = ref.limit(500).get().await().documents
            if (docs.isEmpty()) break
            docs.chunked(400).forEach { chunk ->
                val batch = db().batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            pages++
        }
        if (pages >= maxPages) {
            Log.w(TAG, "Hapus koleksi ${ref.path} berhenti di batas halaman ($maxPages) — mungkin belum bersih semua")
        }
    }

    /**
     * Hapus dokumen cloud yang TIDAK ada di backup — dipanggil restoreBackup
     * SEBELUM push isi backup. Tanpa ini, dokumen lama bertahan di cloud dan
     * muncul lagi di perangkat lain walau restore seharusnya mengganti seluruh
     * data lokal + cloud.
     */
    suspend fun deleteAbsentFromBackup(
        keptMessageCloudIds: Set<String>,
        keptTransactionCloudIds: Set<String>
    ) {
        if (!canSync()) return
        try {
            deleteDocsAbsentFrom(messagesRef(), keptMessageCloudIds)
            deleteDocsAbsentFrom(transactionsRef(), keptTransactionCloudIds)
        } catch (e: Exception) {
            Log.w(TAG, "Bersihkan dokumen cloud di luar backup gagal: ${e.message}")
            onSyncFailure(e)
        }
    }

    /**
     * Hapus dokumen sebuah koleksi yang id-nya tidak termasuk isi backup, per batch 400.
     * Dipaginasi (limit+loop) agar koleksi besar tidak terpangkas oleh satu get()
     * tanpa pagination, yang bisa meninggalkan dokumen lama di cloud setelah restore.
     */
    private suspend fun deleteDocsAbsentFrom(
        ref: com.google.firebase.firestore.CollectionReference,
        keptCloudIds: Set<String>,
        maxPages: Int = 1_000
    ) {
        var pages = 0
        while (pages < maxPages) {
            val docs = ref.limit(500).get().await().documents
            if (docs.isEmpty()) break
            val staleIds = idsAbsentFromBackup(docs.map { it.id }, keptCloudIds)
            if (staleIds.isNotEmpty()) {
                staleIds.chunked(400).forEach { chunk ->
                    val batch = db().batch()
                    chunk.forEach { id -> batch.delete(ref.document(id)) }
                    batch.commit().await()
                }
            }
            // Jika tidak ada yang dihapus pada halaman ini, seluruh halaman adalah
            // data yang harus dipertahankan; hentikan agar tidak loop selamanya
            // pada koleksi yang isinya semua termasuk backup.
            if (staleIds.isEmpty()) break
            pages++
        }
        if (pages >= maxPages) {
            Log.w(TAG, "Hapus dokumen di luar backup ${ref.path} berhenti di batas halaman ($maxPages)")
        }
    }

    /** Id dokumen cloud yang tidak termasuk isi backup — murni, mudah di-unit-test. */
    internal fun idsAbsentFromBackup(cloudDocIds: Collection<String>, keptCloudIds: Set<String>): List<String> =
        cloudDocIds.filterNot { it in keptCloudIds }

    // ---------- FASE 3.1: tulis/hapus anggaran (queue-aware) ----------

    suspend fun syncBudget(budget: CategoryBudget) {
        if (budget.category.trim().isEmpty()) return
        if (canSync()) {
            val sent = try {
                syncBudgetNow(budget)
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Sync anggaran dibuang: PERMISSION_DENIED")
                    return
                }
                Log.w(TAG, "Sync anggaran gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (sent) return
        }
        enqueueOp(OP_SYNC_BUDGET, DataExporter.budgetToJson(budget).toString())
    }

    private suspend fun syncBudgetNow(budget: CategoryBudget): Boolean {
        val cat = budget.category.trim()
        if (cat.isEmpty()) return false
        return try {
            val e2eeKey = when (currentSendMode()) {
                SendMode.ENCRYPT -> E2eeSyncManager.currentGroupKey()
                SendMode.PLAINTEXT -> null
                SendMode.BLOCK -> {
                    E2eeSyncManager.heal()
                    return false
                }
            }
            // Rules budgets: authorUid (bila ada) harus == auth.uid pada create
            // maupun update — jadi selalu tulis uid penulis saat ini (bukan author lama).
            val authorUidValue = uid()
            val metadata = nonNullMap(
                Constants.Fields.BUDGET_UPDATED_AT to budget.updatedAt,
                Constants.Fields.AUTHOR_UID to authorUidValue,
                Constants.Fields.SERVER_UPDATED_AT to FieldValue.serverTimestamp()
            )
            val payload = if (e2eeKey != null) {
                val plain = JSONObject().apply {
                    put(Constants.Fields.CATEGORY, cat)
                    put(Constants.Fields.BUDGET_MONTHLY_LIMIT, budget.monthlyLimitAmount)
                    put(Constants.Fields.BUDGET_ALERT_THRESHOLD, budget.alertThresholdPercent)
                }.toString().toByteArray(Charsets.UTF_8)
                metadata + mapOf(
                    Constants.Fields.ENC to E2eeSyncManager.encryptContentForSync(
                        e2eeKey,
                        plain,
                        aadFamilyId = familyId,
                        aadCloudId = cat,
                        aadSenderUid = authorUidValue ?: "",
                        aadMsgVersion = Constants.MsgVersion.ENCRYPTED
                    ),
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.ENCRYPTED
                )
            } else {
                metadata + nonNullMap(
                    Constants.Fields.CATEGORY to cat,
                    Constants.Fields.BUDGET_MONTHLY_LIMIT to budget.monthlyLimitAmount,
                    Constants.Fields.BUDGET_ALERT_THRESHOLD to budget.alertThresholdPercent,
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.LEGACY
                )
            }
            budgetsRef().document(cat).set(payload).await()
            true
        } catch (e: Exception) {
            if (isPermissionDenied(e)) throw e
            Log.w(TAG, "Sync anggaran gagal: ${e.message}")
            onSyncFailure(e)
            false
        }
    }

    suspend fun deleteBudget(category: String) {
        val cat = category.trim()
        if (cat.isEmpty()) return
        if (canSync()) {
            val done = try {
                deleteBudgetNow(cat)
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Hapus anggaran cloud dibuang: PERMISSION_DENIED")
                    return
                }
                Log.w(TAG, "Hapus anggaran cloud gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (done) return
        }
        enqueueOp(OP_DELETE_BUDGET, JSONObject().put(Constants.Fields.CATEGORY, cat).toString())
    }

    private suspend fun deleteBudgetNow(category: String): Boolean = try {
        budgetsRef().document(category).delete().await()
        true
    } catch (e: Exception) {
        if (isPermissionDenied(e)) throw e
        Log.w(TAG, "Hapus anggaran cloud gagal: ${e.message}")
        onSyncFailure(e)
        false
    }

    /** Restore: hapus anggaran cloud yang tidak ada di backup (hanya bila backup punya daftar anggaran). */
    suspend fun deleteAbsentBudgets(keptCategories: Set<String>) {
        if (!canSync()) return
        runCatching {
            val docs = budgetsRef().get().await().documents
            docs.map { it.id }.filterNot { it in keptCategories }.forEach { id ->
                runCatching { deleteBudgetNow(id) }
            }
        }.onFailure { Log.w(TAG, "Hapus anggaran di luar backup gagal: ${it.message}") }
    }

    // ---------- FASE 3.2: tulis/hapus aturan berulang (queue-aware) ----------

    suspend fun syncRecurringRule(rule: RecurringRule) {
        if (rule.cloudId.trim().isEmpty()) return
        if (canSync()) {
            val sent = try {
                syncRecurringRuleNow(rule)
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Sync aturan berulang dibuang: PERMISSION_DENIED")
                    return
                }
                Log.w(TAG, "Sync aturan berulang gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (sent) return
        }
        enqueueOp(OP_SYNC_RECURRING, DataExporter.recurringToJson(rule).toString())
    }

    private suspend fun syncRecurringRuleNow(rule: RecurringRule): Boolean {
        val cid = rule.cloudId.trim()
        if (cid.isEmpty()) return false
        return try {
            val e2eeKey = when (currentSendMode()) {
                SendMode.ENCRYPT -> E2eeSyncManager.currentGroupKey()
                SendMode.PLAINTEXT -> null
                SendMode.BLOCK -> {
                    E2eeSyncManager.heal()
                    return false
                }
            }
            // Rules recurringRules: authorUid dipertahankan saat update; saat create
            // harus == auth.uid. rule.authorUid berasal dari cloud/lokal pembuat.
            val authorUidValue = rule.authorUid ?: uid()
            val metadata = nonNullMap(
                Constants.Fields.RECURRING_ID to cid,
                Constants.Fields.RECURRING_UPDATED_AT to rule.updatedAt,
                Constants.Fields.AUTHOR_UID to authorUidValue,
                "createdAt" to rule.createdAt,
                Constants.Fields.SERVER_UPDATED_AT to FieldValue.serverTimestamp()
            )
            val payload = if (e2eeKey != null) {
                val plain = JSONObject().apply {
                    put(Constants.Fields.CLOUD_ID, cid)
                    put(Constants.Fields.RECURRING_TITLE, rule.title)
                    put(Constants.Fields.TYPE, rule.type)
                    put(Constants.Fields.CATEGORY, rule.category)
                    put(Constants.Fields.AMOUNT, rule.amount)
                    put(Constants.Fields.RECURRING_CADENCE, rule.cadence)
                    put(Constants.Fields.RECURRING_DAY_OF_CYCLE, rule.dayOfCycle)
                    put(Constants.Fields.RECURRING_NEXT_RUN_AT, rule.nextRunAt)
                    put(Constants.Fields.RECURRING_AUTO_POST, rule.autoPost)
                    put(Constants.Fields.RECURRING_IS_ACTIVE, rule.isActive)
                    put(Constants.Fields.LOGGED_BY, rule.loggedBy)
                    put("createdAt", rule.createdAt)
                }.toString().toByteArray(Charsets.UTF_8)
                metadata + mapOf(
                    Constants.Fields.ENC to E2eeSyncManager.encryptContentForSync(
                        e2eeKey,
                        plain,
                        aadFamilyId = familyId,
                        aadCloudId = cid,
                        aadSenderUid = authorUidValue ?: "",
                        aadMsgVersion = Constants.MsgVersion.ENCRYPTED
                    ),
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.ENCRYPTED
                )
            } else {
                metadata + nonNullMap(
                    Constants.Fields.RECURRING_TITLE to rule.title,
                    Constants.Fields.TYPE to rule.type,
                    Constants.Fields.CATEGORY to rule.category,
                    Constants.Fields.AMOUNT to rule.amount,
                    Constants.Fields.RECURRING_CADENCE to rule.cadence,
                    Constants.Fields.RECURRING_DAY_OF_CYCLE to rule.dayOfCycle,
                    Constants.Fields.RECURRING_NEXT_RUN_AT to rule.nextRunAt,
                    Constants.Fields.RECURRING_AUTO_POST to rule.autoPost,
                    Constants.Fields.RECURRING_IS_ACTIVE to rule.isActive,
                    Constants.Fields.LOGGED_BY to rule.loggedBy,
                    Constants.Fields.MSG_VERSION to Constants.MsgVersion.LEGACY
                )
            }
            recurringRef().document(cid).set(payload).await()
            true
        } catch (e: Exception) {
            if (isPermissionDenied(e)) throw e
            Log.w(TAG, "Sync aturan berulang gagal: ${e.message}")
            onSyncFailure(e)
            false
        }
    }

    suspend fun deleteRecurringRule(cloudId: String) {
        val cid = cloudId.trim()
        if (cid.isEmpty()) return
        if (canSync()) {
            val done = try {
                deleteRecurringRuleNow(cid)
            } catch (e: Exception) {
                if (isPermissionDenied(e)) {
                    Log.w(TAG, "Hapus aturan berulang cloud dibuang: PERMISSION_DENIED")
                    return
                }
                Log.w(TAG, "Hapus aturan berulang cloud gagal: ${e.message}")
                onSyncFailure(e)
                false
            }
            if (done) return
        }
        enqueueOp(OP_DELETE_RECURRING, JSONObject().put(Constants.Fields.CLOUD_ID, cid).toString())
    }

    private suspend fun deleteRecurringRuleNow(cloudId: String): Boolean = try {
        recurringRef().document(cloudId).delete().await()
        true
    } catch (e: Exception) {
        if (isPermissionDenied(e)) throw e
        Log.w(TAG, "Hapus aturan berulang cloud gagal: ${e.message}")
        onSyncFailure(e)
        false
    }

    /** Restore: hapus aturan berulang cloud yang tidak ada di backup. */
    suspend fun deleteAbsentRecurringRules(keptCloudIds: Set<String>) {
        if (!canSync()) return
        runCatching {
            val docs = recurringRef().get().await().documents
            docs.map { it.id }.filterNot { it in keptCloudIds }.forEach { id ->
                runCatching { deleteRecurringRuleNow(id) }
            }
        }.onFailure { Log.w(TAG, "Hapus aturan berulang di luar backup gagal: ${it.message}") }
    }

    // ---------- Antrian pending: simpan & kuras operasi yang gagal ----------

    /** Rekonsiliasi aman: purge baris cloud-origin yang sudah tidak ada di snapshot. */
    private suspend fun reconcileMissingCloudRows(
        label: String,
        local: List<Pair<String, Long?>>,
        remoteIds: Set<String>,
        deleteById: suspend (String) -> Unit
    ) {
        try {
            val missing = missingRemoteCloudIds(local, remoteIds)
            if (missing.isEmpty()) return
            Log.i(TAG, "Rekonsiliasi $label: hapus ${missing.size} baris yang sudah tidak ada di cloud")
            for (id in missing) deleteById(id)
        } catch (e: Exception) {
            Log.w(TAG, "Rekonsiliasi $label gagal: ${e.message}")
        }
    }

    private suspend fun enqueueOp(opType: String, payload: String) {
        val opDao = pendingDao ?: return
        runCatching { opDao.insert(PendingOp(opType = opType, payload = payload)) }
            .onFailure { Log.w(TAG, "Simpan pending op gagal: ${it.message}") }
        // Bangunkan drain yang sedang tidur (P2-12: tanpa polling tiap 2 detik).
        opsSignal.trySend(Unit)
    }

    /**
     * Klasifikasi kegagalan sinkronisasi untuk indikator UI (BUG-06, audit UX):
     * OFFLINE saat koneksi putus, ERROR untuk kegagalan lainnya. Sebelumnya error
     * offline di lapisan bawah (socket/IO, "Failed to resolve", timeout) jatuh ke
     * ERROR sehingga user offline melihat label merah "Gagal sinkron" yang
     * menakutkan padahal itu kondisi normal.
     *
     * Prioritas (error nyata tidak boleh dikira offline):
     *  1) Kode Firestore EKSPLISIT non-jaringan — PERMISSION_DENIED, UNAUTHENTICATED,
     *     RESOURCE_EXHAUSTED (kuota), ABORTED, dll. → ERROR. Cek kode dulu supaya
     *     isi teks pesan yang kebetulan mirip (mis. "network") tidak menyesatkan.
     *  2) UNAVAILABLE / DEADLINE_EXCEEDED (timeout) → OFFLINE.
     *  3) Tanpa kode (exception lapisan bawah): teks offline + penyebab IOException
     *     (termasuk rantai nested cause) → OFFLINE; selain itu ERROR.
     */
    internal fun classifySyncFailure(e: Throwable): SyncStatus {
        val code = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code
        return classifySyncFailure(
            networkCode = code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE ||
                code == com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            hasExplicitCode = code != null,
            message = e.message,
            cause = e.cause
        )
    }

    /**
     * Overload murni — keputusan tanpa enum/objek Firebase. Unit test JVM tidak
     * bisa mereferensikan [FirebaseFirestoreException.Code] karena static-init-nya
     * memakai android.util.SparseArray (tidak di-mock di luar Robolectric), jadi
     * jalur test memasok hasil ekstraksi [code] sebagai boolean.
     *
     * @param networkCode true bila kode Firestore UNAVAILABLE/DEADLINE_EXCEEDED
     *   (koneksi putus / timeout).
     * @param hasExplicitCode true bila Firestore memberi kode error eksplisit.
     *   Kode non-jaringan (PERMISSION_DENIED, kuota, dll.) → ERROR, apapun teksnya.
     */
    internal fun classifySyncFailure(
        networkCode: Boolean,
        hasExplicitCode: Boolean,
        message: String?,
        cause: Throwable?
    ): SyncStatus {
        // Kode non-jaringan eksplisit → ERROR: error nyata tidak boleh dikira
        // offline walau isi teks pesan kebetulan mirip (mis. "network").
        if (hasExplicitCode && !networkCode) return SyncStatus.ERROR

        val msg = message?.lowercase() ?: ""
        if (msg.contains("offline") ||
            msg.contains("failed to resolve") ||
            msg.contains("unable to resolve") ||
            msg.contains("timed out") ||
            msg.contains("timeout") ||
            msg.contains("network") ||
            msg.contains("unreachable")
        ) {
            return SyncStatus.OFFLINE
        }

        // Firestore membungkus kegagalan socket/SSL sebagai cause — telusuri rantainya.
        var c: Throwable? = cause
        while (c != null) {
            if (c is java.io.IOException) return SyncStatus.OFFLINE
            c = c.cause
        }
        return if (networkCode) SyncStatus.OFFLINE else SyncStatus.ERROR
    }

    /** Status error untuk indikator UI: OFFLINE saat koneksi putus, ERROR lainnya. */
    private fun onSyncFailure(e: Exception) {
        _syncStatus.value = classifySyncFailure(e)
    }

    /**
     * BUG-06 lanjutan (P0): status jaringan berubah (dipanggil NetworkMonitor).
     * Jaringan hilang → OFFLINE (walau cache Firestore masih bisa memenuhi
     * snapshot — markSynced tidak boleh mengembalikan ke SYNCED). Jaringan pulih
     * → SYNCING sampai snapshot nyata mengonfirmasi (markSynced → SYNCED + event
     * pemulihan). null → perilaku lama (tanpa deteksi jaringan).
     */
    fun setNetworkAvailable(available: Boolean) {
        networkAvailable = available
        _syncStatus.value = resolveStatusOnNetworkChange(_syncStatus.value, available)
    }

    /**
     * Status indikator saat jaringan berubah (BUG-06 lanjutan) — MURNI untuk
     * unit test JVM.
     *  - Jaringan hilang → OFFLINE, apa pun status saat ini.
     *  - Jaringan pulih dari OFFLINE → SYNCING (menunggu konfirmasi snapshot).
     *  - Selain itu biarkan status berjalan (ERROR/SYNCING tidak ditimpa).
     */
    internal fun resolveStatusOnNetworkChange(current: SyncStatus, networkAvailable: Boolean): SyncStatus =
        when {
            !networkAvailable -> SyncStatus.OFFLINE
            current == SyncStatus.OFFLINE -> SyncStatus.SYNCING
            else -> current
        }

    /**
     * Status setelah snapshot listener BERHASIL — murni untuk unit test.
     * SYNCED hanya bila jaringan diketahui AKTIF; jaringan jelas mati (false)
     * → OFFLINE (snapshot dari offline cache tidak menyesatkan); null (belum
     * diketahui) → SYNCED (perilaku lama, tidak mengubah apa pun).
     */
    internal fun resolveStatusOnSyncSuccess(networkAvailable: Boolean?): SyncStatus =
        if (networkAvailable == false) SyncStatus.OFFLINE else SyncStatus.SYNCED

    /**
     * Status saat drain antrian pending AKTIF (ada op untuk di-retry) — murni
     * untuk unit test. Jaringan jelas mati → OFFLINE (retry tidak mungkin
     * sukses; menimpa SYNCING yang menyesatkan); selain itu SYNCING.
     */
    internal fun resolveStatusOnDraining(networkAvailable: Boolean?): SyncStatus =
        if (networkAvailable == false) SyncStatus.OFFLINE else SyncStatus.SYNCING

    /** Set status SYNCED + emit event pemulihan bila sebelumnya error/offline
     *  (audit #6: indikator jujur + pemberitahuan saat koneksi pulih).
     *  BUG-06 lanjutan: offline murni + cache — snapshot sukses dari cache tidak
     *  boleh menyesatkan indikator menjadi "Tersinkron". */
    private fun markSynced() {
        if (resolveStatusOnSyncSuccess(networkAvailable) == SyncStatus.OFFLINE) {
            _syncStatus.value = SyncStatus.OFFLINE
            return
        }
        if (_syncStatus.value != SyncStatus.SYNCED) {
            _recoveryEvents.tryEmit("Sinkron tersambung kembali.")
        }
        _syncStatus.value = SyncStatus.SYNCED
        // 3.8: setiap snapshot sukses = sinkron aktif → catat waktu terakhir.
        _lastSyncedAt.value = System.currentTimeMillis()
    }

    /**
     * Verifikasi keanggotaan ke SERVER saat op kena PERMISSION_DENIED (FASE 1.2).
     * Return: true = masih anggota workspace, false = sudah bukan anggota / family
     * hilang (kicked), null = tidak bisa diverifikasi (offline/gangguan) → RETRY.
     * Server read dipakai supaya cache lokal yang basi tidak menipu.
     */
    private suspend fun verifyStillMemberServer(): Boolean? {
        if (familyId.isEmpty()) return false
        val userId = uid() ?: return false
        return try {
            val famRef = db().collection(COLLECTION_FAMILIES).document(familyId)
            val famSnap = famRef.get(Source.SERVER).await()
            if (!famSnap.exists()) return false
            famRef.collection(Constants.Collections.MEMBERS).document(userId)
                .get(Source.SERVER).await().exists()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
            // PERMISSION_DENIED saat baca = memang sudah bukan anggota
            // (rules menolak baca dokumen family/member). Gangguan lain (offline,
            // UNAVAILABLE, dsb.) → null supaya op dicoba lagi nanti.
            if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                false
            } else {
                Log.w(TAG, "Verifikasi keanggotaan gagal (retry): ${e.message}")
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Verifikasi keanggotaan gagal (retry): ${e.message}")
            null
        }
    }

    /**
     * Eksekusi satu op antrian. Return true kalau op sudah TERSELESAIKAN
     * (berhasil ATAU gagal permanen yang sudah ditangani) sehingga boleh
     * dihapus/dilewati; false kalau harus di-retry nanti.
     */
    private suspend fun executeOp(op: PendingOp): Boolean {
        return try {
            val payload = JSONObject(op.payload)
            when (op.opType) {
                OP_SYNC_MESSAGE -> syncMessageNow(DataExporter.messageFromJson(payload))
                OP_DELETE_MESSAGE -> deleteMessageNow(payload.optString(Constants.Fields.CLOUD_ID))
                OP_SYNC_TRANSACTION -> syncTransactionNow(DataExporter.transactionFromJson(payload))
                OP_DELETE_TRANSACTION -> deleteTransactionNow(payload.optString(Constants.Fields.CLOUD_ID))
                OP_SYNC_BUDGET -> syncBudgetNow(DataExporter.budgetFromJson(payload))
                OP_DELETE_BUDGET -> deleteBudgetNow(payload.optString(Constants.Fields.CATEGORY))
                OP_SYNC_RECURRING -> {
                    val rule = DataExporter.recurringFromJson(payload)
                    if (DataExporter.recurringIsValid(rule)) syncRecurringRuleNow(rule) else false
                }
                OP_DELETE_RECURRING -> deleteRecurringRuleNow(payload.optString(Constants.Fields.CLOUD_ID))
                OP_CLEAR_FAMILY -> clearFamilyDataNow()
                else -> true // tipe tak dikenal → buang agar tidak macet
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // jangan telan pembatalan coroutine (logout/stop) sebagai kegagalan op
        } catch (e: Exception) {
            if (isPermissionDenied(e)) {
                // FASE 1.2: jangan buang diam-diam. Cek ke server dulu.
                when (verifyStillMemberServer()) {
                    false -> {
                        // Memang sudah dikeluarkan / workspace hilang → aman dibuang.
                        Log.w(TAG, "Pending op dibuang: PERMISSION_DENIED (bukan anggota lagi)")
                        true
                    }
                    null -> {
                        // Tidak bisa diverifikasi (offline) → pertahankan & retry.
                        Log.w(TAG, "Pending op PERMISSION_DENIED belum bisa diverifikasi — retry")
                        false
                    }
                    true -> {
                        // Masih anggota tapi ditolak rules (mis. batas edit 24 jam):
                        // tandai FAILED_PERM agar tidak retry selamanya & tidak
                        // memblokir op lain; beri tahu user (snackbar, throttled).
                        Log.w(TAG, "Pending op gagal permanen (PERMISSION_DENIED, masih anggota): ${op.opType}")
                        runCatching {
                            pendingDao?.updateStatus(
                                op.id,
                                PendingOp.STATUS_FAILED_PERM,
                                op.attemptCount + 1,
                                "PERMISSION_DENIED"
                            )
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastPermFailureNoticeAt > PERM_FAILURE_NOTICE_THROTTLE_MS) {
                            lastPermFailureNoticeAt = now
                            _recoveryEvents.tryEmit(
                                "Sebagian perubahan gagal disinkronkan (ditolak server)."
                            )
                        }
                        true
                    }
                }
            } else {
                Log.w(TAG, "Eksekusi pending op gagal: ${e.message}")
                // Catat percobaan (best-effort) — tidak mengubah status PENDING.
                runCatching {
                    pendingDao?.recordAttempt(
                        op.id,
                        op.attemptCount + 1,
                        e.javaClass.simpleName
                    )
                }
                false
            }
        }
    }

    /**
     * Kuras antrian pending selama workspace aktif. Backoff eksponensial saat ada
     * op gagal (1s → 2s → ... → 32s). Saat antrian kosong, drain TIDAK polling —
     * ia tidur di [opsSignal] sampai ada op baru (atau scope dibatalkan saat logout).
     * Berhenti otomatis saat logout (familyId kosong).
     */
    private fun startPendingDrain() {
        scope.launch {
            var backoffMs = MIN_RETRY_DELAY_MS
            while (familyId.isNotEmpty()) {
                val opDao = pendingDao ?: return@launch
                // Hanya op PENDING — FAILED_PERM dilewati agar tidak head-of-line.
                val ops = opDao.getPending()
                if (ops.isEmpty()) {
                    backoffMs = MIN_RETRY_DELAY_MS
                    // BUG-06 lanjutan: antrian kosong ≠ sinkron — kalau jaringan
                    // jelas mati, indikator tetap OFFLINE (bukan SYNCED palsu).
                    _syncStatus.value = resolveStatusOnSyncSuccess(networkAvailable)
                    opsSignal.receive()
                    continue
                }                    // BUG-06 lanjutan: dengan jaringan jelas mati, retry tidak
                    // akan sukses — tampilkan OFFLINE, bukan SYNCING yang
                    // menyesatkan (reviewer).
                    _syncStatus.value = resolveStatusOnDraining(networkAvailable)
                    var failed = false
                    for (op in ops) {
                    if (familyId.isEmpty()) return@launch
                    if (executeOp(op)) {
                        opDao.deleteById(op.id)
                    } else {
                        failed = true
                        break
                    }
                }
                if (failed) {
                    // r1.9: sinyal ops (mis. grup key baru siap) membangunkan retry
                    // lebih cepat dari backoff maksimum — tidak menunggu 32 detik.
                    kotlinx.coroutines.withTimeoutOrNull(backoffMs) { opsSignal.receive() }
                    backoffMs = (backoffMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                } else {
                    backoffMs = MIN_RETRY_DELAY_MS
                }
            }
        }
    }

}

/**
 * SATU definisi "penulis terakhir menang" (audit r1.6.0) — dipakai BERSAMA oleh
 * merge listener ([FirestoreSyncManager.cloudIsNewer]) dan dedupe tampilan
 * ([com.startupmini.nyachat.data.repository.dedupeByCloudId] di FinanceRepository)
 * supaya duplikat cloudId yang sama TIDAK dipilih pemenang berbeda oleh dua
 * jalur itu.
 *
 * Urutan prioritas: serverUpdatedAt (imun selisih jam perangkat) → waktu
 * efektif (editedAt ?: timestamp) → seri.
 *
 * Return: 1 = a lebih baru, -1 = b lebih baru, 0 = seri. Murni & deterministik.
 */
internal fun lastWriterCompare(
    aServerUpdatedAt: Long?,
    aEditedAt: Long?,
    aTimestamp: Long,
    bServerUpdatedAt: Long?,
    bEditedAt: Long?,
    bTimestamp: Long
): Int {
    val aEffective = aEditedAt ?: aTimestamp
    val bEffective = bEditedAt ?: bTimestamp
    return if (aServerUpdatedAt != null && bServerUpdatedAt != null &&
        aServerUpdatedAt != bServerUpdatedAt
    ) {
        aServerUpdatedAt.compareTo(bServerUpdatedAt)
    } else {
        aEffective.compareTo(bEffective)
    }
}

/**
 * Rekonsiliasi snapshot awal (r1.8) — cloudId lokal yang TIDAK ada lagi di
 * snapshot cloud penuh. Hanya baris yang pernah berasal dari cloud
 * (`serverUpdatedAt != null`) yang dianggap terhapus di perangkat lain; baris
 * buatan lokal yang belum/tidak pernah tersinkron (serverUpdatedAt null) tidak
 * pernah dibuang.
 */
internal fun missingRemoteCloudIds(
    local: List<Pair<String, Long?>>,
    remoteIds: Set<String>
): List<String> = local
    .filter { (id, serverUpdatedAt) ->
        id.isNotBlank() && serverUpdatedAt != null && id !in remoteIds
    }
    .map { it.first }
