package com.startupmini.nyachat.data.remote

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.backup.BackupCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.SecureRandom

/**
 * FASE 2.2 — recovery key E2EE perangkat.
 *
 * User membangkitkan kunci pemulihan acak 160-bit (10 grup hex 4 karakter).
 * Materi kunci perangkat untuk satu workspace (private key ECIES, public key,
 * group key AES, epoch) dibungkus amplop AES-256-GCM + PBKDF2 memakai kunci
 * pemulihan itu, lalu disimpan di `families/{familyId}/recovery/{uid}`.
 * Server/owner tidak bisa membaca isi amplop; hanya pemilik akun dengan kunci
 * pemulihan yang benar yang dapat memulihkan akses E2EE saat semua perangkat
 * hilang. Kunci pemulihan TIDAK disimpan di mana pun oleh aplikasi.
 */
object E2eeRecoveryManager {

    private const val RECOVERY_COLLECTION = "recovery"
    private const val KEY_BYTES = 20 // 160-bit → 40 hex chars
    private const val MAX_BLOB_CHARS = 20_000

    sealed interface RecoverResult {
        data object Success : RecoverResult
        data object InvalidKey : RecoverResult
        data object NotFound : RecoverResult
        data object Failed : RecoverResult
    }

    /** Bangkitkan kunci pemulihan acak berformat `XXXX-XXXX-...` (10 grup). */
    fun generateRecoveryKey(): String {
        val bytes = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val hex = bytes.joinToString("") { "%02X".format(it) }
        return formatRecoveryKey(hex)
    }

    /** Saring hanya hex & uppercase (abaikan dash/spasi). */
    fun normalizeRecoveryKey(raw: String): String = buildString {
        for (c in raw) {
            val u = c.uppercaseChar()
            if (u in '0'..'9' || u in 'A'..'F') append(u)
        }
    }

    fun formatRecoveryKey(normalized: String): String =
        normalized.chunked(4).joinToString("-")

    fun isValidRecoveryKey(normalized: String): Boolean =
        normalized.length == KEY_BYTES * 2 &&
            normalized.all { it in '0'..'9' || it in 'A'..'F' }

    /**
     * Buat & simpan recovery kit terenkripsi untuk [familyId] memakai
     * [recoveryKey]. Return true hanya bila amplop berhasil diunggah.
     */
    suspend fun createKit(
        context: Context,
        familyId: String,
        recoveryKey: String
    ): Boolean = withContext(Dispatchers.IO) {
        val normalized = normalizeRecoveryKey(recoveryKey)
        if (!isValidRecoveryKey(normalized)) return@withContext false
        val uid = runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()
            ?: return@withContext false
        val payload = E2eeSyncManager.exportRecoveryPayload(context, familyId)
            ?: return@withContext false
        val blob = runCatching {
            BackupCrypto.encryptToEnvelope(payload.toString(), normalized)
        }.getOrNull() ?: return@withContext false
        if (blob.length > MAX_BLOB_CHARS) return@withContext false
        runCatching {
            FirebaseFirestore.getInstance()
                .collection(Constants.Collections.FAMILIES).document(familyId)
                .collection(RECOVERY_COLLECTION).document(uid)
                .set(
                    mapOf(
                        "blob" to blob,
                        "updatedAt" to System.currentTimeMillis(),
                        "keyVersion" to payload.optLong("keyVersion", 0L)
                    )
                )
                .await()
            true
        }.getOrDefault(false)
    }

    /**
     * Pulihkan kunci E2EE workspace [familyId] memakai [inputKey]. Validasi
     * kepemilikan (uid dokumen recovery harus sama dengan akun login), familyId,
     * lalu adopsi materi kunci lewat [E2eeSyncManager.adoptRecoveryKeyMaterial].
     */
    suspend fun recover(
        context: Context,
        familyId: String,
        inputKey: String
    ): RecoverResult = withContext(Dispatchers.IO) {
        val normalized = normalizeRecoveryKey(inputKey)
        if (!isValidRecoveryKey(normalized)) return@withContext RecoverResult.InvalidKey
        val uid = runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()
            ?: return@withContext RecoverResult.Failed
        val snap = runCatching {
            FirebaseFirestore.getInstance()
                .collection(Constants.Collections.FAMILIES).document(familyId)
                .collection(RECOVERY_COLLECTION).document(uid)
                .get().await()
        }.getOrElse { return@withContext RecoverResult.Failed }
        if (!snap.exists()) return@withContext RecoverResult.NotFound
        val blob = snap.getString("blob") ?: return@withContext RecoverResult.NotFound
        val plain = BackupCrypto.decryptEnvelope(blob, normalized)
            ?: return@withContext RecoverResult.InvalidKey
        val o = runCatching { JSONObject(plain) }.getOrNull()
            ?: return@withContext RecoverResult.InvalidKey
        if (o.optString("familyId") != familyId || o.optString("uid") != uid) {
            return@withContext RecoverResult.InvalidKey
        }
        val pub = o.optString("publicKey")
        val priv = o.optString("privateKey")
        if (pub.isBlank() || priv.isBlank()) return@withContext RecoverResult.InvalidKey
        val group = o.optString("groupKey").takeIf { it.isNotBlank() }
        val epoch = o.optLong("keyEpoch", 0L)
        val ok = E2eeSyncManager.adoptRecoveryKeyMaterial(
            context, familyId, pub, priv, group, epoch
        )
        if (ok) RecoverResult.Success else RecoverResult.Failed
    }
}
