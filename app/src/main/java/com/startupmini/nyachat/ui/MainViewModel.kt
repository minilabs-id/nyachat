@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.startupmini.nyachat.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import com.startupmini.nyachat.Constants
import androidx.lifecycle.viewModelScope
import com.startupmini.nyachat.BuildConfig
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.backup.BackupData
import com.startupmini.nyachat.data.backup.DataExporter
import com.startupmini.nyachat.data.analytics.WeeklyInsights
import com.startupmini.nyachat.data.local.AppDatabase
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.ChatMessage
import com.startupmini.nyachat.data.local.FinancialTransaction
import com.startupmini.nyachat.data.local.RecurringRule
import com.startupmini.nyachat.data.repository.FinanceRepository
import com.startupmini.nyachat.data.remote.BitmapCache
import com.startupmini.nyachat.data.remote.FinanceAiService
import com.startupmini.nyachat.data.remote.GeminiService
import com.startupmini.nyachat.data.remote.ImageFileUtil
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@kotlinx.coroutines.FlowPreview
open class MainViewModel(application: Application) : AndroidViewModel(application) {

    /**
     * Factory repository — overridable untuk unit test (P3-1: injeksi repository
     * dengan AI service tiruan, mis. menguji jalur error laporan).
     */
    protected open fun createRepository(application: Application): FinanceRepository {
        val db = AppDatabase.getDatabase(application)
        return FinanceRepository(
            db, db.chatMessageDao(), db.transactionDao(), db.pendingOpDao(), FinanceAiService()
        )
    }

    /**
     * Event one-shot: transaksi baru berhasil dicatat (manual atau hasil parse chat).
     * UI menampilkan Snackbar "Tercatat" dengan aksi Urungkan (hapus transaksi).
     */
    data class TransactionRecorded(val transaction: FinancialTransaction)

    /**
     * Payload undo hapus (audit response 2026-08-12): pesan dan/atau transaksi yang
     * baru saja dihapus — UI menawarkan snackbar "Urungkan" yang memanggil
     * [undoDelete]. Payload dibawa lewat event (bukan state tunggal) supaya dua
     * hapus berurutan tidak saling menimpa saat snackbar masih antre.
     * Transaksi berupa LIST — satu pesan bisa memuat banyak transaksi (r1.2.4).
     */
    data class DeleteUndo(val message: ChatMessage?, val transactions: List<FinancialTransaction>)

    /** Hasil agregasi sekali-jalan atas daftar transaksi (income/expense/insight). */
    private data class FinanceAggregate(
        val income: Double,
        val expense: Double,
        val insights: List<String>
    )

    companion object {
        /** Cooldown saran cepat — batasi panggilan AI agar tidak boros kuota BYOK (P2-8). */
        private const val QUICK_SUGGESTIONS_COOLDOWN_MS = 15 * 60 * 1000L

        // Satu sumber kebenaran saran statis: GeminiService.DEFAULT_SUGGESTIONS
        // (L6). Hindari duplikasi literal yang bisa melenceng antar file.
        private val DEFAULT_SUGGESTIONS = GeminiService.DEFAULT_SUGGESTIONS
    }

    private val repository: FinanceRepository

    val messages: StateFlow<List<ChatMessage>>
    val transactions: StateFlow<List<FinancialTransaction>>
    val budgets: StateFlow<List<CategoryBudget>>
    val recurringRules: StateFlow<List<RecurringRule>>

    // Sender state
    private val _activeSender = MutableStateFlow("")
    val activeSender: StateFlow<String> = _activeSender.asStateFlow()

    private val _isAiThinking = MutableStateFlow(false)
    val isAiThinking: StateFlow<Boolean> = _isAiThinking.asStateFlow()

    // Audit ketahanan (2026-08-11): counter operasi AI aktif. Sebelumnya flag
    // boolean di-set false di `finally` tiap operasi — kirim 2 pesan beruntun
    // membuat indikator "AI berpikir" mati lebih awal (pesan pertama selesai)
    // padahal pesan kedua masih diproses. Kenaikan/penurunan berpasangan;
    // indikator off hanya saat counter kembali ke 0 (lihat AiThinkingCounter).
    private val aiThinkingCounter = AiThinkingCounter()

