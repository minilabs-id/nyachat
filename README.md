# NyaChat

**Nyatat keuangan cukup dengan Chat** — aplikasi pencatatan keuangan pribadi dan keluarga berbasis chat, ditulis ulang sebagai aplikasi web **React + TypeScript + Vite + Tailwind CSS**.

## Fitur Utama

- **Diskusi (Chat Keuangan)**:
  - Catat transaksi langsung lewat bahasa alami Indonesia (`Makan siang 25.000`, multi-transaksi dalam satu pesan, tanggal relatif seperti `kemarin` atau `lusa`).
  - Deteksi otomatis berbasis parser heuristik lokal dan opsi **AI BYOK** (Gemini / OpenRouter) termasuk pembacaan foto struk/nota.
  - Balas pesan (reply quote), edit/hapus dengan **Urungkan** (Undo), salin teks, lampiran foto/PDF, status centang baca, dan **Tanya AI (`✨`)** langsung di ruang diskusi.
- **Rekap Keuangan**:
  - Ringkasan Pemasukan, Pengeluaran, dan Saldo per bulan dengan stepper bulan.
  - Grafik donat SVG 7 kategori teratas + `Lainnya` lengkap dengan perbandingan bulan lalu (MoM).
  - Wawasan Mingguan otomatis serta dialog laporan **Audit Keuangan** dan **Analisis Bulanan**.
  - Tambah, edit, hapus, dan filter transaksi berdasarkan tipe maupun kategori.
- **Workspace Bersama (PIN 8 Digit)**:
  - Buat workspace baru atau gabung dengan PIN 8 digit, lengkap dengan proteksi rate-limit percobaan PIN (`PinAttemptLimiter`), persetujuan anggota oleh pemilik, perubahan peran (`Pemilik` / `Anggota`), label anggota, dan sinkronisasi antar-tab melalui `BroadcastChannel`.
- **Keamanan, Backup & Ekspor**:
  - Ekspor rekapan ke **CSV** (pemisah titik koma `;` siap Excel Indonesia).
  - Ekspor & pulihkan **Backup JSON** standar atau terenkripsi **AES-256-GCM** (derivasi kunci PBKDF2-HMAC-SHA256 600.000 iterasi di browser melalui Web Crypto API).
  - Mode Gelap / Terang dan konfigurasi kunci API lokal.

## Menjalankan Secara Lokal

```bash
npm install
npm run dev
```

Aplikasi berjalan di `http://localhost:3000`.

### Skrip Lainnya

- `npm run build` — membangun bundel produksi di `dist/`
- `npm run lint` — menjalankan ESLint pada `src/`
- `npm run typecheck` — memeriksa tipe TypeScript (`tsc --noEmit`)
- `npm run lint:rules` — memvalidasi `firestore.rules`

## Arsitektur Web vs Versi Android Asli

Versi web ini menyimpan data workspace, pesan, transaksi, dan kunci API secara lokal di `localStorage` dengan sinkronisasi lintas-tab (`BroadcastChannel`) dan Web Crypto API untuk enkripsi backup. Integrasi yang bergantung pada layanan native Android (Google Play Billing untuk upgrade Pro, Google Drive AppData, Room SQLite, serta Firebase Cloud Messaging) diadaptasi menjadi alur lokal/ekspor berkas dan placeholder UI.
