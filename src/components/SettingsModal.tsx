import React, { useRef, useState } from 'react';
import {
  Bell,
  Check,
  ChevronRight,
  Copy,
  Download,
  Eye,
  EyeOff,
  FileSpreadsheet,
  KeyRound,
  Lock,
  LogOut,
  Moon,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  Sun,
  Trash2,
  Upload,
  X,
} from 'lucide-react';
import { APP_VERSION, LINKS } from '../constants/nyachat';
import { useNyaChat } from '../context/NyaChatContext';
import { formatBackupTime } from '../utils/dateLabels';
import { Avatar } from './Avatar';

export function SettingsModal() {
  const {
    settings,
    session,
    workspace,
    activeSheet,
    openSheet,
    closeSheet,
    toggleDarkMode,
    toggleChatNotifications,
    saveGeminiKey,
    saveOpenRouterKey,
    toggleBackupEncrypted,
    exportCsv,
    downloadBackupFile,
    restoreFromBackupText,
    confirmRestoreBackup,
    pendingCrossFamilyRestore,
    clearPendingCrossFamilyRestore,
    clearAllLocalData,
    logout,
    leaveWorkspace,
    showSnackbar,
  } = useNyaChat();

  const restoreInputRef = useRef<HTMLInputElement | null>(null);

  // API key dialog state
  const [keyDraft, setKeyDraft] = useState('');
  const [showKey, setShowKey] = useState(false);

  // Passphrase prompt dialogs for encrypted backup export & restore
  const [backupPassModal, setBackupPassModal] = useState(false);
  const [pass1, setPass1] = useState('');
  const [pass2, setPass2] = useState('');
  const [passErr, setPassErr] = useState<string | null>(null);

  const [restorePassModal, setRestorePassModal] = useState<{ rawText: string } | null>(null);
  const [restorePass, setRestorePass] = useState('');
  const [restorePassErr, setRestorePassErr] = useState<string | null>(null);

  const [recoveryKeyModal, setRecoveryKeyModal] = useState(false);
  const [deleteOnLogout, setDeleteOnLogout] = useState(false);
  const [pinCopied, setPinCopied] = useState(false);

  const openApiKeyDialog = (which: 'geminiKey' | 'openRouterKey') => {
    setKeyDraft(which === 'geminiKey' ? settings.geminiApiKey : settings.openRouterApiKey);
    setShowKey(false);
    openSheet(which);
  };

  const handleBackupClick = async () => {
    if (settings.backupEncrypted) {
      setPass1('');
      setPass2('');
      setPassErr(null);
      setBackupPassModal(true);
    } else {
      await downloadBackupFile();
    }
  };

  const handleConfirmEncryptedBackup = async (e: React.FormEvent) => {
    e.preventDefault();
    if (pass1.length < 8) {
      setPassErr('Passphrase minimal 8 karakter.');
      return;
    }
    if (pass1 !== pass2) {
      setPassErr('Konfirmasi passphrase tidak cocok.');
      return;
    }
    setBackupPassModal(false);
    await downloadBackupFile(pass1);
  };

  const handleRestoreFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    try {
      const text = await file.text();
      const res = await restoreFromBackupText(text);
      if (res === 'need_passphrase') {
        setRestorePass('');
        setRestorePassErr(null);
        setRestorePassModal({ rawText: text });
      } else if (res === 'invalid') {
        showSnackbar('File backup tidak valid atau rusak.', { tone: 'error' });
      }
    } catch {
      showSnackbar('Gagal membaca file backup.', { tone: 'error' });
    }
  };

  const handleConfirmRestorePass = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!restorePassModal) return;
    const res = await restoreFromBackupText(restorePassModal.rawText, restorePass);
    if (res === 'wrong_passphrase') {
      setRestorePassErr('Passphrase salah. Coba lagi.');
      return;
    }
    if (res === 'invalid') {
      setRestorePassModal(null);
      showSnackbar('File backup tidak valid atau rusak.', { tone: 'error' });
      return;
    }
    setRestorePassModal(null);
  };

  const handleCopyPin = async () => {
    if (!workspace?.pin) return;
    try {
      await navigator.clipboard.writeText(workspace.pin);
      setPinCopied(true);
      showSnackbar('PIN berhasil disalin');
      window.setTimeout(() => setPinCopied(false), 2000);
    } catch {
      showSnackbar('Gagal menyalin PIN');
    }
  };

  const handleLeaveConfirm = () => {
    const res = leaveWorkspace();
    if (!res.ok && res.error) {
      showSnackbar(res.error, { tone: 'error' });
      closeSheet();
    }
  };

  // Sub-modals rendered directly when activeSheet is one of the dedicated modal types
  if (activeSheet === 'pin' && workspace) {
    return (
      <div
        role="dialog"
        aria-modal="true"
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        onClick={closeSheet}
      >
        <div
          onClick={(e) => e.stopPropagation()}
          className="w-full max-w-sm rounded-3xl bg-surface p-6 text-center shadow-2xl space-y-4"
        >
          <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-primary-container text-primary">
            <KeyRound className="h-6 w-6" />
          </div>
          <h3 className="text-lg font-bold text-on-surface">PIN Workspace</h3>
          <p className="text-xs text-on-surface-variant">
            Bagikan PIN ini hanya kepada anggota keluarga yang kamu undang ke {workspace.name}.
          </p>
          <div className="rounded-2xl border border-outline-variant bg-bg px-4 py-3 font-mono text-2xl font-extrabold tracking-[0.22em] text-on-surface tabular-nums">
            {workspace.pin}
          </div>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={closeSheet}
              className="flex-1 rounded-2xl border border-outline-variant px-4 py-2.5 text-sm font-semibold text-on-surface"
            >
              Tutup
            </button>
            <button
              type="button"
              onClick={handleCopyPin}
              className="flex flex-1 items-center justify-center gap-1.5 rounded-2xl bg-primary px-4 py-2.5 text-sm font-semibold text-white"
            >
              {pinCopied ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}
              <span>{pinCopied ? 'Disalin' : 'Salin PIN'}</span>
            </button>
          </div>
        </div>
      </div>
    );
  }

  if (activeSheet === 'geminiKey' || activeSheet === 'openRouterKey') {
    const isGemini = activeSheet === 'geminiKey';
    const isInvalid = keyDraft.trim().length > 0 && keyDraft.trim().length < 8;
    return (
      <div
        role="dialog"
        aria-modal="true"
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        onClick={closeSheet}
      >
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (isInvalid) return;
            if (isGemini) saveGeminiKey(keyDraft);
            else saveOpenRouterKey(keyDraft);
            closeSheet();
          }}
          onClick={(e) => e.stopPropagation()}
          className="w-full max-w-md rounded-3xl bg-surface p-6 shadow-2xl space-y-4"
        >
          <h3 className="text-lg font-bold text-on-surface">
            {isGemini ? 'Kunci Gemini API' : 'Kunci OpenRouter API'}
          </h3>
          <p className="text-xs text-on-surface-variant">
            {isGemini
              ? 'Disimpan lokal di browser. Kosongkan untuk menghapus kunci.'
              : 'Opsional sebagai cadangan atau model gratis OpenRouter. Kosongkan untuk menghapus.'}
          </p>
          <div className="relative">
            <input
              type={showKey ? 'text' : 'password'}
              autoFocus
              value={keyDraft}
              onChange={(e) => setKeyDraft(e.target.value)}
              placeholder={isGemini ? 'AIzaSy...' : 'sk-or-v1-...'}
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 pr-10 font-mono text-sm text-on-surface focus:border-primary focus:outline-none"
            />
            <button
              type="button"
              onClick={() => setShowKey((s) => !s)}
              aria-label={showKey ? 'Sembunyikan kunci' : 'Tampilkan kunci'}
              className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-full p-1 text-on-surface-variant hover:bg-surface-variant"
            >
              {showKey ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
            </button>
          </div>
          {isInvalid && (
            <p className="text-xs text-error">Kunci API minimal 8 karakter.</p>
          )}
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => openSheet('settings')}
              className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
            >
              Batal
            </button>
            <button
              type="submit"
              disabled={isInvalid}
              className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white disabled:opacity-40"
            >
              Simpan
            </button>
          </div>
        </form>
      </div>
    );
  }

  if (activeSheet === 'clearData') {
    return (
      <div
        role="dialog"
        aria-modal="true"
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        onClick={closeSheet}
      >
        <div
          onClick={(e) => e.stopPropagation()}
          className="w-full max-w-sm rounded-3xl bg-surface p-6 shadow-2xl space-y-4"
        >
          <div className="flex items-center gap-2.5 text-error">
            <ShieldAlert className="h-6 w-6" />
            <h3 className="text-base font-bold text-on-surface">Hapus Semua Data?</h3>
          </div>
          <p className="text-sm text-on-surface-variant">
            Semua pesan diskusi dan catatan transaksi di workspace ini akan dihapus permanen.
            Sebaiknya buat backup JSON terlebih dahulu.
          </p>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => openSheet('settings')}
              className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
            >
              Batal
            </button>
            <button
              type="button"
              onClick={() => {
                clearAllLocalData();
                closeSheet();
              }}
              className="rounded-xl bg-error px-4 py-2 text-sm font-semibold text-white"
            >
              Hapus Semua
            </button>
          </div>
        </div>
      </div>
    );
  }

  if (activeSheet === 'leaveWorkspace') {
    return (
      <div
        role="dialog"
        aria-modal="true"
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        onClick={closeSheet}
      >
        <div
          onClick={(e) => e.stopPropagation()}
          className="w-full max-w-sm rounded-3xl bg-surface p-6 shadow-2xl space-y-4"
        >
          <h3 className="text-base font-bold text-on-surface">Keluar dari Workspace?</h3>
          <p className="text-sm text-on-surface-variant">
            Kamu akan keluar dari workspace {workspace?.name} dan kembali ke layar pemilihan PIN.
          </p>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => openSheet('settings')}
              className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
            >
              Batal
            </button>
            <button
              type="button"
              onClick={handleLeaveConfirm}
              className="rounded-xl bg-error px-4 py-2 text-sm font-semibold text-white"
            >
              Keluar
            </button>
          </div>
        </div>
      </div>
    );
  }

  if (activeSheet === 'logout') {
    return (
      <div
        role="dialog"
        aria-modal="true"
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        onClick={closeSheet}
      >
        <div
          onClick={(e) => e.stopPropagation()}
          className="w-full max-w-sm rounded-3xl bg-surface p-6 shadow-2xl space-y-4"
        >
          <h3 className="text-base font-bold text-on-surface">Logout dari Akun?</h3>
          <p className="text-sm text-on-surface-variant">
            Kamu akan keluar dari sesi akun ini dan kembali ke layar masuk.
          </p>
          <label className="flex items-start gap-2.5 rounded-2xl border border-outline-variant bg-bg p-3 text-xs text-on-surface cursor-pointer">
            <input
              type="checkbox"
              checked={deleteOnLogout}
              onChange={(e) => setDeleteOnLogout(e.target.checked)}
              className="mt-0.5 rounded accent-error"
            />
            <span>Sekalian hapus cache pesan & transaksi lokal di perangkat ini</span>
          </label>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              onClick={() => openSheet('profile')}
              className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
            >
              Batal
            </button>
            <button
              type="button"
              onClick={() => logout(deleteOnLogout)}
              className="rounded-xl bg-error px-4 py-2 text-sm font-semibold text-white"
            >
              Logout
            </button>
          </div>
        </div>
      </div>
    );
  }

  if (activeSheet === 'privacyUpdate') {
    return (
      <div
        role="dialog"
        aria-modal="true"
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        onClick={closeSheet}
      >
        <div
          onClick={(e) => e.stopPropagation()}
          className="w-full max-w-md rounded-3xl bg-surface p-6 shadow-2xl space-y-4"
        >
          <div className="flex items-center gap-2.5 text-primary">
            <ShieldCheck className="h-5 w-5" />
            <h3 className="text-base font-bold text-on-surface">Kebijakan Privasi NyaChat</h3>
          </div>
          <p className="text-sm leading-relaxed text-on-surface-variant">
            Semua pesan chat, catatan transaksi, dan kunci API disimpan secara lokal di browser
            perangkat Anda. File backup terenkripsi menggunakan AES-256-GCM dengan kunci PBKDF2
            (600.000 iterasi) sebelum diunduh. Jika memakai AI BYOK, teks dikirim langsung dari
            perangkat ke penyedia API yang Anda pilih.
          </p>
          <div className="flex items-center justify-between pt-2">
            <a
              href={LINKS.PRIVACY_POLICY}
              target="_blank"
              rel="noreferrer"
              className="text-xs font-semibold text-primary hover:underline"
            >
              Baca dokumen lengkap →
            </a>
            <button
              type="button"
              onClick={() => openSheet('settings')}
              className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white"
            >
              Tutup
            </button>
          </div>
        </div>
      </div>
    );
  }

  if (activeSheet !== 'settings') return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Pengaturan"
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/50 sm:items-center sm:p-4"
      onClick={closeSheet}
    >
      <div
        className="flex max-h-[90vh] w-full max-w-lg flex-col overflow-hidden rounded-t-3xl bg-surface shadow-2xl sm:rounded-3xl"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Header */}
        <div className="flex items-center justify-between border-b border-outline-variant px-5 py-4">
          <h2 className="text-lg font-bold text-on-surface">Pengaturan</h2>
          <button
            type="button"
            onClick={closeSheet}
            aria-label="Tutup"
            className="rounded-full p-1.5 text-on-surface-variant hover:bg-surface-variant"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="flex-1 space-y-5 overflow-y-auto px-5 py-4">
          {/* Profile Summary Card */}
          {session && (
            <button
              type="button"
              onClick={() => openSheet('profile')}
              className="flex w-full items-center justify-between rounded-2xl border border-outline-variant bg-bg px-4 py-3 text-left hover:bg-surface-variant/50 transition-colors"
            >
              <div className="flex min-w-0 items-center gap-3">
                <Avatar
                  name={session.name}
                  photoUrl={session.photoUrl}
                  customAvatarUrl={session.customAvatarUrl}
                  avatarSource={session.avatarSource}
                  size={44}
                />
                <div className="min-w-0">
                  <p className="truncate text-sm font-bold text-on-surface">{session.name}</p>
                  <p className="truncate text-xs text-on-surface-variant">{session.email}</p>
                </div>
              </div>
              <ChevronRight className="h-4 w-4 shrink-0 text-on-surface-variant" />
            </button>
          )}

          {/* Tampilan */}
          <section className="space-y-2">
            <h3 className="px-1 text-xs font-bold uppercase tracking-wider text-on-surface-variant">
              Tampilan & Notifikasi
            </h3>
            <div className="overflow-hidden rounded-2xl border border-outline-variant bg-bg divide-y divide-outline-variant">
              <button
                type="button"
                onClick={toggleDarkMode}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  {settings.isDarkMode ? (
                    <Moon className="h-4 w-4 text-primary" />
                  ) : (
                    <Sun className="h-4 w-4 text-primary" />
                  )}
                  <div>
                    <p className="text-sm font-semibold text-on-surface">Mode Gelap</p>
                    <p className="text-xs text-on-surface-variant">
                      {settings.isDarkMode ? 'Aktif' : 'Nonaktif'}
                    </p>
                  </div>
                </div>
                <span
                  className={`inline-flex h-6 w-11 items-center rounded-full p-0.5 transition-colors ${
                    settings.isDarkMode ? 'bg-primary justify-end' : 'bg-outline-variant justify-start'
                  }`}
                >
                  <span className="h-5 w-5 rounded-full bg-white shadow" />
                </span>
              </button>

              <button
                type="button"
                onClick={toggleChatNotifications}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  <Bell className="h-4 w-4 text-primary" />
                  <div>
                    <p className="text-sm font-semibold text-on-surface">Notifikasi chat</p>
                    <p className="text-xs text-on-surface-variant">
                      {settings.chatNotificationsEnabled ? 'Aktif' : 'Dibisukan'}
                    </p>
                  </div>
                </div>
                <span
                  className={`inline-flex h-6 w-11 items-center rounded-full p-0.5 transition-colors ${
                    settings.chatNotificationsEnabled
                      ? 'bg-primary justify-end'
                      : 'bg-outline-variant justify-start'
                  }`}
                >
                  <span className="h-5 w-5 rounded-full bg-white shadow" />
                </span>
              </button>
            </div>
          </section>

          {/* Keamanan & Workspace */}
          {workspace && (
            <section className="space-y-2">
              <h3 className="px-1 text-xs font-bold uppercase tracking-wider text-on-surface-variant">
                Keamanan
              </h3>
              <div className="overflow-hidden rounded-2xl border border-outline-variant bg-bg">
                <button
                  type="button"
                  onClick={() => openSheet('pin')}
                  className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
                >
                  <div className="flex items-center gap-3">
                    <KeyRound className="h-4 w-4 text-primary" />
                    <div>
                      <p className="text-sm font-semibold text-on-surface">PIN Workspace</p>
                      <p className="font-mono text-xs text-on-surface-variant tabular-nums">
                        {workspace.pin}
                      </p>
                    </div>
                  </div>
                  <ChevronRight className="h-4 w-4 text-on-surface-variant" />
                </button>
              </div>
            </section>
          )}

          {/* AI & API Keys */}
          <section className="space-y-2">
            <h3 className="px-1 text-xs font-bold uppercase tracking-wider text-on-surface-variant">
              AI & Kunci API (Opsional BYOK)
            </h3>
            <div className="overflow-hidden rounded-2xl border border-outline-variant bg-bg divide-y divide-outline-variant">
              <button
                type="button"
                onClick={() => openApiKeyDialog('geminiKey')}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div>
                  <p className="text-sm font-semibold text-on-surface">Kunci Gemini API</p>
                  <p className="text-xs text-on-surface-variant">
                    {settings.geminiApiKey ? 'Tersimpan (••••••••)' : 'Belum diatur — pakai mode offline'}
                  </p>
                </div>
                <ChevronRight className="h-4 w-4 text-on-surface-variant" />
              </button>

              <button
                type="button"
                onClick={() => openApiKeyDialog('openRouterKey')}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div>
                  <p className="text-sm font-semibold text-on-surface">Kunci OpenRouter API</p>
                  <p className="text-xs text-on-surface-variant">
                    {settings.openRouterApiKey ? 'Tersimpan (••••••••)' : 'Belum diatur (opsional)'}
                  </p>
                </div>
                <ChevronRight className="h-4 w-4 text-on-surface-variant" />
              </button>
            </div>
          </section>

          {/* Data & Backup */}
          <section className="space-y-2">
            <h3 className="px-1 text-xs font-bold uppercase tracking-wider text-on-surface-variant">
              Data & Backup
            </h3>
            <div className="overflow-hidden rounded-2xl border border-outline-variant bg-bg divide-y divide-outline-variant">
              <button
                type="button"
                onClick={exportCsv}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  <FileSpreadsheet className="h-4 w-4 text-income" />
                  <div>
                    <p className="text-sm font-semibold text-on-surface">Export Rekapan (CSV)</p>
                    <p className="text-xs text-on-surface-variant">Format Excel Indonesia (;)</p>
                  </div>
                </div>
                <ChevronRight className="h-4 w-4 text-on-surface-variant" />
              </button>

              <button
                type="button"
                onClick={toggleBackupEncrypted}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  <Lock className="h-4 w-4 text-primary" />
                  <div>
                    <p className="text-sm font-semibold text-on-surface">Enkripsi backup (AES-256)</p>
                    <p className="text-xs text-on-surface-variant">
                      {settings.backupEncrypted
                        ? 'Minta passphrase saat membuat backup'
                        : 'Backup JSON standar'}
                    </p>
                  </div>
                </div>
                <span
                  className={`inline-flex h-6 w-11 items-center rounded-full p-0.5 transition-colors ${
                    settings.backupEncrypted ? 'bg-primary justify-end' : 'bg-outline-variant justify-start'
                  }`}
                >
                  <span className="h-5 w-5 rounded-full bg-white shadow" />
                </span>
              </button>

              {settings.autoBackupRecoveryKey && (
                <button
                  type="button"
                  onClick={() => setRecoveryKeyModal(true)}
                  className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
                >
                  <div className="flex items-center gap-3">
                    <ShieldCheck className="h-4 w-4 text-primary" />
                    <span className="text-sm font-semibold text-on-surface">
                      Lihat kunci pemulihan
                    </span>
                  </div>
                  <ChevronRight className="h-4 w-4 text-on-surface-variant" />
                </button>
              )}

              <button
                type="button"
                onClick={handleBackupClick}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  <Download className="h-4 w-4 text-primary" />
                  <div>
                    <p className="text-sm font-semibold text-on-surface">Backup Data (JSON)</p>
                    <p className="text-xs text-on-surface-variant">
                      {settings.lastBackupAt
                        ? `Terakhir: ${formatBackupTime(settings.lastBackupAt)}${
                            settings.lastBackupEncrypted ? ' (Terenkripsi)' : ''
                          }`
                        : 'Simpan semua pesan & transaksi'}
                    </p>
                  </div>
                </div>
                <ChevronRight className="h-4 w-4 text-on-surface-variant" />
              </button>

              <button
                type="button"
                onClick={() => restoreInputRef.current?.click()}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  <Upload className="h-4 w-4 text-primary" />
                  <div>
                    <p className="text-sm font-semibold text-on-surface">Restore dari Backup</p>
                    <p className="text-xs text-on-surface-variant">Muat ulang dari file JSON</p>
                  </div>
                </div>
                <ChevronRight className="h-4 w-4 text-on-surface-variant" />
              </button>

              <input
                ref={restoreInputRef}
                type="file"
                accept=".json,application/json"
                className="hidden"
                onChange={handleRestoreFile}
              />
            </div>
          </section>

          {/* Tentang */}
          <section className="space-y-2">
            <h3 className="px-1 text-xs font-bold uppercase tracking-wider text-on-surface-variant">
              Tentang
            </h3>
            <div className="overflow-hidden rounded-2xl border border-outline-variant bg-bg divide-y divide-outline-variant">
              <button
                type="button"
                onClick={() =>
                  showSnackbar(`Aplikasi sudah menggunakan versi terbaru (${APP_VERSION}).`)
                }
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  <RefreshCw className="h-4 w-4 text-primary" />
                  <span className="text-sm font-semibold text-on-surface">Periksa Update</span>
                </div>
                <span className="text-xs text-on-surface-variant">{APP_VERSION}</span>
              </button>

              <button
                type="button"
                onClick={() => openSheet('privacyUpdate')}
                className="flex w-full items-center justify-between px-4 py-3 text-left hover:bg-surface-variant/40"
              >
                <div className="flex items-center gap-3">
                  <ShieldCheck className="h-4 w-4 text-primary" />
                  <span className="text-sm font-semibold text-on-surface">Kebijakan Privasi</span>
                </div>
                <ChevronRight className="h-4 w-4 text-on-surface-variant" />
              </button>
            </div>
          </section>

          {/* Zona Berbahaya */}
          <section className="space-y-2 pb-2">
            <h3 className="px-1 text-xs font-bold uppercase tracking-wider text-error">
              Zona Berbahaya
            </h3>
            <div className="overflow-hidden rounded-2xl border border-error/30 bg-bg divide-y divide-outline-variant">
              {workspace && (
                <button
                  type="button"
                  onClick={() => openSheet('leaveWorkspace')}
                  className="flex w-full items-center gap-3 px-4 py-3 text-left text-error hover:bg-error-container/50"
                >
                  <LogOut className="h-4 w-4" />
                  <span className="text-sm font-semibold">Keluar dari Workspace</span>
                </button>
              )}
              <button
                type="button"
                onClick={() => openSheet('clearData')}
                className="flex w-full items-center gap-3 px-4 py-3 text-left text-error hover:bg-error-container/50"
              >
                <Trash2 className="h-4 w-4" />
                <span className="text-sm font-semibold">Hapus Semua Data</span>
              </button>
            </div>
          </section>
        </div>
      </div>

      {/* Encrypted Backup Passphrase Dialog */}
      {backupPassModal && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setBackupPassModal(false)}
        >
          <form
            onSubmit={handleConfirmEncryptedBackup}
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Enkripsi Backup JSON</h3>
            <p className="text-xs text-on-surface-variant">
              Masukkan passphrase (min 8 karakter) untuk melindungi file backup dengan AES-256-GCM.
            </p>
            <input
              type="password"
              autoFocus
              value={pass1}
              onChange={(e) => setPass1(e.target.value)}
              placeholder="Passphrase"
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
            <input
              type="password"
              value={pass2}
              onChange={(e) => setPass2(e.target.value)}
              placeholder="Ulangi passphrase"
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
            {passErr && <p className="text-xs text-error">{passErr}</p>}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setBackupPassModal(false)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="submit"
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white"
              >
                Buat Backup
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Encrypted Restore Passphrase Dialog */}
      {restorePassModal && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setRestorePassModal(null)}
        >
          <form
            onSubmit={handleConfirmRestorePass}
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Backup Terenkripsi</h3>
            <p className="text-xs text-on-surface-variant">
              Masukkan passphrase untuk membuka file backup ini.
            </p>
            <input
              type="password"
              autoFocus
              value={restorePass}
              onChange={(e) => {
                setRestorePass(e.target.value);
                setRestorePassErr(null);
              }}
              placeholder="Passphrase"
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
            {restorePassErr && <p className="text-xs text-error">{restorePassErr}</p>}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRestorePassModal(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="submit"
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white"
              >
                Pulihkan
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Cross-family restore confirmation */}
      {pendingCrossFamilyRestore && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={clearPendingCrossFamilyRestore}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Backup Workspace Berbeda</h3>
            <p className="text-sm text-on-surface-variant">
              File backup berasal dari PIN workspace lain ({pendingCrossFamilyRestore.familyId}).
              Yakin ingin menimpa data workspace saat ini?
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={clearPendingCrossFamilyRestore}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="button"
                onClick={() => confirmRestoreBackup(pendingCrossFamilyRestore)}
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white"
              >
                Tetap Pulihkan
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Recovery key dialog */}
      {recoveryKeyModal && settings.autoBackupRecoveryKey && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setRecoveryKeyModal(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Kunci Pemulihan Backup</h3>
            <p className="text-xs text-on-surface-variant">
              Simpan kunci pemulihan ini di tempat aman untuk memulihkan backup terenkripsi.
            </p>
            <div className="break-all rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 font-mono text-xs font-semibold text-on-surface">
              {settings.autoBackupRecoveryKey}
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={async () => {
                  try {
                    await navigator.clipboard.writeText(settings.autoBackupRecoveryKey || '');
                    showSnackbar('Kunci pemulihan disalin');
                  } catch {
                    showSnackbar('Gagal menyalin kunci');
                  }
                }}
                className="rounded-xl bg-primary-container px-4 py-2 text-xs font-semibold text-on-primary-container"
              >
                Salin
              </button>
              <button
                type="button"
                onClick={() => setRecoveryKeyModal(false)}
                className="rounded-xl bg-primary px-4 py-2 text-xs font-semibold text-white"
              >
                Tutup
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
