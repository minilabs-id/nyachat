# Plan Eksekusi "Full Spark" — Nyachat berjalan penuh tanpa Cloud Functions (Blaze)

> Status: **rencana siap eksekusi**. Prinsip: data & arsitektur tidak berubah
> (Firestore + Storage + E2EE + Room tetap). Hanya 10 callable + 5 trigger
> Functions yang diganti jalur klien murni di Firestore.

---

## 1. Kenapa

Deploy Functions gagal permanen karena project `nyachat-in` belum Blaze (403
billing). Di Spark (gratis), Firestore/Auth/Storage/FCM tetap jalan. Fitur yang
mati tanpa Functions hanya alur *workspace lifecycle* + relay AI + billing Play.

Relay AI sudah aman: klien BYOK (Gemini/OpenRouter) dulu, relay hanya lapisan
opsional, heuristik offline selalu ada. Billing Play belum pernah rilis dan
hanya mengubah field `plan` — dibekukan.

## 2. Inventaris dependensi Functions

| # | Callable / trigger | Pemakai | Pengganti Spark |
|---|---|---|---|
| 1 | `reservePin` | `ensureOwnerWorkspace`, `createWorkspaceWithInvite` | **Hapus**. Buat `families/{pin}` langsung dari klien; rules `claimToken` → longgar (PIN = 8 digit, cek dokumentasi/UI). |
| 2 | `createWorkspace` | `createWorkspaceWithInvite` | Klien membuat uuid v4 + `families/{uuid}` + member owner + field `inviteCode` (UUID uppercase 8 char pertama) + `inviteExpiresAt`. |
| 3 | `resolveAndRequestJoin` | `MembershipGateScreen` (join) | Klien: input PIN/kode → tulis `joinRequests/{uid}` di `families/{code}` (fallback: lookup kode undangan gagal → coba PIN legacy). `registerPinAttempt` diganti limiter lokal + rules `requestedAt`. |
| 4 | `registerPinAttempt` | `requestJoin` | **Hapus**. Rate limit lokal sudah ada (`PinAttemptLimiter`); rules `joinRequests.create` lepas syarat `pinAttempts`. |
| 5 | `approveJoinAtomic` | `approveJoin` | Klien owner lewat `db.runTransaction`: baca `joinRequests/{uid}`, cek kapasitas via `memberLimitFor(plan)` (klien), tulis `members/{uid}` (rules owner sudah mengizinkan!), hapus joinRequest, `E2eeSyncManager.wrapForNewMember(uid)`. |
| 6 | `leaveWorkspaceAtomic` | `leaveWorkspace` | Klien lewat transaksi: baca member diri, bila owner cek owner lain (query member — owner boleh baca); tolak bila owner terakhir; hapus `members/{uid}` (rules self-delete sudah mengizinkan). |
| 7 | `rotateWorkspaceInvite` | `ManageMembersScreen` tombol rotasi | **Nonaktifkan**: kode undangan = `inviteCode` di doc keluarga, owner bisa ubah lewat update (rules `update` family tambah field `inviteCode`). Atau sembunyikan tombol. |
| 8 | `setWorkspacePlan` + `verifyPlayPurchase` | `PlayBillingDialog`, `setPlan` | **Nonaktifkan/dikunci**: upgrade Pro dimatikan di UI (Spark tidak menjual). `membership` tetap free. |
| 9 | `aiComplete` (relay) | `RelayAiService` | **Biarkan mati**: `RelayAiService.isAvailable()` sudah fail-safe (cek `NOT_FOUND` → fallback BYOK/heuristik). Tidak perlu ubah. |
| 10 | `notifyChatMessage` (trigger) | FCM push realtime | **Tidak ada push**. Chat tetap realtime saat app terbuka (snapshot listener). Opsional: FCM lokal tidak bisa dorong tanpa server. Copy `ux_*` tidak berubah. |
| 11 | `handleJoinRequest` (trigger) | Notifikasi keputusan join | Hilang. Klien pemohon sudah polling/`waitForWorkspaceApproval`; owner approve manual → member muncul → gate lolos. |
| 12 | `cleanupReceipt` / `cleanupDeliveredMessage` / `cleanupDeletedFamily` / `cleanupOnMemberRemoved` | Pemeliharaan | **Tidak ada** (sudah no-op / kosmetik). Hapus riwayat manual tetap jalan. |

