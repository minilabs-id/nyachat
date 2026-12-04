# 🗺️ Spesifikasi Teknis Pengembangan Nyachat Android (Fase 1 – Fase 3)

Dokumen desain teknis sebagai pegangan implementasi saat mengerjakan repositori
Android (`app/` di `minilabs-id/nyachat`) dan backend Firebase.

> **Status Eksekusi di Ruang Kerja Ini:** Seluruh komponen backend, Security Rules
> (`firestore.rules`, `storage.rules`), Cloud Functions (`functions/index.js` — 15
> fungsi + 19 unit test), pengujian emulator Security Rules (`rules.test.mjs` — 7
> test Firestore & Storage Emulator), dan workflow CI (`.github/workflows/*`) untuk
> **Fase 1, Fase 2, dan Fase 3** sudah **selesai dieksekusi & terverifikasi**.
> Kode aplikasi Android (`app/**/*.kt`) tidak berada di ruang kerja ini dan siap
> menyambung ke kontrak backend di bawah pada repositori Android `minilabs-id/nyachat`.

---

## 1. Fase 1 — Hardening Lokal, Error Sync, & AI Reliability

### 1.1 Enkripsi Database Lokal (`SQLCipher` + Keystore)
- **Masalah:** Room SQLite menyimpan riwayat pesan dan transaksi secara plaintext
  di penyimpanan internal aplikasi.
- **Desain:**
  1. Tambah dependensi `net.zetetic:sqlcipher-android` + `androidx.sqlite:sqlite-ktx`.
  2. Saat startup (`SecureStorage`), bangkitkan 32-byte random passphrase
     (`ROOM_DB_PASSPHRASE`), simpan terenkripsi lewat Android Keystore (`AES/GCM`),
     dan gunakan `SupportOpenHelperFactory(passphraseBytes)` pada
     `Room.databaseBuilder(...)`.
  3. **Migrasi non-destruktif dari Room plaintext lama:** deteksi apakah file
     `nyachat.db` lama belum terenkripsi (`PRAGMA cipher_version` / header SQLite
     `"SQLite format 3\0"`), lalu ekspor ke file terenkripsi via `sqlcipher_export`
     secara atomik sebelum `RoomDatabase` dibuka UI.
- **Uji:** instrumented test migrasi `plaintext → SQLCipher` + cek file DB tidak
  memuat string `"SQLite format 3"`.

### 1.2 Penanganan `PendingOp` saat `PERMISSION_DENIED`
- **Masalah:** `FirestoreSyncManager` membuang antrean `PendingOp` secara diam-diam
  setiap kali mendapat `PERMISSION_DENIED` (diasumsikan member di-kick).
- **Alur Baru:**
  ```
  executeOp(op) → PERMISSION_DENIED
    ├─ cek members/{uid}.get(SERVER)
    │    ├─ doc tidak ada / family tidak ada → memang di-kick → hapus op + stop sync
    │    └─ doc masih ada → BUKAN di-kick (bug skema / batas waktu edit 24h / dll.)
    │         ├─ tandai op.status = FAILED_PERM + op.lastErrorCode
    │         └─ tampilkan banner/snackbar "Sebagian perubahan gagal disinkronkan"
    │            (jangan diam-diam dibuang!)
  ```
- **Schema Room (`PendingOp`):** tambah kolom `status` (`PENDING`, `FAILED_PERM`)
  dan `attemptCount` agar op gagal permanen tidak memblokir antrean berikutnya
  (*head-of-line blocking*).

### 1.3 Structured JSON & Task Routing di `aiComplete`
- **Backend (`functions/index.js` — sudah siap & backwards-compatible):**
  - `aiComplete` kini menerima parameter opsional `taskType` (`'parse' | 'vision' | 'report' | 'chat'`),
    `responseMimeType` (`'application/json' | 'text/plain'`), dan `responseSchema`
    (objek skema JSON ≤ 8.000 char).
  - Bila `responseSchema` dikirim, server memprioritaskan Gemini dengan
    `generationConfig.responseMimeType` + `responseSchema`, lalu fallback ke OpenRouter.
  - Logging mencatat `task=`, `model=`, `ms=`, dan `len=` tanpa pernah menulis isi
    pesan atau nominal user.