    private fun setAiThinking(on: Boolean) {
        _isAiThinking.value = if (on) aiThinkingCounter.start() else aiThinkingCounter.finish()
    }

    private val _auditReport = MutableStateFlow<String?>(null)
    val auditReport: StateFlow<String?> = _auditReport.asStateFlow()

    private val _isAuditLoading = MutableStateFlow(false)
    val isAuditLoading: StateFlow<Boolean> = _isAuditLoading.asStateFlow()

    // Audit response (2026-08-12): flag error laporan — dialog menampilkan pesan
    // error + tombol Coba Lagi (bukan sekadar teks generik sebagai isi laporan).
    private val _isAuditError = MutableStateFlow(false)
    val isAuditError: StateFlow<Boolean> = _isAuditError.asStateFlow()

    private val _monthlyReport = MutableStateFlow<String?>(null)
    val monthlyReport: StateFlow<String?> = _monthlyReport.asStateFlow()

    private val _isMonthlyLoading = MutableStateFlow(false)
    val isMonthlyLoading: StateFlow<Boolean> = _isMonthlyLoading.asStateFlow()

    private val _isMonthlyError = MutableStateFlow(false)
    val isMonthlyError: StateFlow<Boolean> = _isMonthlyError.asStateFlow()

    val totalIncome: StateFlow<Double>
    val totalExpense: StateFlow<Double>

    /** Sprint-4: insight otomatis (tanpa AI) untuk kartu di layar Rekap. */
    val weeklyInsights: StateFlow<List<String>>

    private val _quickSuggestions = MutableStateFlow<List<String>>(emptyList())
    val quickSuggestions: StateFlow<List<String>> = _quickSuggestions.asStateFlow()

    private val _transactionRecorded = MutableSharedFlow<TransactionRecorded>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val transactionRecorded: SharedFlow<TransactionRecorded> = _transactionRecorded

