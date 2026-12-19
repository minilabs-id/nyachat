package com.startupmini.nyachat.data.backup

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.analytics.RecurringSchedule
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.ChatMessage
import com.startupmini.nyachat.data.local.FinancialTransaction
import com.startupmini.nyachat.data.local.RecurringRule
import com.startupmini.nyachat.data.local.normalizeAmount
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hasil parsing file backup untuk restore. */
data class BackupData(
    val messages: List<ChatMessage>,
    val transactions: List<FinancialTransaction>,
    /** PIN/workspace asal backup (null = backup lama tanpa info workspace). */
    val familyId: String? = null,
    /** Versi format backup; dipakai untuk menolak format masa depan. */
    val formatVersion: Int = DataExporter.FORMAT_VERSION,
    /**
     * FASE 3.1: anggaran per kategori. null = backup lama (sebelum ada
     * anggaran) — restore TIDAK menghapus anggaran yang sudah ada di perangkat.
     */
    val budgets: List<CategoryBudget>? = null,
    /**
     * FASE 3.2: aturan transaksi berulang. null = backup lama (tidak menyentuh
     * aturan yang sudah ada di perangkat saat restore).
     */
    val recurringRules: List<RecurringRule>? = null
)

/**
 * Export data lokal ke:
 * 1) CSV rekapan keuangan — dibuka di Excel/Google Sheets langsung jadi tabel
 *    (ringkasan, rekap per kategori, riwayat transaksi, riwayat chat).
 * 2) JSON backup lengkap untuk cadangan Google Drive + restore.
 */
object DataExporter {

    internal const val FORMAT_VERSION = 1

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    private val numberFmt = NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID"))

    fun formatDate(timestamp: Long): String =
        runCatching { dateFmt.format(Date(timestamp)) }.getOrDefault("")

    /** Angka ringkasan: "Rp 1.234.567". */
    fun formatIdr(amount: Double): String = "Rp ${numberFmt.format(amount)}"

    // ---------- CSV rekap keuangan ----------

    /**
     * CSV memakai pemisah titik-koma (;) — cocok dengan pengaturan regional
     * Excel Indonesia, jadi pas dibuka langsung jadi tabel rapi. Kolom yang
     * mengandung karakter khusus dibungkus kutip ganda (escaped).
     */
    fun buildRecapCsv(
        transactions: List<FinancialTransaction>,
        messages: List<ChatMessage>
    ): String {
        val sb = StringBuilder()
        val income = transactions.filter { it.type == Constants.TransactionTypes.INCOME }.sumOf { it.amount }
        val expense = transactions.filter { it.type == Constants.TransactionTypes.EXPENSE }.sumOf { it.amount }

        sb.appendLine(csvRow("Rekapan Keuangan Nyachat"))
        sb.appendLine(csvRow("Dibuat", formatDate(System.currentTimeMillis())))
        sb.appendLine(csvRow("Total Saldo", formatIdr(income - expense)))
        sb.appendLine(csvRow("Total Pemasukan", formatIdr(income)))
        sb.appendLine(csvRow("Total Pengeluaran", formatIdr(expense)))
        sb.appendLine(csvRow("Jumlah Transaksi", transactions.size.toString()))
        sb.appendLine(csvRow("Jumlah Pesan Chat", messages.size.toString()))
        sb.appendLine()

        sb.appendLine(csvRow("REKAP PER KATEGORI"))
        sb.appendLine(csvRow("Kategori", "Tipe", "Total"))
        transactions
            .groupBy { it.category to it.type }
            .entries
            .sortedByDescending { it.value.sumOf { t -> t.amount } }
            .forEach { (key, list) ->
                sb.appendLine(csvRow(key.first, key.second, formatIdr(list.sumOf { t -> t.amount })))
            }
        sb.appendLine()

        sb.appendLine(csvRow("RIWAYAT TRANSAKSI"))
        sb.appendLine(csvRow("No", "Tanggal", "Tipe", "Kategori", "Deskripsi", "Dicatat oleh", "Jumlah"))
        transactions
            .sortedByDescending { it.timestamp }
            .forEachIndexed { index, t ->
                sb.appendLine(
                    csvRow(
                        (index + 1).toString(),
                        formatDate(t.timestamp),
                        t.type,
                        t.category,
                        t.description,
                        t.loggedBy,
                        num(t.amount)
                    )
                )
            }
        sb.appendLine()

        sb.appendLine(csvRow("RIWAYAT CHAT"))
        sb.appendLine(csvRow("No", "Tanggal", "Pengirim", "Pesan", "Transaksi terdeteksi", "Tipe", "Kategori", "Jumlah"))
        messages
            .sortedBy { it.timestamp }
            .forEachIndexed { index, m ->
                sb.appendLine(
                    csvRow(
                        (index + 1).toString(),
                        formatDate(m.timestamp),
                        m.sender,
                        m.messageText,
                        if (m.isFinancial) "Ya" else "Tidak",
                        m.detectedType ?: "",
                        m.detectedCategory ?: "",
                        m.detectedAmount?.let { num(it) } ?: ""
                    )
                )
            }
        return sb.toString()
    }