- **Sisi Klien (`RelayAiService.kt` & `GeminiService.kt`):**
  - Kirim `taskType = "parse"` + `responseSchema` transaksi saat ekstraksi chat.
  - Pertahankan `mergeAiWithHeuristic` sebagai jaring pengaman ketika AI hanya
    mengembalikan sebagian nominal pada pesan campuran.

### 1.4 Emulator Security Rules Tests (`@firebase/rules-unit-testing`) — **[SELESAI]**
- File `rules.test.mjs` di root repo dijalankan lewat `npm run test:rules`
  (Firestore + Storage Emulator) dengan skenario terverifikasi:
  - Tolak `families.create` jika `plan == 'pro'` atau tanpa `pinClaims` valid.
  - Izinkan `members.update` saat `avatarBytes == null` (mencegah runtime crash).
  - Tolak `members.update` oleh owner dengan `role = 'superadmin'` atau self-demote.
  - Izinkan `transactions.delete` oleh `authorUid == uid` **dan** `owner`, tolak member lain.
  - Tolak `receipts.update` jika `updatedAt != request.time` atau array menyusut.
  - Tolak `storage.rules` baca `.jpg` jika doc `messages/{cloudId}` sudah dihapus
    (memakai `/databases/(default)/documents/...` lintas-layanan yang valid).

---

## 2. Fase 2 — Evolusi Workspace & Multi-Device E2EE

### 2.1 Pisahkan `workspaceId` (UUID) dari Kode Undangan (`invites/{code}`)
- **Masalah:** ID dokumen `families/{familyId}` saat ini memakai PIN 8 digit permanen,
  sehingga kode undangan tidak bisa diganti/dicabut saat bocor.
- **Skema Firestore Baru:**
  ```
  families/{workspaceId}            // workspaceId = UUID v4 permanen
    ownerId: string
    name: string
    plan: "free" | "pro"
    activeInviteCode: string        // opsional, untuk tampilkan ke owner
    createdAt: timestamp

  invites/{inviteCode}              // 8 digit atau alfanumerik 8-10 char
    workspaceId: string
    createdBy: string
    expiresAt: timestamp            // TTL 24 jam / 7 hari (atau null utk manual revoke)
    maxUses: number                 // mis. 0 (unlimited selama aktif) atau 1 (sekali pakai)
    uses: number
    revoked: boolean
  ```
- **Rules & Functions (`firestore.rules` + `functions/index.js`) — [SELESAI]:**
  - `invites/{inviteCode}`: `allow read, write: if false;` (anti-enumerasi kode undangan).
  - Callable **`createWorkspace`**: membuat `families/{workspaceId}` (UUID v4), `members/{uid}` owner, `devices/{uid}_{deviceId}` (opsional), dan `invites/{inviteCode}` secara atomik.
  - Callable **`resolveAndRequestJoin({ inviteCode, name, email, photoUrl, fcmToken })`**:
    verifikasi throttle `pinAttempts/{uid}` lebih dulu (termasuk saat kode salah), cari `invites/{inviteCode}`, pastikan `!revoked && expiresAt > now && uses < maxUses`, periksa kapasitas `plan`, lalu tulis `families/{workspaceId}/joinRequests/{uid}` secara atomik tanpa membocorkan `workspaceId` atau identitas owner ke pemohon sebelum disetujui!
  - Callable **`rotateWorkspaceInvite({ workspaceId, ttlHours, maxUses })`**: hanya owner, mencabut kode lama (`revoked: true`) dan menerbitkan `inviteCode` baru.
  - `approveJoinAtomic` otomatis menambah `uses` kode undangan terkait, dan `cleanupDeletedFamily` otomatis membersihkan dokumen `invites` milik workspace yang dihapus.
- **Kompatibilitas Mundur:** Workspace lama dengan ID 6/8-digit tetap didukung lewat fallback `resolveAndRequestJoin` dan `reservePin`/`registerPinAttempt`.

### 2.2 E2EE Per-Perangkat (`uid_deviceId`) & Recovery Key
- **Masalah:** 1 keypair X25519 per `uid` menyebabkan pesan ephemeral terhapus saat
  perangkat ke-1 mengirim ACK sebelum perangkat ke-2 milik akun yang sama menerima pesan.