**Tidak berubah sama sekali**: Firestore realtime sync, E2EE (wrap/rotasi/epoch),
Room cache, offline PendingOp, backup Drive, update GitHub, share/attachment.

## 3. Perubahan Firestore Rules (`firestore.rules`)

1. `families/{familyId}` **create**: hapus syarat `claimToken` + `pinClaims`.
   Tambah: `request.resource.data.ownerId == request.auth.uid`,
   `familyId.matches('^[0-9]{8}$')` **atau** `familyId.matches('^[0-9a-f-]{36}$')`
   (UUID), `plan` hanya `'free'`, `name <= 100`, `inviteCode` opsional
   `^[A-Z0-9]{6,12}$`, `inviteExpiresAt` opsional number.
2. `families/{familyId}` **update**: owner boleh ubah `name` + `inviteCode` +
   `inviteExpiresAt` (bukan `plan`/`ownerId`).
3. `families/{familyId}/joinRequests/{uid}` **create**: hapus
   `exists(pinAttempts/...)` & `count <= 8`; tetap `!isMember`,
   `requestedAt` valid, `uid == auth.uid`. Update/delete tidak berubah.
4. `families/{familyId}/members/{uid}`:
   - **create**: owner tetap boleh; pemohon sendiri hanya boleh create bila
     `role == 'owner'` dan `ownerId == auth.uid` (bootstrap) — tetap.
   - **delete**: self-delete tetap; owner delete tetap (guard owner terakhir
     dicek klien; rules tidak bisa COUNT).
5. `pinAttempts/{uid}` & `pinClaims/{id}`: biarkan mati (allow write false).
6. Test rules: update `rules.test.mjs` — create keluarga tanpa `claimToken`
   **succeeds** (dengan ownerId sendiri), create keluarga dengan ownerId orang
   lain **fails**, create joinRequest tanpa `pinAttempts` **succeeds**;
   delete/update transaksi tetap; tambah uji leave self-delete.

## 4. Perubahan Klien

### 4.1 Workspace baru (`MembershipManager.createWorkspaceWithInvite`)
- Tidak panggil Functions. Buat `workspaceId = UUID.randomUUID()` (atau PIN
  8 digit legacy? — tetap UUID sesuai FASE 2.1), `inviteCode = 8 char A-Z0-9`
  acak, `expiresAt = now + 7 hari`.
- Tulis `families/{workspaceId}`: `ownerId`, `name`, `plan='free'`,
  `inviteCode`, `inviteExpiresAt`, `createdAt=serverTimestamp`.
- Tulis `members/{uid}` dengan `role='owner'`, `name`, `email`, `photoUrl`,
  `fcmToken`.
- Guard `collectionGroup(members).whereEqualTo(uid).role == owner` tetap di
  klien (1 akun = 1 workspace owner).
- Return `CreateWorkspaceResult.Success(workspaceId, inviteCode, expiresAt)`.

### 4.2 Join (`resolveAndJoinByInvite`)
- Input dinormalisasi. Bila `isValidInviteCode` (6–12 A-Z0-9): coba
  `db.collectionGroup("families")`? Tidak bisa query `inviteCode` lintas doc
  tanpa index collectionGroup. Alternatif sederhana: **kode undangan = 8 digit
  PIN** (`familyId`), sama seperti legacy. Bila user memasukkan kode 8 char
  alfanumerik → tampilkan pesan "gunakan PIN 8 digit dari pemilik" (atau coba
  `families/{code.uppercase()}` sebagai doc id).
- Tulis `joinRequests/{uid}` di `families/{pin}` dengan `uid`, `name`, `email`,
  `photoUrl`, `fcmToken`, `requestedAt` (number ms).
- Error `PERMISSION_DENIED` (keluarga tidak ada) → `NotFound`; sudah ada →
  `AlreadyRequested`; sudah anggota → `AlreadyMember` (cek dulu `members/{uid}`).
- `MembershipGateScreen`: hapus pemanggilan `resolveAndRequestJoin`; panggil
  `resolveAndJoinByInvite` versi baru (signature sama) dan
  `waitForWorkspaceApproval` sudah polling `collectionGroup members`.

### 4.3 Approve (`approveJoin`)
- Owner: `db.runTransaction` — baca `families/{pin}` (plan), hitung member
  dari `members` (list), cek `memberLimitFor(plan)`, tulis `members/{uid}` dari
  data `joinRequests/{uid}` (name/email/photoUrl/fcmToken, role='member'), hapus
  joinRequest. Gagal penuh → `WORKSPACE_FULL`, selain itu `FAILED`.