    /**
     * Satu sel CSV: kutip kalau mengandung pemisah, kutip ganda, atau baris baru.
     * Angka (format desimal koma) TIDAK dikutip supaya Excel/Google Sheets tetap
     * membacanya sebagai angka yang bisa dijumlahkan, bukan teks.
     */
    private fun csvCell(value: Any?): String {
        val s = value?.toString() ?: ""
        val numeric = s.matches(Regex("^-?\\d[\\d.,]*$"))
        val needQuote = !numeric && (s.contains(';') || s.contains(',') || s.contains('\"') || s.contains('\n'))
        return if (needQuote) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    private fun csvRow(vararg cells: Any?): String = cells.joinToString(";") { csvCell(it) }

    /** Angka kolom transaksi pakai desimal koma (format Excel Indonesia) supaya bisa dijumlahkan. */
    private fun num(value: Double): String =
        String.format(Locale.US, "%.2f", value).replace('.', ',')

    // ---------- Backup JSON (Google Drive) ----------

    fun buildBackupJson(
        transactions: List<FinancialTransaction>,
        messages: List<ChatMessage>,
        versionName: String,
        familyId: String? = null,
        budgets: List<CategoryBudget> = emptyList(),
        recurringRules: List<RecurringRule> = emptyList()
    ): String {
        val root = JSONObject()
        root.put("app", "Nyachat")
        root.put("format", FORMAT_VERSION)
        root.put("createdAt", System.currentTimeMillis())
        root.put("versionName", versionName)
        root.putOpt("familyId", familyId)
        root.put(
            "transactions",
            JSONArray().apply { transactions.forEach { put(transactionToJson(it)) } }
        )
        root.put(
            "messages",
            JSONArray().apply { messages.forEach { put(messageToJson(it)) } }
        )
        root.put(
            "budgets",
            JSONArray().apply { budgets.forEach { put(budgetToJson(it)) } }
        )
        root.put(
            "recurringRules",
            JSONArray().apply { recurringRules.forEach { put(recurringToJson(it)) } }
        )
        return root.toString()
    }

    /**
     * Parse file backup. Return null kalau rusak / bukan backup Nyachat /
     * format backup lebih baru dari yang dipahami app (P1: tolak format masa
     * depan supaya restore tidak salah-parse lalu merusak data).
     *
     * Backup terenkripsi (amplop [BackupCrypto]) WAJIB diberi [passphrase];
     * tanpa passphrase atau passphrase salah → null.
     */
    fun parseBackupJson(json: String, passphrase: String? = null): BackupData? = runCatching {
        if (BackupCrypto.isEncryptedEnvelope(json)) {
            val p = passphrase ?: return null
            val plain = BackupCrypto.decryptEnvelope(json, p) ?: return null
            return parseBackupJson(plain)
        }
        val root = JSONObject(json)
        val appTag = root.optString("app")
        // Backup lama ber-marker "MoneyChat" (sebelum rebrand) tetap diterima
        // supaya restore lintas-rebrand tetap jalan.
        if (appTag != "Nyachat" && appTag != "MoneyChat") return null
        val format = root.optInt("format", 1)
        if (format > FORMAT_VERSION) return null

        val transactions = mutableListOf<FinancialTransaction>()
        val txArr = root.optJSONArray("transactions") ?: JSONArray()
        for (i in 0 until txArr.length()) {
            transactions.add(transactionFromJson(txArr.getJSONObject(i)))
        }

        val messages = mutableListOf<ChatMessage>()
        val msgArr = root.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until msgArr.length()) {
            messages.add(messageFromJson(msgArr.getJSONObject(i)))
        }

        // FASE 3.1: budgets opsional — null bila backup lama belum memilikinya.
        val budgets: List<CategoryBudget>? = if (root.has("budgets")) {
            val arr = root.optJSONArray("budgets") ?: JSONArray()
            val list = mutableListOf<CategoryBudget>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val b = budgetFromJson(o)
                if (b.category.isNotBlank() && b.monthlyLimitAmount > 0.0) list.add(b)
            }
            list
        } else null

