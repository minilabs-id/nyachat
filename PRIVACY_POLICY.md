# Kebijakan Privasi — Nyachat

Terakhir diperbarui: 3 Desember 2026

Kebijakan privasi ini menjelaskan bagaimana aplikasi **Nyachat** ("aplikasi", "kami")
mengumpulkan, menggunakan, dan melindungi data Anda. Dengan menggunakan aplikasi ini,
Anda menyetujui praktik yang dijelaskan di bawah ini.

## 1. Data yang Kami Proses

- **Pesan dan riwayat pembicaraan** yang Anda atau anggota keluarga ketik, termasuk
  pesan yang berisi catatan keuangan (nominal, kategori, jenis transaksi).
- **Transaksi keuangan** (pemasukan/pengeluaran, kategori, deskripsi, pencatat) yang
  direkam secara manual atau terdeteksi dari pesan.
- **Lampiran** (foto nota belanja dan dokumen seperti PDF/invoice) yang Anda lampirkan.
- **Informasi akun Google** (nama tampilan dan alamat email) yang digunakan untuk
  masuk (sign-in).
- **Kunci API AI** yang Anda masukkan secara manual di menu Pengaturan (lihat bagian 5).

## 2. Penggunaan Data

Data digunakan untuk:

- Menyimpan dan menampilkan riwayat chat serta rekap keuangan Anda;
- Menyinkronkan data workspace keluarga antar perangkat yang menggunakan PIN yang sama;
- Menganalisis pesan untuk deteksi otomatis transaksi keuangan (dengan bantuan AI);
- Membuat laporan/analisis keuangan dan saran hemat;
- Membuat cadangan (backup) ke Google Drive (jika Anda memilih);
- Memperbarui aplikasi (hanya di versi pengembangan/debug).

## 3. Penyimpanan Data

- **Data lokal:** Sebagian besar data (pesan, transaksi, lampiran) disimpan secara
  lokal di perangkat Anda dalam database aplikasi ("Room") dalam bentuk terbaca.
  Lampiran di-namespace per workspace (folder `filesDir/attachments/<PIN>/`) sehingga
  ganti workspace tidak menghapus lampiran workspace lain.
- **Cloud (Firebase Firestore):** Jika Anda mengaktifkan sinkronisasi, pesan dan
  transaksi disinkronkan ke cloud Firebase. Cloud dipetakan berdasarkan **PIN keluarga**
  (bukan nama atau identitas pribadi). Akses dilindungi dengan wajib masuk menggunakan
  akun Google dan aturan keamanan Firestore.
  Sinkronisasi memakai **last-writer-wins deterministik berbasis server timestamp**
  (`FieldValue.serverTimestamp()`) — immune terhadap selisih jam antar-perangkat.
- **Cloud (Firebase Storage):** Foto lampiran nota diunggah ke Storage dalam bentuk
  terkompresi dan **terenkripsi end-to-end (AES-GCM)** (sejak r1.7.0) agar dapat
  diunduh anggota workspace lain; foto disimpan agar riwayat chat tetap utuh di
  perangkat baru dan dihapus dari Storage saat pesan dihapus manual atau
  workspace dihapus. Lampiran PDF tetap tersimpan lokal di perangkat saja.
- **End-to-End Encryption:** Sejak versi r1.7.0, pesan dan transaksi baru **dienkripsi
  di perangkat Anda** sebelum dikirim ke server. Server hanya menyimpan ciphertext —
  isi chat tidak dapat dibaca oleh siapa pun tanpa kunci yang disimpan di perangkat
  anggota workspace. Pesan lama (dibuat sebelum r1.7.0) tetap tersimpan dalam bentuk
  yang sama seperti saat dibuat.
- **Riwayat chat terenkripsi persisten:** Pesan disimpan di server hanya sebagai
  ciphertext (server tidak dapat membacanya) agar perangkat baru/install ulang
  dapat memulihkan riwayat dan konteks transaksi. Konten dihapus saat Anda
  menghapus pesan secara manual atau menghapus workspace. Marker tanda baca
  (`receipts`, hanya berisi uid tanpa konten) disimpan selama pesan ada dan
  ikut dihapus saat pesan atau workspace dihapus.
- **Google Drive:** Jika Anda memilih backup ke Google Drive, salinan data chat dan
  transaksi disimpan di akun Google Drive Anda.
  Auto-backup harian sekarang jalan walau enkripsi aktif — pakai passphrase otomatis
  dari Android Keystore (tidak ada interaksi manual; data tetap terenkripsi saat upload).

## 4. Akun Google

