package com.startupmini.nyachat.data.remote

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.backup.BackupCrypto
import com.startupmini.nyachat.data.crypto.WorkspaceCrypto
import com.startupmini.nyachat.data.local.SecureStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.security.KeyFactory
import java.util.concurrent.atomic.AtomicLong
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * r1.7.0 — Siklus hidup kunci E2EE per workspace.
 *
 * Model (terinspirasi Signal, disederhanakan untuk keluarga):
 *  - Setiap perangkat punya keypair EC P-256 (private key di SecureStorage /
 *    Android Keystore; public key ditulis ke member doc Firestore).
 *  - Workspace punya SATU grup key AES-256 (dibuat device OWNER saat marker
 *    `families/{PIN}/e2ee/e2ee` pertama kali dibuat). Grup key di-wrap
 *    (EciesWrap) ke tiap perangkat & disimpan di `families/{PIN}/e2eeKeys/{uid}`.
 *  - Pemilik kunci = siapapun yang punya grup key → bisa meng-wrap untuk member
 *    baru yang sudah mempublikasikan public key-nya (self-heal berkala).
 *
 * Alur aktivasi (migrasi deterministic):
 *  1. Owner membuka app → keypair dibuat, public key di-sync ke member doc.
 *  2. Owner melihat marker belum ada → klaim marker dulu via `create()`, BARU
 *     generate grup key + wrap untuk semua member (M1: atomic, tidak ada kunci
 *     lokal yang terbuang kalau marker ternyata sudah dibuat owner lain).
 *  3. Member membuka app → keypair + public key di-sync → marker sudah ada →
 *     ambil wrap-nya sendiri (`e2eeKeys/{uid}`) → unwrap dengan private key.
 *  4. Setelah ini, FirestoreSyncManager mengenkripsi semua tulis baru
 *     (messages & transactions) dan mendekripsi saat merge (Room tetap polos).
 *
 * Pemulihan perangkat (r1.7.1): wrap `e2eeKeys/{uid}` membawa `e2eeKeyVersion`
 * (versi pubkey saat di-wrap). Self-heal me-REWRAP setiap kali versi pubkey
 * member lebih baru dari versi di wrap — menutup kasus reinstall/perangkat
 * baru. Bila unwrap gagal (H1: wrap corrupt/tampered), keypair LOKAL diputar
 * paksa (pubkey baru + versi naik) satu kali per sesi → self-heal rewrap.
 *
 * Rotasi (H2): [rotateGroupKey] mengganti grup key, menaikkan `keyEpoch` marker,
 * dan me-wrap ulang ke semua member. **Panggil setelah member dihapus/dikeluarkan**
 * agar mantan member tidak bisa mendekripsi pesan baru.
 *
 * Tidak ada kunci = pesan lama plaintext tetap terbaca; hanya pesan BARU
 * setelah aktivasi yang terenkripsi & ephemeral (lihat Constants.MsgVersion).
 *
 * BATASAN (dokumentasi): SATU slot wrap per member → hanya perangkat terbaru
 * yang bisa re-fetch wrap (perangkat lain memakai grup key dari cache lokal).
 * Kasus fatal: SEMUA perangkat ter-wipe → grup key hilang permanen (butuh
 * fitur rotate key — sekarang tersedia via [rotateGroupKey]).
 */
object E2eeSyncManager {

    private const val TAG = "E2eeSync"
    private const val MARKER_DOC = "e2ee"
    /** Jeda self-heal: cek member baru/public key baru untuk di-wrap. */
    private const val HEAL_INTERVAL_MS = 60_000L
    /** FASE 2.2: ID perangkat persisten (SecureStorage, tidak ikut dihapus clearLocalKeys). */
    private const val DEVICE_ID_KEY = "e2ee_device_id"
    private const val DEVICE_ID_RE_PATTERN = "^[A-Za-z0-9_-]{8,64}$"
    private const val DEVICE_TOUCH_INTERVAL_MS = 10 * 60 * 1000L

    /** Field marker/watch doc (lokal di file ini — Constants sengaja tidak diubah). */
    private const val KEY_EPOCH_FIELD = "keyEpoch"
    private const val MARKER_OWNER_FIELD = "ownerUid"
    private const val AWAIT_TIMEOUT_MS = 5_000L
    private const val AWAIT_POLL_MS = 100L

    @Volatile private var familyId: String = ""
    @Volatile private var appContext: Context? = null
    @Volatile private var activeRole: String = Constants.Roles.MEMBER
    @Volatile private var markerActive = false
    @Volatile private var groupKeyBytes: ByteArray? = null
    @Volatile private var markerListener: ListenerRegistration? = null
    @Volatile private var keyEpochCache = 0L
    @Volatile private var deviceIdCache = ""
    @Volatile private var lastDeviceTouchAt = 0L

    // r1.9 (perbaikan sync): epoch grup key yang TERSIMPAN bersama kunci lokal.
    // Sebelumnya hanya byte kunci yang di-cache tanpa epoch, sehingga perangkat
    // yang ketinggalan rotasi (offline saat owner rotateGroupKey) terus memakai
    // kunci lama setelah restart — pesan/transaksi baru gagal didekripsi & data
    // tampak tidak sinkron. -1 = belum diketahui.
    @Volatile private var cachedGroupKeyEpoch = -1L
    // Listener reaktif: wrap milik sendiri (anggota baru langsung menerima kunci),
    // perubahan pubkey anggota (owner langsung me-wrap), perubahan daftar perangkat.
    @Volatile private var ownWrapListener: ListenerRegistration? = null
    @Volatile private var ownDeviceWrapListener: ListenerRegistration? = null
    @Volatile private var memberKeysListener: ListenerRegistration? = null
    @Volatile private var deviceKeysListener: ListenerRegistration? = null
    @Volatile private var lastMemberKeysSig: String? = null
    @Volatile private var lastDeviceKeysSig: String? = null
    private val healMutex = Mutex()
    private val ownWrapFetchInProgress = AtomicBoolean(false)
    private val lastKeyRefreshAt = AtomicLong(0L)

    /** H1: rotasi paksa keypair hanya sekali per sesi (anti-loop self-heal). */
    private val forcedRotationDone = AtomicBoolean(false)
    /** M1: CAS mencegah dua aktivasi bersamaan dalam satu proses. */
    private val activationInProgress = AtomicBoolean(false)

    /** M9: status aktivasi yang bisa ditanyakan UI sebelum mengirim pesan. */
    enum class ActivationState { UNKNOWN, ACTIVE, INACTIVE }

    @Volatile var activationState: ActivationState = ActivationState.UNKNOWN
        private set

    /** H2: epoch marker terakhir yang sudah diproses perangkat ini. Dipakai
     *  listener marker untuk mendeteksi rotasi grup key oleh owner. */
    @Volatile private var lastSeenEpoch: Long = -1L

    /** r1.7.1: status E2EE untuk UI (banner "mempersiapkan enkripsi" & gating
     *  kirim). Dipublikasikan tiap perubahan marker/kunci (start/heal/stop). */
    data class E2eeStatus(val active: Boolean = false, val ready: Boolean = false)
    private val _status = MutableStateFlow(E2eeStatus())
    val status: StateFlow<E2eeStatus> = _status.asStateFlow()