        // FASE 3.2: recurringRules opsional — null bila backup lama.
        val recurringRules: List<RecurringRule>? = if (root.has("recurringRules")) {
            val arr = root.optJSONArray("recurringRules") ?: JSONArray()
            val list = mutableListOf<RecurringRule>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val r = recurringFromJson(o)
                if (recurringIsValid(r)) list.add(r)
            }
            list
        } else null

        BackupData(
            messages = messages,
            transactions = transactions,
            familyId = root.optNullableString("familyId"),
            formatVersion = format,
            budgets = budgets,
            recurringRules = recurringRules
        )
    }.getOrNull()

    /** Validasi domain aturan berulang (dipakai parse backup & payload). */
    internal fun recurringIsValid(r: RecurringRule): Boolean =
        r.cloudId.isNotBlank() && r.title.isNotBlank() && r.title.length <= 120 &&
            r.amount > 0.0 && r.amount.isFinite() &&
            (r.type == Constants.TransactionTypes.INCOME || r.type == Constants.TransactionTypes.EXPENSE) &&
            r.category.isNotBlank() && r.category.length <= 80 &&
            RecurringSchedule.isValidCadence(r.cadence) &&
            r.dayOfCycle in 1..31

    /** FASE 3.2: serialisasi aturan berulang → JSON (backup & antrian sync). */
    internal fun recurringToJson(r: RecurringRule): JSONObject =
        JSONObject()
            .put(Constants.Fields.CLOUD_ID, r.cloudId)
            .put(Constants.Fields.RECURRING_TITLE, r.title)
            .put(Constants.Fields.TYPE, r.type)
            .put(Constants.Fields.CATEGORY, r.category)
            .put(Constants.Fields.AMOUNT, r.amount)
            .put(Constants.Fields.RECURRING_CADENCE, r.cadence)
            .put(Constants.Fields.RECURRING_DAY_OF_CYCLE, r.dayOfCycle)
            .put(Constants.Fields.RECURRING_NEXT_RUN_AT, r.nextRunAt)
            .put(Constants.Fields.RECURRING_AUTO_POST, r.autoPost)
            .put(Constants.Fields.RECURRING_IS_ACTIVE, r.isActive)
            .put(Constants.Fields.LOGGED_BY, r.loggedBy)
            .put(Constants.Fields.RECURRING_UPDATED_AT, r.updatedAt)
            .put("createdAt", r.createdAt)
            .putOpt(Constants.Fields.SERVER_UPDATED_AT, r.serverUpdatedAt)
            .putOpt(Constants.Fields.AUTHOR_UID, r.authorUid)

    /** FASE 3.2: parse aturan berulang dari JSON (backup & payload pending op). */
    internal fun recurringFromJson(o: JSONObject): RecurringRule = RecurringRule(
        cloudId = o.optString(Constants.Fields.CLOUD_ID).trim(),
        title = o.optString(Constants.Fields.RECURRING_TITLE).trim(),
        type = o.optString(Constants.Fields.TYPE).trim(),
        category = o.optString(Constants.Fields.CATEGORY).trim(),
        amount = normalizeAmount(o.optDouble(Constants.Fields.AMOUNT, 0.0)),
        cadence = o.optString(Constants.Fields.RECURRING_CADENCE).trim().uppercase(),
        dayOfCycle = o.optInt(Constants.Fields.RECURRING_DAY_OF_CYCLE, 1),
        nextRunAt = o.optLong(Constants.Fields.RECURRING_NEXT_RUN_AT, 0L),
        autoPost = o.optBoolean(Constants.Fields.RECURRING_AUTO_POST, true),
        isActive = o.optBoolean(Constants.Fields.RECURRING_IS_ACTIVE, true),
        loggedBy = o.optString(Constants.Fields.LOGGED_BY),
        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
        updatedAt = o.optLong(Constants.Fields.RECURRING_UPDATED_AT, System.currentTimeMillis()),
        serverUpdatedAt = if (o.has(Constants.Fields.SERVER_UPDATED_AT) && !o.isNull(Constants.Fields.SERVER_UPDATED_AT)) {
            o.optLong(Constants.Fields.SERVER_UPDATED_AT)
        } else null,
        authorUid = o.optNullableString(Constants.Fields.AUTHOR_UID)
    )

    /** FASE 3.1: serialisasi anggaran → JSON (backup & antrian pending op). */
    internal fun budgetToJson(b: CategoryBudget): JSONObject =
        JSONObject()
            .put(Constants.Fields.CATEGORY, b.category)
            .put(Constants.Fields.BUDGET_MONTHLY_LIMIT, b.monthlyLimitAmount)
            .put(Constants.Fields.BUDGET_ALERT_THRESHOLD, b.alertThresholdPercent)
            .put(Constants.Fields.BUDGET_UPDATED_AT, b.updatedAt)
            .putOpt(Constants.Fields.SERVER_UPDATED_AT, b.serverUpdatedAt)
            .putOpt(Constants.Fields.AUTHOR_UID, b.authorUid)

    /** FASE 3.1: parse anggaran dari JSON (backup/restore & payload pending op). */
    internal fun budgetFromJson(o: JSONObject): CategoryBudget = CategoryBudget(
        category = o.optString(Constants.Fields.CATEGORY).trim(),
        monthlyLimitAmount = normalizeAmount(
            o.optDouble(Constants.Fields.BUDGET_MONTHLY_LIMIT, 0.0)
        ),
        alertThresholdPercent = o.optInt(Constants.Fields.BUDGET_ALERT_THRESHOLD, 80)
            .coerceIn(1, 100),
        updatedAt = o.optLong(Constants.Fields.BUDGET_UPDATED_AT, System.currentTimeMillis()),
        serverUpdatedAt = if (o.has(Constants.Fields.SERVER_UPDATED_AT) && !o.isNull(Constants.Fields.SERVER_UPDATED_AT)) {
            o.optLong(Constants.Fields.SERVER_UPDATED_AT)
        } else null,
        authorUid = o.optNullableString(Constants.Fields.AUTHOR_UID)
    )

    /** Serialisasi transaksi → JSON (dipakai untuk backup & antrian sync). */
    // Nama field JSON memakai Constants.Fields.* (kontrak backup/payload — nilai
    // TIDAK boleh berubah: file backup lama & pending op tersimpan bergantung
    // padanya; dijaga ConstantsTest). Kunci lampiran lokal (imagePath/filePath/
    // fileName) sengaja literal — itu bukan field Firestore.
    internal fun transactionToJson(t: FinancialTransaction): JSONObject =
        JSONObject()
            .put(Constants.Fields.TYPE, t.type)
            .put(Constants.Fields.CATEGORY, t.category)
            .put(Constants.Fields.AMOUNT, t.amount)
            .put(Constants.Fields.DESCRIPTION, t.description)
            .put(Constants.Fields.LOGGED_BY, t.loggedBy)
            .put(Constants.Fields.TIMESTAMP, t.timestamp)
            .putOpt(Constants.Fields.EDITED_AT, t.editedAt)
            .putOpt(Constants.Fields.CHAT_MESSAGE_ID, t.chatMessageId)
            .putOpt(Constants.Fields.CLOUD_ID, t.cloudId)
            .putOpt(Constants.Fields.SOURCE_MESSAGE_CLOUD_ID, t.sourceMessageCloudId)
            // M4: server timestamp ikut dibackup agar tie-break mrgl tidak hilang.
            .putOpt(Constants.Fields.SERVER_UPDATED_AT, t.serverUpdatedAt)

    /** Serialisasi pesan → JSON (dipakai untuk backup & antrian sync). */
    internal fun messageToJson(m: ChatMessage): JSONObject =
        JSONObject()
            .put(Constants.Fields.SENDER, m.sender)
            .put(Constants.Fields.MESSAGE_TEXT, m.messageText)
            .put(Constants.Fields.TIMESTAMP, m.timestamp)
            .put(Constants.Fields.IS_FINANCIAL, m.isFinancial)
            .putOpt(Constants.Fields.DETECTED_AMOUNT, m.detectedAmount)
            .putOpt(Constants.Fields.DETECTED_CATEGORY, m.detectedCategory)
            .putOpt(Constants.Fields.DETECTED_TYPE, m.detectedType)
            .putOpt(Constants.Fields.DETECTED_COUNT, m.detectedCount)
            .putOpt(Constants.Fields.HAS_MIXED_TYPES, m.hasMixedTypes)
            .putOpt("imagePath", m.imagePath)
            .putOpt("filePath", m.filePath)
            .putOpt("fileName", m.fileName)
            .putOpt(Constants.Fields.REPLY_TO_SENDER, m.replyToSender)
            .putOpt(Constants.Fields.REPLY_TO_TEXT, m.replyToText)
            .putOpt(Constants.Fields.EDITED_AT, m.editedAt)
            .putOpt(Constants.Fields.CLOUD_ID, m.cloudId)
            .putOpt(Constants.Fields.SOURCE_MESSAGE_CLOUD_ID, m.sourceMessageCloudId)
            // M4/M7: kolom baru ikut dibackup agar restore tidak kehilangan
            // penanda asal deteksi & tie-break server.
            .putOpt(Constants.Fields.DETECTED_BY, m.detectedBy)
            .putOpt(Constants.Fields.SERVER_UPDATED_AT, m.serverUpdatedAt)
            // r1.6.1 (audit pesan): acuan foto di Storage + uid penulis ikut
            // dibackup — restore/pending-op tidak kehilangan keduanya.
            .putOpt(Constants.Fields.IMAGE_URL, m.imageUrl)
            .putOpt(Constants.Fields.SENDER_UID, m.senderUid)

    /** Parse transaksi dari JSON (backup/restore & payload pending-op). */
    // Audit r1.6.0: amount di-snap via normalizeAmount di SETIAP batas persist —
    // file backup lama/payload lain bisa berisi nominal desimal yang tidak boleh
    // masuk DB apa adanya (paritas dengan jalur parse AI di FinanceRepository).
    internal fun transactionFromJson(o: JSONObject): FinancialTransaction =
        FinancialTransaction(
            type = o.optString(Constants.Fields.TYPE, Constants.TransactionTypes.EXPENSE),
            category = o.optString(Constants.Fields.CATEGORY, Constants.Categories.MISC),
            amount = normalizeAmount(o.optDouble(Constants.Fields.AMOUNT, 0.0)),
            description = o.optString(Constants.Fields.DESCRIPTION, ""),
            loggedBy = o.optString(Constants.Fields.LOGGED_BY, ""),
            timestamp = o.optLong(Constants.Fields.TIMESTAMP, 0L),
            editedAt = o.optNullableLong(Constants.Fields.EDITED_AT),
            chatMessageId = o.optNullableLong(Constants.Fields.CHAT_MESSAGE_ID),
            cloudId = o.optNullableString(Constants.Fields.CLOUD_ID),
            sourceMessageCloudId = o.optNullableString(Constants.Fields.SOURCE_MESSAGE_CLOUD_ID),
            serverUpdatedAt = o.optNullableLong(Constants.Fields.SERVER_UPDATED_AT)
        )

    /** Parse pesan dari JSON (lampiran lokal yang filenya sudah hilang dibuang). */
    internal fun messageFromJson(o: JSONObject): ChatMessage {
        val imagePath = o.optNullableString("imagePath")
        val filePath = o.optNullableString("filePath")
        return ChatMessage(
            sender = o.optString(Constants.Fields.SENDER, ""),
            messageText = o.optString(Constants.Fields.MESSAGE_TEXT, ""),
            timestamp = o.optLong(Constants.Fields.TIMESTAMP, 0L),
            isFinancial = o.optBoolean(Constants.Fields.IS_FINANCIAL, false),
            detectedAmount = o.optNullableDouble(Constants.Fields.DETECTED_AMOUNT),
            detectedCategory = o.optNullableString(Constants.Fields.DETECTED_CATEGORY),
            detectedType = o.optNullableString(Constants.Fields.DETECTED_TYPE),
            detectedCount = o.optNullableInt(Constants.Fields.DETECTED_COUNT),
            hasMixedTypes = o.optNullableBoolean(Constants.Fields.HAS_MIXED_TYPES),
            // Lampiran lokal tidak ikut di-backup; referensi yang file-nya
            // sudah tidak ada dibuang biar tidak muncul bubble rusak.
            imagePath = imagePath?.takeIf { File(it).exists() },
            filePath = filePath?.takeIf { File(it).exists() },
            fileName = o.optNullableString("fileName"),
            replyToSender = o.optNullableString(Constants.Fields.REPLY_TO_SENDER),
            replyToText = o.optNullableString(Constants.Fields.REPLY_TO_TEXT),
            editedAt = o.optNullableLong(Constants.Fields.EDITED_AT),
            cloudId = o.optNullableString(Constants.Fields.CLOUD_ID),
            sourceMessageCloudId = o.optNullableString(Constants.Fields.SOURCE_MESSAGE_CLOUD_ID),
            detectedBy = o.optNullableString(Constants.Fields.DETECTED_BY),
            serverUpdatedAt = o.optNullableLong(Constants.Fields.SERVER_UPDATED_AT),
            // r1.6.1 (audit pesan): acuan foto di Storage (imageUrl) tidak dibuang
            // saat file lokal hilang — justru acuan itulah yang dipakai penerima
            // untuk mengunduh ulang. senderUid mengikat penulis pesan.
            imageUrl = o.optNullableString(Constants.Fields.IMAGE_URL),
            senderUid = o.optNullableString(Constants.Fields.SENDER_UID)
        )
    }

    // JSONObject.opt* di Android bisa melempar IllegalArgumentException kalau
    // tipe field tidak cocok — helper aman untuk field nullable.
    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) getString(key) else null

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (has(key) && !isNull(key)) getLong(key) else null

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (has(key) && !isNull(key)) getDouble(key) else null

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (has(key) && !isNull(key)) getInt(key) else null

    private fun JSONObject.optNullableBoolean(key: String): Boolean? =
        if (has(key) && !isNull(key)) getBoolean(key) else null
}