    private val _deleteUndoEvents = MutableSharedFlow<DeleteUndo>(
        extraBufferCapacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    // Pola sama dengan transactionRecorded (tanpa asSharedFlow — import tidak perlu).
    val deleteUndoEvents: SharedFlow<DeleteUndo> = _deleteUndoEvents

    /**
     * B3 (UX Round-2): event one-shot kegagalan operasi tulis transaksi
     * (insert / update / delete / undo). Payload = pesan siap pakai
     * [R.string.ux_save_failed]; UI menampilkannya lewat
     * [com.startupmini.nyachat.ui.AppSnackbar] dengan aksi `ux_retry` yang
     * memanggil [retryLastFailedOperation]. Memakai SharedFlow (bukan StateFlow)
     * supaya dua kegagalan berurutan tidak saling menimpa saat snackbar antre.
     */
    private val _operationFailed = MutableSharedFlow<String>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val operationFailed: SharedFlow<String> = _operationFailed

    /** B3: operasi terakhir yang gagal — dipanggil ulang dari aksi "Coba lagi". */
    private var lastFailedOperation: (() -> Unit)? = null

    /**
     * B3: ulangi operasi transaksi terakhir yang gagal. Guard di sini mencegah
     * retry ganda bila snackbar aksinya ditekan dua kali.
     */
    fun retryLastFailedOperation() {
        val retry = lastFailedOperation ?: return
        lastFailedOperation = null
        retry()
    }

    /** B3: simpan closure retry lalu emit pesan ux_save_failed ke kanal feedback. */
    private fun reportFailedOperation(retry: () -> Unit) {
        lastFailedOperation = retry
        _operationFailed.tryEmit(getApplication<Application>().getString(R.string.ux_save_failed))
    }

    init {
        // P3-1: AI dipisah ke FinanceAiService — dependency injectable (bisa di-mock).
        repository = createRepository(application)

        messages = repository.allMessages.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        transactions = repository.allTransactions.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        budgets = repository.allBudgets.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        recurringRules = repository.allRecurringRules.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        // Satu pass atas daftar transaksi untuk total pemasukan, pengeluaran,
        // dan insight (sebelumnya 3 flow terpisah memindai seluruh list 3x
        // setiap ada perubahan daftar). Nilai diturunkan dari satu aggregate
        // supaya income/expense/insight selalu konsisten dari snapshot yang sama.
        val aggregate = transactions.map { list ->
            var income = 0.0
            var expense = 0.0
            for (t in list) {
                when (t.type) {
                    Constants.TransactionTypes.INCOME -> income += t.amount
                    Constants.TransactionTypes.EXPENSE -> expense += t.amount
                }
            }
            FinanceAggregate(
                income = income,
                expense = expense,
                insights = WeeklyInsights.generateInsights(list, now = System.currentTimeMillis())
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            FinanceAggregate(0.0, 0.0, emptyList())
        )

        totalIncome = aggregate.map { it.income }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

        totalExpense = aggregate.map { it.expense }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

        weeklyInsights = aggregate.map { it.insights }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        // P2-8: saran cepat dihitung maksimal sekali per interval cooldown —
        // memanggil AI (dengan rotasi 6 model) tiap perubahan transaksi, termasuk
        // perubahan dari listener perangkat lain, sangat boros kuota & lambat.
        viewModelScope.launch {
            var lastSuggestionsAt = 0L
            transactions
                .debounce(3000)
                .collect { list ->
                    if (list.isEmpty()) {
                        _quickSuggestions.value = DEFAULT_SUGGESTIONS
                        return@collect
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastSuggestionsAt < QUICK_SUGGESTIONS_COOLDOWN_MS) {
                        return@collect
                    }
                    try {
                        val suggestions = repository.getFrequentTransactionSuggestions(list)
                        _quickSuggestions.value = suggestions
                        lastSuggestionsAt = now
                    } catch (e: Exception) {
                        Log.w("MainViewModel", "Operasi gagal", e)
                    }
                }
        }

    }

    fun setSender(sender: String) {
        _activeSender.value = sender
    }

    fun startCloudSync(pin: String, role: String = Constants.Roles.MEMBER) {
        viewModelScope.launch {
            try {
                repository.startCloudSync(pin, role)
            } catch (e: Exception) {
                Log.w("MainViewModel", "Mulai cloud sync gagal", e)
            }
        }
    }

    fun stopCloudSync() {
        repository.stopCloudSync()
    }

    fun sendMessage(
        text: String,
        imagePath: String? = null,
        filePath: String? = null,
        fileName: String? = null,
        replyToSender: String? = null,
        replyToText: String? = null
    ) {
        if (text.isBlank() && imagePath == null && filePath == null) return
        val currentSender = _activeSender.value
        viewModelScope.launch {
            // Indikator "AI sedang berpikir" aktif SELAMA parsing (termasuk
            // kaskade AI) — tanpa ini user bisa mengirim pesan bertumpuk tanpa
            // tahu parse masih berjalan, dan bubble ketik tidak pernah muncul.
            // Counter (bukan boolean): 2 kiriman beruntun tidak mematikan
            // indikator lebih awal (audit ketahanan 2026-08-11).
            setAiThinking(true)
            try {
                val created = repository.sendMessage(
                    currentSender, text.trim(), imagePath, filePath, fileName, replyToSender, replyToText
                )
                if (created != null) _transactionRecorded.tryEmit(TransactionRecorded(created))
            } catch (e: Exception) {
                Log.w("MainViewModel", "Operasi gagal", e)
            } finally {
                setAiThinking(false)
            }
        }
    }

    fun editMessage(messageId: Long, newText: String) {
        if (newText.isBlank()) return
        viewModelScope.launch {
            // Audit ui/ (2026-08-14): edit pesan juga menjalankan parse AI ulang
            // (repository.editMessage → aiService.parseMessage) — indikator harus
            // menyala sama seperti sendMessage/askAiInChat, supaya user tahu
            // re-parse masih berjalan saat edit foto nota/teks panjang.
            setAiThinking(true)
            try {
                repository.editMessage(messageId, newText.trim())
            } catch (e: Exception) {
                Log.w("MainViewModel", "Edit pesan gagal", e)
            } finally {
                setAiThinking(false)
            }
        }
    }

    fun deleteChatMessage(messageId: Long, deleteLinkedTransactions: Boolean = true) {
        viewModelScope.launch {
            try {
                val deleted = repository.deleteChatMessage(messageId, deleteLinkedTransactions)
                // Audit response (2026-08-12): tawarkan undo untuk hapus pesan.
                if (deleted != null) {
                    _deleteUndoEvents.tryEmit(DeleteUndo(deleted.message, deleted.transactions))
                }
            } catch (e: Exception) {
                Log.w("MainViewModel", "Hapus pesan gagal", e)
            }
        }
    }

    fun askAiInChat(prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            setAiThinking(true)
            try {
                repository.askAiInChat(prompt.trim())
            } catch (e: Exception) {
                Log.w("MainViewModel", "Operasi gagal", e)
            } finally {
                setAiThinking(false)
            }
        }
    }

    fun addManualTransaction(
        type: String,
        category: String,
        amount: Double,
        description: String,
        loggedBy: String,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val trans = FinancialTransaction(
                type = type,
                category = category,
                amount = amount,
                description = description,
                loggedBy = loggedBy
            )

            try {
                val inserted = repository.addManualTransaction(trans)
                _transactionRecorded.tryEmit(TransactionRecorded(inserted))
                onResult?.invoke(true)
            } catch (e: Exception) {
                Log.w("MainViewModel", "Operasi gagal", e)
                // B3: jangan biarkan kegagalan insert hilang diam-diam.
                onResult?.invoke(false)
                reportFailedOperation {
                    addManualTransaction(type, category, amount, description, loggedBy, onResult)
                }
            }
        }
    }