    @Volatile private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ======================= Status publik =======================

    /** Grup key workspace aktif (null sebelum aktivasi / belum bisa di-unwrap). */
    fun currentGroupKey(): ByteArray? = groupKeyBytes

    /** Marker E2EE sudah ada di server (workspace sudah "terenkripsi"). */
    fun isActive(): Boolean = when (activationState) {
        ActivationState.ACTIVE -> true
        ActivationState.INACTIVE -> false
        ActivationState.UNKNOWN -> markerActive // fallback saat status belum selesai di-resolve
    }

    /** Siap enkripsi/dekripsi: marker aktif DAN grup key tersedia lokal. */
    fun isReady(): Boolean = markerActive && groupKeyBytes != null

    /** Epoch kunci saat ini (naik setiap [rotateGroupKey]). */
    fun currentKeyEpoch(): Long = keyEpochCache

    /**
     * M9: tunggu sebentar (maks ~5 detik, polling 100ms) sampai pembacaan marker
     * selesai. Dipakai UI untuk gating kirim saat app baru dibuka.
     */
    suspend fun awaitActivationState(): ActivationState {
        if (familyId.isEmpty()) return activationState
        var waited = 0L
        while (activationState == ActivationState.UNKNOWN && waited < AWAIT_TIMEOUT_MS) {
            delay(AWAIT_POLL_MS)
            waited += AWAIT_POLL_MS
            runCatching {
                val snap = markerRef().get().await()
                if (snap.exists()) {
                    markerActive = true
                    activationState = ActivationState.ACTIVE
                    keyEpochCache = snap.getLong(KEY_EPOCH_FIELD) ?: 0L
                } else if (activeRole != Constants.Roles.OWNER) {
                    activationState = ActivationState.INACTIVE
                }
            }.onFailure { Log.w(TAG, "awaitActivationState gagal: ${it.message}") }
        }
        return activationState
    }

    // ======================= Start / stop =======================

    /** Mulai siklus kunci untuk workspace [pin]. Dipanggil SyncLifecycle. */
    suspend fun start(context: Context, pin: String, role: String) {
        stop()
        familyId = pin
        activeRole = role
        appContext = context.applicationContext
        activationState = ActivationState.UNKNOWN
        lastSeenEpoch = -1L
        // r1.9 (perbaikan sync): tiap langkah jaringan dibungkus runCatching
        // SENDIRI-SENDIRI. Sebelumnya satu kegagalan (mis. offline saat marker/
        // pubkey sync) membatalkan seluruh start — listener kunci & self-heal
        // tidak pernah terpasang sehingga E2EE macet permanen sampai app dibuka
        // ulang. Sekarang listener selalu terpasang & periodic heal mencoba lagi.
        val pub = runCatching { ensureKeyPair() }.getOrElse { e ->
            Log.w(TAG, "Siapkan keypair gagal: ${e.message}")
            ""
        }
        if (pub.isNotBlank()) {
            // 1) Publikasikan public key & daftarkan perangkat ini.
            runCatching { syncPubKeyToMemberDoc(pub) }
                .onFailure { Log.w(TAG, "Sync pubkey gagal: ${it.message}") }
            runCatching { registerDevice(pub) }
                .onFailure { Log.w(TAG, "Registrasi perangkat gagal: ${it.message}") }
        }
        // 2) Grup key lokal (kalau sudah pernah disimpan).
        runCatching { loadGroupKey() }
            .onFailure { Log.w(TAG, "Muat grup key lokal gagal: ${it.message}") }
        // 3) Marker: aktifkan bila OWNER; kalau sudah aktif → ambil kunci.
        runCatching { ensureActivation() }
            .onFailure { Log.w(TAG, "Baca marker E2EE gagal: ${it.message}") }
        runCatching {
            if (markerActive && isGroupKeyStale(
                    groupKeyBytes != null, cachedGroupKeyEpoch, keyEpochCache
                )
            ) {
                fetchAndUnwrapGroupKey()
            }
        }.onFailure { Log.w(TAG, "Ambil grup key gagal: ${it.message}") }
        // 4) Wrap untuk member yang belum punya (termasuk diri sendiri bila baru).
        runCatching { healMutex.withLock { selfHealWraps() } }
            .onFailure { Log.w(TAG, "Self-heal wrap gagal: ${it.message}") }
        notifyReady()
        publishStatus()
        // 5) Pemantau realtime + self-heal berkala — SELALU dipasang.
        runCatching { listenForActivation() }
            .onFailure { Log.w(TAG, "Pasang listener marker gagal: ${it.message}") }
        runCatching { listenForOwnWrap() }
            .onFailure { Log.w(TAG, "Pasang listener wrap gagal: ${it.message}") }
        if (activeRole == Constants.Roles.OWNER) {
            runCatching { listenForMemberKeyChanges() }
                .onFailure { Log.w(TAG, "Pasang listener kunci anggota gagal: ${it.message}") }
        }
        startPeriodicHeal()
    }

    /** Hentikan semua aktivitas E2EE (saat logout / ganti workspace). */
    fun stop() {
        markerListener?.remove(); markerListener = null
        ownWrapListener?.remove(); ownWrapListener = null
        ownDeviceWrapListener?.remove(); ownDeviceWrapListener = null
        memberKeysListener?.remove(); memberKeysListener = null
        deviceKeysListener?.remove(); deviceKeysListener = null
        lastMemberKeysSig = null
        lastDeviceKeysSig = null
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        familyId = ""
        activeRole = Constants.Roles.MEMBER
        appContext = null
        markerActive = false
        // L8: hapus jejak grup key dari memori, bukan cuma null-kan referensi.
        groupKeyBytes?.fill(0)
        groupKeyBytes = null
        cachedGroupKeyEpoch = -1L
        keyEpochCache = 0L
        lastKeyRefreshAt.set(0L)
        activationState = ActivationState.UNKNOWN
        forcedRotationDone.set(false)
        activationInProgress.set(false)
        _status.value = E2eeStatus()
    }

    /**
     * Hapus kunci E2EE lokal (keypair + grup key cache) milik workspace [pin].
     * Dipanggil saat keluar/di-kick/ganti workspace agar perangkat tidak menyimpan
     * material kunci workspace yang sudah tidak diikuti — mencegah pemakaian ulang
     * cache lama dan mengurangi jejak rahasia di perangkat. Aman dipanggil kapan pun
     * (idempoten; tidak bergantung pada state aktif).
     */
    fun clearLocalKeys(context: Context, pin: String) {
        if (pin.isBlank()) return
        // L8: zero-kan dulu grup key yang masih di-cache.
        groupKeyBytes?.fill(0)
        groupKeyBytes = null
        cachedGroupKeyEpoch = -1L
        secretKeyNamesFor(pin).forEach { SecureStorage.deleteSecret(context, it) }
        _status.value = E2eeStatus(active = markerActive, ready = false)
    }

    internal fun safePinFor(pin: String): String = pin.replace(Regex("[^A-Za-z0-9_-]"), "_")

    internal fun secretKeyNamesFor(pin: String): List<String> {
        val safePin = safePinFor(pin)
        return listOf(
            "e2ee_priv_$safePin", "e2ee_pub_$safePin", "e2ee_group_$safePin",
            "e2ee_group_epoch_$safePin"
        )
    }