- Setelah commit → `E2eeSyncManager.wrapForNewMember(uid)` (sudah ada).
- Update UI snackbar tetap.

### 4.4 Leave (`leaveWorkspace`)
- Klien: `members/{pin}/{myUid}` baca; `members` query untuk cek owner lain.
  Bila saya owner dan `owners <= 1` → `NEED_OWNER_TRANSFER`; else delete doc
  sendiri. Return `LEFT`/`FAILED`.

### 4.5 Kode undangan (`rotateInviteCode`)
- Ganti ke update Firestore: generate 8 char baru, update `inviteCode` +
  `inviteExpiresAt` di `families/{pin}` (rules update owner). Return
  `InviteInfo(code, expiresAt)`. Tanpa Functions. (Jika mau: tetap 8 alfanumerik.)

### 4.6 Upgrade Pro & Play Billing
- `setPlan`/`PlayBillingDialog`: jangan panggil callable; tampilkan pesan
  "Upgrade tidak tersedia di mode Spark" atau sembunyikan tombol upgrade di
  `PlanCard`. `PlanCard` tombol bisa tetap ada dengan dialog copy baru.
- `PlayBillingManager.launchBillingFlow` jangan panggil `verifyPlayPurchase` —
  bisa di-no-op. (Flavor play tidak dirilis.)

### 4.7 MembershipGateScreen
- Owner: `ensureOwnerWorkspace` sekarang tidak pakai `reservePin`; buat
  langsung.
- Member: `resolveAndJoinByInvite` baru; `waitForWorkspaceApproval` tetap.

### 4.8 Copy / UI
- `pin_create_warning`, `pin_share_hint`: "kode undangan bisa diubah kapan saja
  di Kelola Anggota" (benar karena rotate via update).
- Hapus teks yang menjanjikan notifikasi push (`notif` copy tidak diubah —
  notifikasi lokal WorkManager tetap jalan untuk anggaran/berulang).
- Optional: banner kecil "Mode Spark: undangan via PIN".

## 5. Yang tidak dikerjakan (sengaja)
- Relay AI (BYOK tetap jalan), FCM push (tidak ada), Play Billing.
- Migrasi data: **tidak perlu** — Firestore tetap sama; workspace lama tetap
  valid (ownerId + member doc sudah ada).
- Deploy Functions: tidak lagi diblokir; workflow deploy tetap ada sebagai
  opsional bila nanti mau Blaze.

## 6. Urutan commit & verifikasi

1. `rules: spark create keluarga/joinRequest tanpa Functions` + update
   `rules.test.mjs` → `npm run lint:rules` + `npm run test:rules`.
2. `feat: buat workspace & join via Firestore (tanpa Functions)` +
   `MembershipManager`/`MembershipGateScreen`/`PinConnectScreen`.
3. `feat: approve/leave/rotate invite lewat Firestore + matikan Play upgrade`.
4. Test klien: unit test murni untuk `CreateWorkspaceResult`/`InviteJoinResult`
   mapping (bila ada), build `:app:testGithubDebugUnitTest`,
   `:app:lintGithubDebug`, `:app:verifyRoborazziGithubDebug`.
5. Commit, push ke `main`, pantau CI `Build APK` (tidak ada deploy yang gagal
   karena Functions tidak diperlukan lagi; `deploy-functions.yml` hanya jalan bila
   mau, bisa dibiarkan gagal-billing tanpa memengaruhi app).

## 7. Risiko & mitigasi

| Risiko | Mitigasi |
|---|---|
| PIN bisa di-enumerasi (tanpa rate limit server) | Limiter lokal + `requestedAt` validasi + owner harus approve; PIN 8 digit acak. |
| Owner terakhir keluar → workspace yatim | Cek klien sebelum delete; rules self-delete tetap (sama seperti sebelumnya). |
| `collectionGroup(members)` untuk auto-connect | Sudah ada rule recursive-wildcard `{path=**}/members/{memberId}`. |
| Kode undangan alfanumerik tidak bisa di-resolve | Pakai PIN 8 digit sebagai kode (UI copy sudah "PIN"); `normalize()` tetap. |
| Billing/plan tetap free | Upgrade UI dimatikan; field `plan` tidak berubah. |
| E2EE key wrapping ke anggota baru | `wrapForNewMember` dipanggil setelah approve — tidak berubah. |