    /**
     * Hapus transaksi. [emitUndo] false saat pemanggil sudah tahu konsekuensinya
     * (mis. aksi "Urungkan" dari snackbar Tercatat) — menghindari snackbar undo
     * ganda yang membingungkan (audit response 2026-08-12).
     */
    fun deleteTransaction(transaction: FinancialTransaction, emitUndo: Boolean = true) {
        viewModelScope.launch {
            try {
                repository.deleteTransaction(transaction)
                if (emitUndo) _deleteUndoEvents.tryEmit(DeleteUndo(null, listOf(transaction)))
            } catch (e: Exception) {
                Log.w("MainViewModel", "Operasi gagal", e)
                // B3: hapus gagal → snackbar ux_save_failed + Coba lagi.
                reportFailedOperation { deleteTransaction(transaction, emitUndo) }
            }
        }
    }

    /** Urungkan hapus terakhir (audit response 2026-08-12) — restore pesan/transaksi. */
    fun undoDelete(payload: DeleteUndo) {
        viewModelScope.launch {
            try {
                repository.restoreDeleted(payload.message, payload.transactions)
            } catch (e: Exception) {
                Log.w("MainViewModel", "Urungkan hapus gagal", e)
                // B3: undo gagal juga masuk kanal yang sama dengan operasi lain.
                reportFailedOperation { undoDelete(payload) }
            }
        }
    }