    /** r1.9: kunci lokal dianggap basi bila belum ada ATAU epoch-nya beda dari marker. */
    internal fun isGroupKeyStale(hasKey: Boolean, cachedEpoch: Long, markerEpoch: Long): Boolean =
        !hasKey || cachedEpoch != markerEpoch

    /**
     * Self-heal sekali jalan (dipanggil dari start & marker listener): pastikan
     * setiap member yang sudah punya public key punya wrap grup key, dan jika
     * grup key belum ada tapi marker sudah aktif → ambil dari wrap sendiri.
     *
     * [healWithContextAad] menulis wrap baru dengan [WorkspaceCrypto.contextAad]
     * (format ber-flag); [heal()] memakai wrap legacy tanpa AAD → perangkat
     * versi lama tetap bisa membuka.
     */
    suspend fun heal() = healInternal(null, null)

    /** Varian self-heal yang menulis wrap dengan AAD konteks (L1).
     *  [heal()] tetap memakai format legacy untuk kompatibilitas. */
    suspend fun healWithContextAad(aadFamilyId: String, aadEpoch: Long) =
        healInternal(aadFamilyId, aadEpoch)

    private suspend fun healInternal(aadFamilyId: String?, aadEpoch: Long?) {
        if (familyId.isEmpty()) return
        healMutex.withLock {
            runCatching {
                ensureActivation()
                if (markerActive && isGroupKeyStale(
                        groupKeyBytes != null, cachedGroupKeyEpoch, keyEpochCache
                    )
                ) {
                    fetchAndUnwrapGroupKey()
                }
                selfHealWraps(aadFamilyId, aadEpoch)
                notifyReady()
                publishStatus()
            }.onFailure { Log.w(TAG, "E2EE heal gagal: ${it.message}") }
        }
    }

    /** Wrap grup key untuk member baru (dipanggil MembershipManager.approveJoin).
     *  Parameter AAD opsional — default null menjaga kompatibilitas wrap lama. */
    suspend fun wrapForNewMember(
        uid: String,
        aadFamilyId: String? = null,
        aadEpoch: Long? = null
    ) {
        if (familyId.isEmpty() || !markerActive || groupKeyBytes == null) return
        runCatching {
            val memberDoc = membersRef().document(uid).get().await()
            val pub = memberDoc.getString(Constants.Fields.E2EE_PUB_KEY)
            val memberVersion = memberDoc.getLong(Constants.Fields.E2EE_KEY_VERSION)
            if (pub != null) {
                val wrapSnap = e2eeKeysRef().document(uid).get().await()
                if (!wrapSnap.exists() || needsRewrap(
                        wrapSnap.getLong(Constants.Fields.E2EE_KEY_VERSION), memberVersion
                    )
                ) {
                    writeWrap(uid, pub, memberVersion ?: 0L, aadFamilyId, aadEpoch)
                }
            }
            // FASE 2.2: wrap per-perangkat (semua perangkat terdaftar member).
            val devicesSnap = runCatching {
                devicesRef().whereEqualTo(Constants.Fields.UID, uid).get().await()
            }.getOrNull()
            devicesSnap?.documents?.forEach { devDoc ->
                val devId = devDoc.getString("deviceId")?.takeIf { it.isNotBlank() } ?: return@forEach
                val devPub = devDoc.getString(Constants.Fields.E2EE_PUB_KEY)?.takeIf { it.isNotBlank() } ?: return@forEach
                val devVersion = devDoc.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L
                val keyId = "${uid}_$devId"
                val wrapSnap = e2eeKeysRef().document(keyId).get().await()
                if (!wrapSnap.exists() || needsRewrap(
                        wrapSnap.getLong(Constants.Fields.E2EE_KEY_VERSION), devVersion
                    )
                ) {
                    writeDeviceWrap(uid, devId, devPub, devVersion, aadFamilyId, aadEpoch)
                }
            }
        }.onFailure { Log.w(TAG, "wrapForNewMember gagal: ${it.message}") }
    }

    /** L1: enkripsi konten dengan AAD bila keempat ID diberikan; otherwise legacy
     *  (aad = null) supaya ciphertext lama & caller lama tetap kompatibel. */
    fun encryptContentForSync(
        groupKey: ByteArray,
        plaintext: ByteArray,
        aadFamilyId: String? = null,
        aadCloudId: String? = null,
        aadSenderUid: String? = null,
        aadMsgVersion: Int? = null
    ): String = WorkspaceCrypto.encryptContent(groupKey, plaintext, contentAadOrNull(
        aadFamilyId, aadCloudId, aadSenderUid, aadMsgVersion
    ))

    /** Pasangan dekripsi dari [encryptContentForSync] (legacy fallback otomatis). */
    fun decryptContentForSync(
        groupKey: ByteArray,
        enc: String,
        aadFamilyId: String? = null,
        aadCloudId: String? = null,
        aadSenderUid: String? = null,
        aadMsgVersion: Int? = null
    ): ByteArray? = WorkspaceCrypto.decryptContent(groupKey, enc, contentAadOrNull(
        aadFamilyId, aadCloudId, aadSenderUid, aadMsgVersion
    ))

    private fun contentAadOrNull(
        familyId: String?,
        cloudId: String?,
        senderUid: String?,
        msgVersion: Int?
    ): ByteArray? = if (familyId != null && cloudId != null && senderUid != null) {
        WorkspaceCrypto.contentAad(familyId, cloudId, senderUid, msgVersion ?: 0)
    } else null

    // ======================= Aktivasi & pengambilan kunci =======================

    /** Kalau marker sudah ada di server (dibuat owner) → tandai aktif. Semua
     *  peran membaca marker (tidak hanya owner) supaya keputusan "workspace
     *  terenkripsi" segera akurat — menutup race di start: member tidak boleh
     *  mengirim plaintext hanya karena marker listener belum menembak.
     *
     *  M1: kalau marker ADA (milik siapa pun), cukup muat kunci lokal — JANGAN
     *  pernah generate grup key baru di sini. */
    private suspend fun ensureActivation() {
        if (markerActive) return
        val snap = markerRef().get().await()
        if (snap.exists()) {
            markerActive = true
            activationState = ActivationState.ACTIVE
            keyEpochCache = snap.getLong(KEY_EPOCH_FIELD) ?: 0L
            lastSeenEpoch = keyEpochCache
            loadGroupKey()
            return
        }
        if (activeRole != Constants.Roles.OWNER) {
            activationState = ActivationState.INACTIVE
            return
        }
        activateNow()
    }