- **Skema Baru:**
  ```
  families/{workspaceId}/devices/{uid}_{deviceId}
    uid: string
    deviceId: string                // UUID persisten di EncryptedSharedPreferences
    e2eePubKey: string              // X25519 public key perangkat ini
    e2eeKeyVersion: number
    lastActiveAt: timestamp

  families/{workspaceId}/e2eeKeys/{uid}_{deviceId}
    uid: string
    deviceId: string
    e2eeKeyBytes: string            // group key di-wrap khusus public key perangkat ini
    e2eeKeyVersion: number
    keyEpoch: number

  families/{workspaceId}/messages/{cloudId}/deliveries/{uid}_{deviceId}
    uid: string
    deviceId: string
    deliveredAt: timestamp
  ```
- **Rules & Cleanup Server (`firestore.rules` + `functions/index.js`) — [SELESAI]:**
  - `families/{workspaceId}/devices/{uid}_{deviceId}` tervalidasi ketat per `uid`+`deviceId` (`^[A-Za-z0-9_-]{8,64}$`), `e2eePubKey`, dan `lastActiveAt == request.time`.
  - `e2eeKeys` & `deliveries` mendukung ID per-perangkat `{uid}_{deviceId}` sekaligus tetap kompatibel penuh dengan ID legacy `{uid}`.
  - `cleanupDeliveredMessage` & `cleanupOnMemberRemoved` memakai evaluator hybrid `isMessageFullyAcked` (menunggu semua perangkat aktif `lastActiveAt <= 30 hari`, serta membersihkan `devices` & `e2eeKeys` saat anggota keluar/dihapus), dan `notifyChatMessage` mengirim FCM multicast ke token `members` + `devices` dengan deduplikasi.
- **Recovery / Ganti HP:**
  - Saat setup auto-backup Drive, ikut sertakan `e2eePrivateKey` yang dienkripsi
    dalam amplop AES-256-GCM (`BackupCrypto`), sehingga restore backup Drive di HP
    baru otomatis memulihkan kemampuan membaca arsip dan pesan tertunda.

---

## 3. Fase 3 — Fitur Inti Keuangan Keluarga

### 3.1 Anggaran (Budget) per Kategori — **[Rules Selesai, Klien Room Menyusul]**
- **Room Entity baru (`category_budgets`):**
  `id`, `familyId`, `category`, `monthlyLimitAmount` (Double tersnap `normalizeAmount`),
  `alertThresholdPercent` (default `80`), `updatedAt`.
- **Sinkronisasi (E2EE) & Rules (`firestore.rules` — SELESAI):** payload budget dienkripsi AES-GCM di koleksi
  `families/{workspaceId}/budgets/{categoryKey}` dengan LWW `updatedAt` (atau plaintext tervalidasi).
- **UI & Notifikasi:** progress bar hijau/kuning/merah di `RekapScreen` + notifikasi
  lokal melalui `WorkManager` saat total pengeluaran kategori melewati ambang 80% / 100%.

### 3.2 Transaksi Berulang (`recurring_rules`) — **[Rules Selesai, Klien Room/WorkManager Menyusul]**
- **Room Entity baru (`recurring_rules`):**
  `id`, `familyId`, `title`, `amount`, `type`, `category`, `cadence` (`WEEKLY` / `MONTHLY`),
  `dayOfCycle`, `nextRunAt`, `autoPost` (boolean), `isActive`.
- **Sinkronisasi & Rules (`firestore.rules` — SELESAI):** koleksi `families/{workspaceId}/recurringRules/{ruleId}` mendukung payload E2EE (`msgVersion == 1`) maupun plaintext tervalidasi dengan kepemilikan `authorUid`.
- **Eksekusi:** `WorkManager` harian (`PeriodicWorkRequest` 24 jam) mengecek aturan
  jatuh tempo → membuat transaksi + pesan chat bertanda `"otomatis"` (atau memunculkan
  notifikasi konfirmasi 1 ketuk bila `autoPost = false`).

### 3.3 Grafik Tren Multi-Bulan
- Tambah agregator `MultiMonthTrendAnalytics.kt` (murni JVM + unit test invariant uang)
  untuk menghitung total Pemasukan, Pengeluaran, dan Net Cashflow 6 bulan terakhir.
- Tampilkan di `RekapScreen` (`RekapCharts.kt`) + golden snapshot Roborazzi dark/light mode.