Anda masuk menggunakan akun Google (melalui Credential Manager / Firebase Authentication).
Kami menyimpan nama tampilan dan alamat email untuk identifikasi di dalam workspace, dan
menggunakannya sebagai syarat akses ke cloud. Kami tidak memposting ke akun Anda tanpa izin.

## 5. Pemrosesan AI (BYOK & Relay Server)

Fitur kecerdasan buatan (AI) mendukung dua mode berikut:
1. **BYOK ("Bring Your Own Key")** — jika Anda memasukkan kunci API sendiri di menu
   Pengaturan untuk **Google Gemini** atau **OpenRouter**, kunci tersebut disimpan hanya
   di perangkat Anda (Android Keystore) dan permintaan dikirim langsung dari perangkat
   Anda ke penyedia AI pilihan Anda.
2. **Relay AI Server (opsional / fallback tanpa kunci BYOK)** — jika Anda tidak mengisi
   kunci API sendiri, permintaan pemrosesan pesan/foto nota diteruskan melalui layanan
   backend **Firebase Cloud Functions (`aiComplete`)** milik aplikasi ke penyedia AI
   pihak ketiga (OpenRouter / Google Gemini) menggunakan kunci server. Server hanya
   meneruskan permintaan secara sementara untuk menghasilkan respons, menerapkan pembatasan
   laju (`rateLimits`), dan **tidak mencatat isi pesan maupun nominal keuangan ke log**.
3. **Heuristik offline lokal** — jika Anda offline atau penyedia AI tidak tersedia,
   deteksi transaksi berjalan sepenuhnya secara lokal di perangkat tanpa mengirim data
   ke jaringan.

- Pemrosesan melalui penyedia AI pihak ketiga tunduk pada **Ketentuan dan Kebijakan Privasi
  Google AI dan OpenRouter**.
- Aplikasi ini menghasilkan laporan/parsing dengan mengirim isi pesan atau foto nota Anda
  ke penyedia AI saat fitur AI digunakan. Sebaiknya jangan menulis informasi pribadi sensitif
  (nomor identitas, data kesehatan, data anak di bawah umur) di dalam pesan.
- **Transparansi asal deteksi:** badge transaksi di chat menampilkan label **"AI"** (diproses
  Gemini/OpenRouter/relay) atau **"heuristik"** (mesin aturan lokal/offline fallback) — Anda
  selalu tahu nilai diproses mesin mana.

## 6. Izin yang Digunakan

- **Internet:** untuk masuk dengan Google, sinkronisasi cloud, backup Drive, dan pemrosesan AI.
- **Kamera / Galeri:** untuk mengambil/memilih foto nota (hanya saat Anda melampirkan).

## 7. Penghapusan Data

- **Data lokal per perangkat:** Anda dapat menghapus semua data lokal, lampiran, dan cloud
  melalui menu **Pengaturan → Keluar → "Keluar & Hapus Data"**.
- Startup ini juga menyediakan penghapusan akun/data sesuai ketentuan Google Play: dengan
  memilih "Keluar & Hapus Data", seluruh data lokal dan data workspace di cloud dihapus
  secara permanen dan tidak dapat dipulihkan.
- Menghapus aplikasi dari perangkat tidak serta-merta menghapus data cloud yang sudah
  tersinkron; gunakan fitur penghapusan di dalam aplikasi untuk menghapus data cloud.

## 8. Keamanan

- Akses cloud memerlukan login Google dan dibatasi oleh aturan keamanan Firebase.
- **Enkripsi end-to-end:** isi pesan & transaksi dienkripsi di perangkat sebelum
  mencapai server (lihat bagian 3). Kunci pembongkar disimpan di Android Keystore
  tiap perangkat anggota workspace.
- Kami tidak menyimpan kunci API AI atas nama Anda; kunci disimpan di perangkat Anda.
- Namun, mohon dipahami bahwa saat Anda berbagi **PIN keluarga**, siapa pun yang memiliki
  PIN tersebut dapat mengakses workspace yang sama.

## 9. Data Anak

Aplikasi ini tidak ditujukan untuk anak-anak di bawah umur yang disyaratkan peraturan,
dan kami tidak dengan sengaja mengumpulkan data anak-anak. Jangan menyertakan data
anak-anak dalam pesan.

## 10. Perubahan Kebijakan

Kami dapat memperbarui kebijakan ini dari waktu ke waktu. Versi terbaru akan selalu
tersedia di halaman ini dengan tanggal pembaruan di bagian atas.

## 11. Kontak

Untuk pertanyaan tentang privasi, hubungi kami melalui halaman proyek ini di GitHub.

---

_Disarankan untuk direview oleh pihak berwenang/layanan hukum sebelum dipublikasikan di
Google Play._