    /** OWNER mengklaim marker dulu dengan `create()` (atomik). Hanya setelah
     *  klaim BERHASIL grup key dibuat/disimpan. Kalau create gagal karena marker
     *  sudah ada (owner lain / race), marker dibaca ulang & kunci lokal dipakai. */
    private suspend fun activateNow() {
        if (!activationInProgress.compareAndSet(false, true)) {
            // Aktivasi lain di proses ini sedang berjalan — sinkronkan dari marker.
            runCatching {
                val snap = markerRef().get().await()
                if (snap.exists()) {
                    markerActive = true
                    activationState = ActivationState.ACTIVE
                    keyEpochCache = snap.getLong(KEY_EPOCH_FIELD) ?: 0L
                    lastSeenEpoch = keyEpochCache
                    loadGroupKey()
                }
            }
            return
        }
        try {
            val owner = uid() ?: return
            val marker = hashMapOf<String, Any>(
                Constants.Fields.E2EE_ACTIVATED to FieldValue.serverTimestamp(),
                MARKER_OWNER_FIELD to owner,
                KEY_EPOCH_FIELD to 0L
            )
            // Firebase Android SDK tidak punya DocumentReference.create() —
            // klaim atomik memakai transaksi: tulis HANYA bila marker belum ada.
            val claimed = runCatching {
                db().runTransaction { txn ->
                    if (!txn.get(markerRef()).exists()) txn.set(markerRef(), marker)
                }.await()
                true
            }.isSuccess
            if (!claimed) {
                // Baca ULANG marker setelah create gagal — jangan asumsikan kita owner.
                val snap = runCatching { markerRef().get().await() }.getOrNull()
                if (snap != null && snap.exists()) {
                    markerActive = true
                    activationState = ActivationState.ACTIVE
                    keyEpochCache = snap.getLong(KEY_EPOCH_FIELD) ?: 0L
                    loadGroupKey() // marker milik pihak lain → pakai kunci yang sudah ada
                } // baca gagal (offline) → biarkan UNKNOWN, dicoba lagi self-heal berikutnya
                return
            }
            // Claim sukses → BARU sekarang buat & simpan grup key workspace.
            val groupKey = WorkspaceCrypto.generateGroupKey()
            keyEpochCache = 0L
            lastSeenEpoch = 0L
            storeGroupKey(groupKey, 0L)
            groupKey.fill(0)
            markerActive = true
            activationState = ActivationState.ACTIVE
            Log.d(TAG, "E2EE diaktifkan untuk workspace (marker dibuat owner)")
        } finally {
            activationInProgress.set(false)
        }
    }

    /**
     * FASE 2.2: ambil wrap grup key milik PERANGKAT ini (`e2eeKeys/{uid}_{deviceId}`)
     * lebih dulu, lalu fallback ke wrap legacy `e2eeKeys/{uid}` untuk migrasi.
     */
    private suspend fun fetchAndUnwrapGroupKey() {
        val myUid = uid() ?: return
        val priv = loadPrivateKey() ?: return
        val deviceId = currentDeviceId()
        val keyIds = buildList {
            if (deviceId.isNotEmpty()) add("${myUid}_$deviceId")
            add(myUid)
        }
        var key: ByteArray? = null
        var foundAnyWrap = false
        for (keyId in keyIds) {
            val wrapSnap = runCatching { e2eeKeysRef().document(keyId).get().await() }.getOrNull()
                ?: continue
            val wrapped = wrapSnap.getString(Constants.Fields.E2EE_KEY_BYTES) ?: continue
            foundAnyWrap = true
            // AAD untuk wrap format baru diambil dari epoch yang TERSIMPAN DI WRAP
            // (bukan marker) → tidak ada race saat owner menaikkan epoch saat rotasi.
            val wrapEpoch = wrapSnap.getLong(KEY_EPOCH_FIELD)
            val aad = wrapEpoch?.let { WorkspaceCrypto.contextAad(familyId, keyId, it) }
            val candidate = runCatching { WorkspaceCrypto.unwrapGroupKey(wrapped, priv, aad) }.getOrNull()
            if (candidate != null) {
                key = candidate
                break
            }
        }
        if (key == null) {
            if (foundAnyWrap) {
                // H1: wrap ADA tapi tidak bisa dibuka (corrupt/tampered/keypair lama).
                // Putar paksa keypair LOKAL sekali per sesi → pubkey baru + versi naik →
                // self-heal owner me-REWRAP. Guard mencegah loop tak berujung.
                Log.w(TAG, "Grup key gagal dibuka — rotasi paksa keypair untuk memicu rewrap")
                if (forcedRotationDone.compareAndSet(false, true)) forceKeyPairRotation()
            } else {
                // Belum ada wrap untuk perangkat ini (mis. anggota baru menunggu owner).
                // JANGAN rotasi keypair — cukup tunggu wrap listener / self-heal owner.
                Log.d(TAG, "Wrap grup key belum tersedia — menunggu owner mengirim kunci")
            }
            return
        }
        storeGroupKey(key, keyEpochCache)
        key.fill(0)
        Log.d(TAG, "Grup key workspace diterima & dibuka (epoch=$cachedGroupKeyEpoch)")
    }

    /**
     * H1: hasilkan keypair BARU, simpan di SecureStorage, publikasikan pubkey
     * dengan `e2eeKeyVersion = versi lama + 1` ke member doc, hapus wrap stale,
     * lalu (bila grup key tersedia) segera tulis ulang wrap sendiri.
     * Dipanggil otomatis oleh [fetchAndUnwrapGroupKey] pada kegagalan unwrap,
     * atau bisa dipanggil manual oleh caller yang mendeteksi kompromi kunci.
     * @return public key baru (Base64), atau "" bila konteks tidak tersedia.
     */
    suspend fun forceKeyPairRotation(): String {
        val ctx = appContext ?: return ""
        val kp = WorkspaceCrypto.generateKeyPair()
        val newPub = WorkspaceCrypto.publicKeyBase64(kp.public)
        val privEncoded = kp.private.encoded
        try {
            SecureStorage.putSecretAsync(ctx, privKeyKey(), BackupCrypto.encodeBase64(privEncoded))
        } finally {
            privEncoded.fill(0)
        }
        SecureStorage.putSecretAsync(ctx, pubKeyKey(), newPub)
        val myUid = uid() ?: return newPub
        val deviceId = currentDeviceId()
        // Rules kini mengizinkan owner/self menghapus wrap miliknya sendiri.
        runCatching { e2eeKeysRef().document(myUid).delete().await() }
            .onFailure { Log.w(TAG, "Gagal hapus wrap stale: ${it.message}") }
        if (deviceId.isNotEmpty()) {
            runCatching { e2eeKeysRef().document("${myUid}_$deviceId").delete().await() }
                .onFailure { Log.w(TAG, "Gagal hapus wrap perangkat stale: ${it.message}") }
        }
        // force = true → lewati early-return "pubkey sama" yang dulu membuat
        // DoS permanen; increment(1) = versi lama + 1 secara atomik.
        syncPubKeyToMemberDoc(newPub, force = true)
        val memberSnap = runCatching { membersRef().document(myUid).get().await() }.getOrNull()
        val version = memberSnap?.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L
        runCatching { registerDevice(newPub, versionOverride = version) }
            .onFailure { Log.w(TAG, "Gagal registrasi ulang perangkat: ${it.message}") }
        groupKeyBytes?.let { gk ->
            runCatching {
                e2eeKeysRef().document(myUid).set(mapOf(
                    Constants.Fields.E2EE_KEY_BYTES to WorkspaceCrypto.wrapGroupKey(gk, newPub),
                    Constants.Fields.E2EE_KEY_VERSION to version
                )).await()
            }.onFailure { Log.w(TAG, "Gagal tulis ulang wrap sendiri: ${it.message}") }
            if (deviceId.isNotEmpty()) {
                runCatching {
                    e2eeKeysRef().document("${myUid}_$deviceId").set(mapOf(
                        Constants.Fields.UID to myUid,
                        "deviceId" to deviceId,
                        Constants.Fields.E2EE_KEY_BYTES to WorkspaceCrypto.wrapGroupKey(gk, newPub),
                        Constants.Fields.E2EE_KEY_VERSION to version
                    )).await()
                }.onFailure { Log.w(TAG, "Gagal tulis ulang wrap perangkat: ${it.message}") }
            }
        }
        return newPub
    }