    fun updateTransaction(
        transaction: FinancialTransaction,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                repository.updateTransaction(transaction)
                onResult?.invoke(true)
            } catch (e: Exception) {
                Log.w("MainViewModel", "Operasi gagal", e)
                // B3: update (edit transaksi) gagal → ux_save_failed + Coba lagi.
                onResult?.invoke(false)
                reportFailedOperation { updateTransaction(transaction, onResult) }
            }
        }
    }

    fun generateAiAuditReport() {
        viewModelScope.launch {
            _isAuditLoading.value = true
            _isAuditError.value = false
            try {
                val currentTrans = transactions.value
                val inc = totalIncome.value
                val exp = totalExpense.value
                val report = repository.generateAuditReport(currentTrans, inc, exp)
                _auditReport.value = report
            } catch (e: Exception) {
                Log.w("MainViewModel", "Operasi gagal", e)
                // Audit response (2026-08-12): tandai error → dialog menampilkan
                // pesan + tombol Coba Lagi (Problem → Action), bukan teks polos.
                _auditReport.value = getApplication<Application>().getString(R.string.rekap_ai_failed)
                _isAuditError.value = true
            } finally {
                _isAuditLoading.value = false
            }
        }
    }

    fun dismissAuditReport() {
        _auditReport.value = null
    }

    fun generateMonthlyAnalysis() {
        viewModelScope.launch {
            _isMonthlyLoading.value = true
            _isMonthlyError.value = false
            try {
                _monthlyReport.value = repository.generateMonthlyAnalysis(transactions.value)
            } catch (e: Exception) {
                Log.w("MainViewModel", "Analisis bulanan gagal", e)
                // Audit response (2026-08-12): tandai error → dialog + tombol Coba Lagi.
                _monthlyReport.value = getApplication<Application>().getString(R.string.rekap_monthly_failed)
                _isMonthlyError.value = true
            } finally {
                _isMonthlyLoading.value = false
            }
        }
    }

    fun dismissMonthlyReport() {
        _monthlyReport.value = null
    }

    fun clearAllData() {
        viewModelScope.launch {
            try {
                ImageFileUtil.deleteAllAttachments(getApplication())
                // P1 (audit performa 2026-08-12): file lampiran/avatar dihapus dari
                // disk — bitmap hasil decode di cache tidak boleh menggantung di
                // memori (BitmapCache.clear).
                BitmapCache.clear()
                repository.clearAllData()
            } catch (e: Exception) {
                Log.w("MainViewModel", "Operasi gagal", e)
            }
        }
    }

    /** r1.9 — Hapus semua riwayat chat (cloud + lokal) untuk owner; transaksi tetap. */
    fun clearChatHistory() {
        viewModelScope.launch {
            try {
                ImageFileUtil.deleteAllAttachments(getApplication())
                val ok = repository.clearChatHistory()
                val app = getApplication<android.app.Application>()
                com.startupmini.nyachat.ui.AppSnackbar.show(
                    app.getString(
                        if (ok) R.string.clear_chat_history_done else R.string.ux_save_failed
                    )
                )
            } catch (e: Exception) {
                Log.w("MainViewModel", "Hapus riwayat chat gagal", e)
            }
        }
    }

    /** Hapus data lokal + lampiran saja (cloud dibiarkan) — saat pindah workspace. */
    fun clearLocalData() {
        viewModelScope.launch {
            try {
                ImageFileUtil.deleteAllAttachments(getApplication())
                // P1 (audit performa 2026-08-12): pindah workspace → file lama
                // terhapus; cache bitmap per sesi di-reset supaya tidak menggantung.
                BitmapCache.clear()
                repository.clearLocalData()
            } catch (e: Exception) {
                Log.w("MainViewModel", "Bersihkan lokal gagal", e)
            }
        }
    }

    /**
     * Logout lengkap: hentikan sinkronisasi, hapus data lokal + lampiran + cloud,
     * lalu panggil [onComplete] (biasanya sign-out Google & reset UI) SETELAH semua
     * selesai. Urutan penting: cloud butuh auth masih aktif, jadi signOut dipanggil
     * di onComplete, bukan sebelum.
     */
    fun logoutAndDeleteAllData(onComplete: () -> Unit) {
        viewModelScope.launch {
            try {
                // Urutan penting: cloud harus dibersihkan SELAGI familyId & auth masih
                // aktif; baru hentikan sync (yang me-reset familyId & matikan listener).
                ImageFileUtil.deleteAllAttachments(getApplication())
                BitmapCache.clear()
                repository.clearAllData()
                repository.stopCloudSync()
            } catch (e: Exception) {
                Log.w("MainViewModel", "Logout & hapus data gagal", e)
            } finally {
                onComplete()
            }
        }
    }

    // ---------- Export & Backup ----------

    /** CSV rekap keuangan (transaksi + riwayat chat) untuk diekspor. */
    fun exportRecapCsv(): String =
        DataExporter.buildRecapCsv(transactions.value, messages.value)

    /**
     * JSON backup lengkap untuk Google Drive. [familyId] = PIN workspace asal,
     * disimpan supaya restore lintas-workspace bisa dideteksi & dikonfirmasi (P1).
     */
    fun buildBackupJson(familyId: String? = null): String =
        DataExporter.buildBackupJson(
            transactions.value,
            messages.value,
            BuildConfig.VERSION_NAME,
            familyId,
            budgets.value,
            recurringRules.value
        )

    /** FASE 3.1: simpan anggaran bulanan kategori (validasi & sinkronisasi di repository). */
    fun setBudget(category: String, monthlyLimitAmount: Double, alertThresholdPercent: Int) {
        viewModelScope.launch {
            val ok = runCatching {
                repository.setBudget(category, monthlyLimitAmount, alertThresholdPercent)
            }.getOrDefault(false)
            if (!ok) reportFailedOperation { setBudget(category, monthlyLimitAmount, alertThresholdPercent) }
        }
    }

    /** FASE 3.1: hapus anggaran kategori (lokal + cloud). */
    fun deleteBudget(category: String) {
        viewModelScope.launch {
            runCatching { repository.deleteBudget(category) }.onFailure { e ->
                Log.w("MainViewModel", "Hapus anggaran gagal", e)
                reportFailedOperation { deleteBudget(category) }
            }
        }
    }

    /** FASE 3.2: simpan aturan transaksi berulang (validasi & sync di repository). */
    fun saveRecurringRule(
        cloudId: String?,
        title: String,
        type: String,
        category: String,
        amount: Double,
        cadence: String,
        dayOfCycle: Int,
        autoPost: Boolean,
        isActive: Boolean
    ) {
        val retry = {
            saveRecurringRule(
                cloudId, title, type, category, amount, cadence, dayOfCycle, autoPost, isActive
            )
        }
        viewModelScope.launch {
            val ok = runCatching {
                repository.saveRecurringRule(
                    cloudId = cloudId,
                    title = title,
                    type = type,
                    category = category,
                    amount = amount,
                    cadence = cadence,
                    dayOfCycle = dayOfCycle,
                    autoPost = autoPost,
                    isActive = isActive,
                    loggedBy = activeSender.value.ifBlank { "Sistem" }
                )
            }.getOrDefault(false)
            if (!ok) reportFailedOperation(retry)
        }
    }

    /** FASE 3.2: hapus aturan transaksi berulang (lokal + cloud). */
    fun deleteRecurringRule(cloudId: String) {
        viewModelScope.launch {
            runCatching { repository.deleteRecurringRule(cloudId) }.onFailure { e ->
                Log.w("MainViewModel", "Hapus aturan berulang gagal", e)
                reportFailedOperation { deleteRecurringRule(cloudId) }
            }
        }
    }

    /** Parse backup (tanpa mengubah data). null kalau rusak / bukan Nyachat / format baru /
     *  backup terenkripsi tanpa passphrase yang benar. */
    fun parseRestore(json: String, passphrase: String? = null): BackupData? =
        DataExporter.parseBackupJson(json, passphrase)

    /** Terapkan hasil parse backup ke data lokal + cloud. Return true kalau berhasil. */
    suspend fun restoreParsedBackup(data: BackupData): Boolean =
        try {
            repository.restoreBackup(
                data.messages, data.transactions, data.budgets, data.recurringRules
            )
            true
        } catch (e: Exception) {
            Log.w("MainViewModel", "Restore gagal", e)
            false
        }
}