    /**
     * H2: rotasi grup key workspace — OWNER saja. Grup key baru dibuat,
     * `keyEpoch` marker dinaikkan (dibaca dulu), lalu wrap baru ditulis ke
     * semua member yang punya public key dengan `e2eeKeyVersion` yang cocok.
     *
     * CATATAN UNTUK CALLER: panggil ini setelah member dihapus/dikeluarkan
     * (member removal) agar mantan member tidak bisa membaca pesan baru.
     *
     * @return true bila rotasi berhasil, false bila bukan owner / gagal.
     */
    suspend fun rotateGroupKey(): Boolean {
        if (activeRole != Constants.Roles.OWNER || familyId.isEmpty()) return false
        return runCatching {
            val snap = markerRef().get().await()
            if (!snap.exists()) return@runCatching false
            val newEpoch = (snap.getLong(KEY_EPOCH_FIELD) ?: 0L) + 1L
            val newKey = WorkspaceCrypto.generateGroupKey()
            val docs = membersRef().get().await()
            // Audit H2 (race): TULIS SEMUA WRAP DULU, baru naikkan keyEpoch.
            // Kalau epoch dinaikkan lebih dulu, listener perangkat lain bisa
            // membaca wrap lama & menyimpan grup key lama — rotasi gagal total.
            for (doc in docs.documents) {
                val pub = doc.getString(Constants.Fields.E2EE_PUB_KEY) ?: continue
                val version = doc.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L
                // Format legacy sengaja dipertahankan → perangkat lama tetap
                // bisa unwrap. AAD (bila diinginkan) lewat selfHealWraps/
                // wrapForNewMember dengan `aadFamilyId`, bukan di sini.
                val wrapped = WorkspaceCrypto.wrapGroupKey(newKey, pub)
                e2eeKeysRef().document(doc.id).set(mapOf(
                    Constants.Fields.E2EE_KEY_BYTES to wrapped,
                    Constants.Fields.E2EE_KEY_VERSION to version
                )).await()
            }
            // FASE 2.2: tulis ulang wrap untuk SEMUA perangkat terdaftar sebelum
            // epoch dinaikkan (perangkat aktif berikutnya membaca wrap perangkat).
            runCatching {
                val devices = devicesRef().get().await()
                for (devDoc in devices.documents) {
                    val memberUid = devDoc.getString(Constants.Fields.UID)?.takeIf { it.isNotBlank() } ?: continue
                    val devId = devDoc.getString("deviceId")?.takeIf { it.isNotBlank() } ?: continue
                    val devPub = devDoc.getString(Constants.Fields.E2EE_PUB_KEY)?.takeIf { it.isNotBlank() } ?: continue
                    val devVersion = devDoc.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L
                    val keyId = "${memberUid}_$devId"
                    val wrappedDev = WorkspaceCrypto.wrapGroupKey(newKey, devPub)
                    e2eeKeysRef().document(keyId).set(mapOf(
                        Constants.Fields.UID to memberUid,
                        "deviceId" to devId,
                        Constants.Fields.E2EE_KEY_BYTES to wrappedDev,
                        Constants.Fields.E2EE_KEY_VERSION to devVersion
                    )).await()
                }
            }.onFailure { Log.w(TAG, "Tulis ulang wrap perangkat gagal: ${it.message}") }
            markerRef().update(mapOf(KEY_EPOCH_FIELD to newEpoch)).await()
            keyEpochCache = newEpoch
            lastSeenEpoch = newEpoch
            storeGroupKey(newKey, newEpoch)
            newKey.fill(0)
            notifyReady()
            publishStatus()
            Log.d(TAG, "Grup key dirotasi ke epoch $newEpoch")
            true
        }.getOrElse {
            Log.w(TAG, "Rotasi grup key gagal: ${it.message}")
            false
        }
    }

    /**
     * Pastikan SEMUA member yang sudah punya public key memiliki wrap grup key
     * yang sesuai dengan pubkey-nya. Re-wrap bila: wrap belum ada, ATAU versi
     * pubkey member lebih baru dari versi yang tersimpan di wrap (reinstall /
     * perangkat baru → pubkey berubah). Idempoten.
     */
    private suspend fun selfHealWraps(aadFamilyId: String? = null, aadEpoch: Long? = null) {
        if (groupKeyBytes == null || familyId.isEmpty()) return
        val myUid = uid() ?: return
        val docs = membersRef().get().await()
        val canWrapOtherMembers = activeRole == Constants.Roles.OWNER
        for (doc in docs.documents) {
            val memberUid = doc.id
            val isSelf = memberUid == myUid
            // Member boleh menulis wrap perangkat MILIKNYA sendiri (semua
            // perangkatnya); wrap anggota lain hanya owner (sesuai rules).
            if (!isSelf && !canWrapOtherMembers) continue
            val pub = doc.getString(Constants.Fields.E2EE_PUB_KEY)
            val memberVersion = doc.getLong(Constants.Fields.E2EE_KEY_VERSION)
            // FASE 2.2: wrap per-perangkat (devices/{uid}_{deviceId}).
            val devicesSnap = runCatching {
                devicesRef().whereEqualTo(Constants.Fields.UID, memberUid).get().await()
            }.getOrNull()
            devicesSnap?.documents?.forEach { devDoc ->
                val devId = devDoc.getString("deviceId")?.takeIf { it.isNotBlank() } ?: return@forEach
                val devPub = devDoc.getString(Constants.Fields.E2EE_PUB_KEY)?.takeIf { it.isNotBlank() } ?: return@forEach
                val devVersion = devDoc.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L
                val keyId = "${memberUid}_$devId"
                val wrapSnap = runCatching { e2eeKeysRef().document(keyId).get().await() }.getOrNull()
                if (wrapSnap != null && wrapSnap.exists() && !needsRewrap(
                        wrapSnap.getLong(Constants.Fields.E2EE_KEY_VERSION), devVersion
                    )
                ) {
                    return@forEach
                }
                runCatching {
                    writeDeviceWrap(memberUid, devId, devPub, devVersion, aadFamilyId, aadEpoch)
                }.onFailure { Log.w(TAG, "Wrap perangkat $keyId gagal: ${it.message}") }
            }
            // Fallback legacy e2eeKeys/{uid} untuk klien lama / tanpa devices.
            if (pub != null) {
                val wrapRef = e2eeKeysRef().document(memberUid)
                val wrapSnap = runCatching { wrapRef.get().await() }.getOrNull()
                if (wrapSnap == null || !wrapSnap.exists() || needsRewrap(
                        wrapSnap.getLong(Constants.Fields.E2EE_KEY_VERSION), memberVersion
                    )
                ) {
                    runCatching {
                        writeWrap(memberUid, pub, memberVersion ?: 0L, aadFamilyId, aadEpoch)
                    }.onFailure { Log.w(TAG, "Wrap legacy $memberUid gagal: ${it.message}") }
                }
            }
        }
    }

    /** Satu tempat menulis wrap (dipakai self-heal & wrapForNewMember). */
    private suspend fun writeWrap(
        memberUid: String,
        pub: String,
        version: Long,
        aadFamilyId: String?,
        aadEpoch: Long?
    ) {
        val groupKey = groupKeyBytes ?: return
        val aad = aadFamilyId?.let { WorkspaceCrypto.contextAad(it, memberUid, aadEpoch ?: 0L) }
        val wrapped = runCatching { WorkspaceCrypto.wrapGroupKey(groupKey, pub, aad) }.getOrNull()
            ?: return
        val data = mutableMapOf<String, Any>(
            Constants.Fields.E2EE_KEY_BYTES to wrapped,
            Constants.Fields.E2EE_KEY_VERSION to version
        )
        // Epoch ikut ditulis supaya sisi unwrap bisa membangun AAD yang sama
        // tanpa bergantung pada marker (menghindari race saat rotasi).
        if (aad != null) data[KEY_EPOCH_FIELD] = aadEpoch ?: 0L
        e2eeKeysRef().document(memberUid).set(data).await()
    }

    /** FASE 2.2: tulis wrap grup key untuk SATU perangkat anggota. */
    private suspend fun writeDeviceWrap(
        memberUid: String,
        deviceId: String,
        pub: String,
        version: Long,
        aadFamilyId: String?,
        aadEpoch: Long?
    ) {
        val groupKey = groupKeyBytes ?: return
        val keyId = "${memberUid}_$deviceId"
        val aad = aadFamilyId?.let { WorkspaceCrypto.contextAad(it, keyId, aadEpoch ?: 0L) }
        val wrapped = runCatching { WorkspaceCrypto.wrapGroupKey(groupKey, pub, aad) }.getOrNull()
            ?: return
        val data = mutableMapOf<String, Any>(
            Constants.Fields.UID to memberUid,
            "deviceId" to deviceId,
            Constants.Fields.E2EE_KEY_BYTES to wrapped,
            Constants.Fields.E2EE_KEY_VERSION to version
        )
        if (aad != null) data[KEY_EPOCH_FIELD] = aadEpoch ?: 0L
        e2eeKeysRef().document(keyId).set(data).await()
    }

    /** true bila wrap perlu ditulis ulang: versi pubkey di wrap != versi pubkey
     *  member saat ini (wrap legacy tanpa versi dianggap 0 → di-rewrap). */
    internal fun needsRewrap(wrapVersion: Long?, memberVersion: Long?): Boolean =
        (wrapVersion ?: 0L) != (memberVersion ?: 0L)

    private suspend fun ensureKeyPair(): String {
        val ctx = appContext ?: return ""
        val existingPub = SecureStorage.getSecretAsync(ctx, pubKeyKey())
        if (!existingPub.isNullOrBlank()) return existingPub
        val kp = WorkspaceCrypto.generateKeyPair()
        val pub = WorkspaceCrypto.publicKeyBase64(kp.public)
        val privEncoded = kp.private.encoded
        try {
            SecureStorage.putSecretAsync(ctx, privKeyKey(), BackupCrypto.encodeBase64(privEncoded))
        } finally {
            privEncoded.fill(0)
        }
        SecureStorage.putSecretAsync(ctx, pubKeyKey(), pub)
        return pub
    }

    private suspend fun syncPubKeyToMemberDoc(pub: String, force: Boolean = false) {
        val uid = uid() ?: return
        val memberRef = membersRef().document(uid)
        val snap = memberRef.get().await()
        if (!snap.exists()) return // belum jadi anggota (masih pending) — tunggu
        // H1: tanpa `force`, early-return ini membuat pubkey rusak permanen
        // (wrap tidak bisa dibuka tapi pubkey di doc "sudah benar").
        if (!force && snap.getString(Constants.Fields.E2EE_PUB_KEY) == pub) return
        memberRef.update(
            mapOf(
                Constants.Fields.E2EE_PUB_KEY to pub,
                // Naik tiap regenerasi kunci (ganti perangkat / reset / rotasi paksa) —
                // penanda "kunci baru" untuk self-heal & debugging.
                Constants.Fields.E2EE_KEY_VERSION to FieldValue.increment(1)
            )
        ).await()
    }

    private suspend fun loadGroupKey() {
        if (groupKeyBytes != null) return
        val ctx = appContext ?: return
        val b64 = SecureStorage.getSecretAsync(ctx, groupKeyKey()) ?: return
        val bytes = runCatching { BackupCrypto.decodeBase64(b64) }.getOrNull() ?: return
        groupKeyBytes = bytes
        cachedGroupKeyEpoch = SecureStorage.getSecretAsync(ctx, groupKeyEpochKey())
            ?.toLongOrNull() ?: -1L
    }

    private suspend fun storeGroupKey(key: ByteArray, epoch: Long = keyEpochCache) {
        val ctx = appContext
        if (ctx != null) {
            SecureStorage.putSecretAsync(ctx, groupKeyKey(), BackupCrypto.encodeBase64(key))
            SecureStorage.putSecretAsync(ctx, groupKeyEpochKey(), epoch.toString())
        }
        cachedGroupKeyEpoch = epoch
        val old = groupKeyBytes
        groupKeyBytes = key.copyOf()
        // L8: zero-kan cache lama sebelum referensinya dilepas.
        if (old !== key) old?.fill(0)
    }

    private suspend fun loadPrivateKey(): PrivateKey? {
        val ctx = appContext ?: return null
        val privB64 = SecureStorage.getSecretAsync(ctx, privKeyKey()) ?: return null
        val privBytes = BackupCrypto.decodeBase64(privB64)
        return try {
            KeyFactory.getInstance("EC")
                .generatePrivate(PKCS8EncodedKeySpec(privBytes))
        } catch (e: Exception) {
            Log.w(TAG, "Gagal memuat private key: ${e.message}")
            null
        } finally {
            // PKCS8EncodedKeySpec meng-clone array → aman di-zero di sini.
            privBytes.fill(0)
        }
    }

    // ======================= Real-time & berkala =======================

    /** Pantau marker: begitu owner mengaktifkan, langsung ambil kunci. */
    private fun listenForActivation() {
        markerListener?.remove()
        markerListener = markerRef().addSnapshotListener { snap, err ->
            if (err != null || familyId.isEmpty()) return@addSnapshotListener
            if (snap != null && snap.exists()) {
                val epoch = snap.getLong(KEY_EPOCH_FIELD) ?: 0L
                // H2: rotasi kunci menaikkan keyEpoch. Semua perangkat HARUS
                // mengambil ulang wrap & grup key, kalau tidak mantan anggota
                // (yang masih punya kunci lama) tetap bisa membaca pesan baru.
                val rotated = lastSeenEpoch >= 0L && epoch != lastSeenEpoch
                val firstSeen = !markerActive
                markerActive = true
                activationState = ActivationState.ACTIVE
                keyEpochCache = epoch
                val stale = isGroupKeyStale(groupKeyBytes != null, cachedGroupKeyEpoch, epoch)
                if (!firstSeen && !rotated && !stale) return@addSnapshotListener
                lastSeenEpoch = epoch
                scope.launch {
                    // Ambil ulang wrap (termasuk saat rotasi / kunci lokal basi).
                    fetchAndUnwrapGroupKey()
                    healMutex.withLock { selfHealWraps() }
                    notifyReady()
                    publishStatus()
                }
            }
        }
    }

    /**
     * r1.9 — Pantau wrap milik sendiri (legacy `{uid}` & perangkat `{uid}_{deviceId}`).
     * Begitu owner (atau perangkat lain saat rewrap) menulis wrap, anggota langsung
     * membuka grup key & memanggil notifyReady — tidak perlu menunggu timer 60 detik.
     */
    private fun listenForOwnWrap() {
        ownWrapListener?.remove()
        ownDeviceWrapListener?.remove()
        ownWrapListener = null
        ownDeviceWrapListener = null
        val myUid = uid() ?: return
        val onWrapChanged: (DocumentSnapshot?, FirebaseFirestoreException?) -> Unit = { snap, err ->
            if (err == null && snap != null && snap.exists() && familyId.isNotEmpty() && markerActive) {
                val stale = isGroupKeyStale(groupKeyBytes != null, cachedGroupKeyEpoch, keyEpochCache)
                if (stale && ownWrapFetchInProgress.compareAndSet(false, true)) {
                    scope.launch {
                        try {
                            fetchAndUnwrapGroupKey()
                            healMutex.withLock {
                                if (groupKeyBytes != null) {
                                    runCatching { selfHealWraps() }
                                        .onFailure { Log.w(TAG, "Heal setelah wrap gagal: ${it.message}") }
                                }
                            }
                            notifyReady()
                            publishStatus()
                        } finally {
                            ownWrapFetchInProgress.set(false)
                        }
                    }
                }
            }
        }
        ownWrapListener = e2eeKeysRef().document(myUid).addSnapshotListener(onWrapChanged)
        val deviceId = currentDeviceId()
        if (deviceId.isNotEmpty()) {
            ownDeviceWrapListener = e2eeKeysRef().document("${myUid}_$deviceId")
                .addSnapshotListener(onWrapChanged)
        }
    }

    /**
     * r1.9 — OWNER reaktif: begitu anggota baru mempublikasikan public key atau
     * mendaftarkan perangkat baru, owner langsung me-wrap grup key (sebelumnya
     * hanya self-heal berkala 60 detik; jika owner menutup app setelah approve,
     * anggota baru bisa stuck tanpa kunci). Signature mencegah heal berulang saat
     * snapshot non-kunci (nama/presence/heartbeat) berubah.
     */
    private fun listenForMemberKeyChanges() {
        memberKeysListener?.remove()
        memberKeysListener = membersRef().addSnapshotListener { snap, err ->
            if (err != null || familyId.isEmpty()) return@addSnapshotListener
            snap ?: return@addSnapshotListener
            val sig = snap.documents.joinToString("|") { d ->
                "${d.id}:${d.getString(Constants.Fields.E2EE_PUB_KEY) ?: ""}:" +
                    "${d.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L}"
            }
            if (sig == lastMemberKeysSig) return@addSnapshotListener
            lastMemberKeysSig = sig
            scope.launch {
                healMutex.withLock {
                    if (groupKeyBytes != null) {
                        runCatching { selfHealWraps() }
                            .onFailure { Log.w(TAG, "Heal wrap anggota gagal: ${it.message}") }
                    }
                }
            }
        }
        deviceKeysListener?.remove()
        deviceKeysListener = devicesRef().addSnapshotListener { snap, err ->
            if (err != null || familyId.isEmpty()) return@addSnapshotListener
            snap ?: return@addSnapshotListener
            val sig = snap.documents.joinToString("|") { d ->
                "${d.id}:${d.getString(Constants.Fields.E2EE_PUB_KEY) ?: ""}:" +
                    "${d.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L}"
            }
            if (sig == lastDeviceKeysSig) return@addSnapshotListener
            lastDeviceKeysSig = sig
            scope.launch {
                healMutex.withLock {
                    if (groupKeyBytes != null) {
                        runCatching { selfHealWraps() }
                            .onFailure { Log.w(TAG, "Heal wrap perangkat gagal: ${it.message}") }
                    }
                }
            }
        }
    }

    /**
     * r1.9 — Dipanggil saat dekripsi gagal (kunci lokal mungkin basi karena
     * ketinggalan rotasi). Rate-limit 5 detik; hanya fetch ulang bila epoch
     * marker berbeda dari epoch kunci lokal (atau kunci belum ada).
     */
    suspend fun requestKeyRefresh() {
        if (familyId.isEmpty() || !markerActive) return
        val now = System.currentTimeMillis()
        val last = lastKeyRefreshAt.get()
        if (now - last < 5_000L) return
        if (!lastKeyRefreshAt.compareAndSet(last, now)) return
        runCatching {
            val snap = markerRef().get().await()
            if (!snap.exists()) return@runCatching
            val epoch = snap.getLong(KEY_EPOCH_FIELD) ?: 0L
            keyEpochCache = epoch
            if (!isGroupKeyStale(groupKeyBytes != null, cachedGroupKeyEpoch, epoch)) return@runCatching
            fetchAndUnwrapGroupKey()
            if (groupKeyBytes != null) {
                healMutex.withLock { selfHealWraps() }
                notifyReady()
                publishStatus()
            }
        }.onFailure { Log.w(TAG, "Refresh kunci gagal: ${it.message}") }
    }

    /** Self-heal berkala: tangkap member/public-key baru, me-rewrap bila versi
     *  berubah, DAN retry ambil kunci bila perangkat ini belum punya grup key
     *  (kunci bisa datang belakangan — mis. setelah perangkat lain me-rewrap
     *  pasca-reinstall). */
    private fun startPeriodicHeal() {
        scope.launch {
            while (familyId.isNotEmpty()) {
                delay(HEAL_INTERVAL_MS)
                heal()
                // FASE 2.2: heartbeat perangkat (lastActiveAt) berkala — server
                // menganggap perangkat aktif bila lastActiveAt <= 30 hari.
                if (System.currentTimeMillis() - lastDeviceTouchAt >= DEVICE_TOUCH_INTERVAL_MS) {
                    runCatching {
                        val ctx = appContext
                        val pub = ctx?.let { SecureStorage.getSecretAsync(it, pubKeyKey()) }
                        if (!pub.isNullOrBlank()) registerDevice(pub)
                    }.onFailure { Log.w(TAG, "Heartbeat perangkat gagal: ${it.message}") }
                }
            }
        }
    }

    /** Beri tahu FirestoreSyncManager bahwa kunci siap → proses ulang yang tertunda. */
    private fun notifyReady() {
        if (isReady()) FirestoreSyncManager.onE2eeKeyReady()
    }

    /** Publikasikan status E2EE untuk UI (banner & gating kirim). */
    private fun publishStatus() {
        _status.value = E2eeStatus(active = markerActive, ready = isReady())
    }

    // ======================= FASE 2.2: perangkat & recovery =======================

    /**
     * ID perangkat persisten (24 hex, valid `[A-Za-z0-9_-]{8,64}`). Disimpan
     * di SecureStorage terpisah dari kunci workspace sehingga TIDAK ikut
     * terhapus clearLocalKeys — identitas instalasi stabil sampai app di-uninstall.
     */
    fun currentDeviceId(): String {
        if (deviceIdCache.isNotEmpty()) return deviceIdCache
        val ctx = appContext
        val stored = if (ctx != null) {
            runCatching { SecureStorage.getSecret(ctx, DEVICE_ID_KEY) }.getOrNull()
        } else null
        if (!stored.isNullOrBlank() && stored.matches(Regex(DEVICE_ID_RE_PATTERN))) {
            deviceIdCache = stored
            return stored
        }
        if (ctx == null) return ""
        val bytes = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val id = bytes.joinToString("") { "%02x".format(it) }
        runCatching { SecureStorage.putSecret(ctx, DEVICE_ID_KEY, id) }
        deviceIdCache = id
        return id
    }

    /** Daftarkan/perbarui perangkat di `families/{familyId}/devices/{uid}_{deviceId}`. */
    private suspend fun registerDevice(pub: String, versionOverride: Long? = null) {
        if (pub.isBlank()) return
        val myUid = uid() ?: return
        val deviceId = currentDeviceId()
        if (deviceId.isEmpty()) return
        val memberVersion = versionOverride ?: runCatching {
            membersRef().document(myUid).get().await().getLong(Constants.Fields.E2EE_KEY_VERSION)
        }.getOrNull() ?: 0L
        val docRef = devicesRef().document("${myUid}_$deviceId")
        val existing = runCatching { docRef.get().await() }.getOrNull()
        val existingVersion = existing?.getLong(Constants.Fields.E2EE_KEY_VERSION) ?: 0L
        val version = maxOf(memberVersion, existingVersion)
        val payload = mutableMapOf<String, Any>(
            Constants.Fields.UID to myUid,
            "deviceId" to deviceId,
            Constants.Fields.E2EE_PUB_KEY to pub,
            Constants.Fields.E2EE_KEY_VERSION to version,
            // Rules mewajibkan lastActiveAt == request.time pada create/update.
            Constants.Fields.LAST_ACTIVE_AT to FieldValue.serverTimestamp()
        )
        docRef.set(payload).await()
        lastDeviceTouchAt = System.currentTimeMillis()
    }

    /**
     * Ekspor materi kunci workspace aktif untuk dibuat "recovery kit" terenkripsi
     * (lihat E2eeRecoveryManager). Caller WAJIB mengenkripsi payload sebelum
     * menyimpan/mengirimkannya — method ini mengembalikan JSON mentah berisi private key.
     */
    suspend fun exportRecoveryPayload(context: Context, pin: String): JSONObject? {
        if (pin.isBlank()) return null
        val ctx = context.applicationContext
        val safe = safePinFor(pin)
        val priv = SecureStorage.getSecretAsync(ctx, "e2ee_priv_$safe") ?: return null
        val pub = SecureStorage.getSecretAsync(ctx, "e2ee_pub_$safe") ?: return null
        val group = SecureStorage.getSecretAsync(ctx, "e2ee_group_$safe").orEmpty()
        val myUid = uid() ?: return null
        val version = runCatching {
            membersRefFor(pin).document(myUid).get().await()
                .getLong(Constants.Fields.E2EE_KEY_VERSION)
        }.getOrNull() ?: 0L
        val epoch = if (pin == familyId) keyEpochCache else runCatching {
            markerRefFor(pin).get().await().getLong(KEY_EPOCH_FIELD)
        }.getOrNull() ?: 0L
        return JSONObject()
            .put("v", 1)
            .put("familyId", pin)
            .put("uid", myUid)
            .put("deviceId", if (pin == familyId) currentDeviceId() else "")
            .put("publicKey", pub)
            .put("privateKey", priv)
            .put("groupKey", group)
            .put("keyEpoch", epoch)
            .put("keyVersion", version)
            .put("createdAt", System.currentTimeMillis())
    }

    /**
     * Adopsi materi kunci hasil recovery kit ke SecureStorage workspace [pin].
     * Bila workspace sedang aktif, langsung sinkronkan pubkey, daftarkan perangkat,
     * tulis ulang wrap sendiri, dan beri tahu FirestoreSyncManager bahwa kunci siap.
     */
    suspend fun adoptRecoveryKeyMaterial(
        context: Context,
        pin: String,
        pub: String,
        privateKeyB64: String,
        groupKeyB64: String?,
        keyEpoch: Long?
    ): Boolean {
        if (pin.isBlank() || pub.isBlank() || privateKeyB64.isBlank()) return false
        val ctx = context.applicationContext
        val safe = safePinFor(pin)
        if (!SecureStorage.putSecret(ctx, "e2ee_priv_$safe", privateKeyB64)) return false
        SecureStorage.putSecret(ctx, "e2ee_pub_$safe", pub)
        if (!groupKeyB64.isNullOrBlank()) {
            SecureStorage.putSecret(ctx, "e2ee_group_$safe", groupKeyB64)
            // r1.9: simpan epoch bersama kunci agar tidak dianggap basi setelah restart.
            keyEpoch?.let { SecureStorage.putSecret(ctx, "e2ee_group_epoch_$safe", it.toString()) }
        }
        if (familyId != pin) return true
        return runCatching {
            appContext = ctx
            groupKeyBytes?.fill(0)
            groupKeyBytes = null
            cachedGroupKeyEpoch = -1L
            loadGroupKey()
            markerActive = true
            activationState = ActivationState.ACTIVE
            keyEpochCache = keyEpoch ?: keyEpochCache
            lastSeenEpoch = keyEpochCache
            syncPubKeyToMemberDoc(pub)
            registerDevice(pub)
            if (isGroupKeyStale(groupKeyBytes != null, cachedGroupKeyEpoch, keyEpochCache)) {
                fetchAndUnwrapGroupKey()
            }
            healMutex.withLock { selfHealWraps() }
            notifyReady()
            publishStatus()
            true
        }.onFailure {
            Log.w(TAG, "Adopsi kunci recovery gagal: ${it.message}")
        }.getOrDefault(false)
    }

    // ======================= Referensi & util =======================

    private fun db() = FirebaseFirestore.getInstance()
    private fun familyRef() = db().collection(Constants.Collections.FAMILIES).document(familyId)
    private fun membersRef() = familyRef().collection(Constants.Collections.MEMBERS)
    private fun membersRefFor(pin: String) =
        db().collection(Constants.Collections.FAMILIES).document(pin).collection(Constants.Collections.MEMBERS)
    private fun e2eeKeysRef() = familyRef().collection(Constants.Collections.E2EE_KEYS)
    private fun devicesRef() = familyRef().collection("devices")
    private fun markerRef() = familyRef().collection(Constants.Collections.E2EE).document(MARKER_DOC)
    private fun markerRefFor(pin: String) =
        db().collection(Constants.Collections.FAMILIES).document(pin)
            .collection(Constants.Collections.E2EE).document(MARKER_DOC)

    private fun uid(): String? =
        runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()

    private fun safePin(): String = familyId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun privKeyKey() = "e2ee_priv_${safePin()}"
    private fun pubKeyKey() = "e2ee_pub_${safePin()}"
    private fun groupKeyKey() = "e2ee_group_${safePin()}"
    private fun groupKeyEpochKey() = "e2ee_group_epoch_${safePin()}"
}
