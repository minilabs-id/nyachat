import React, { useEffect, useState } from 'react';
import {
  AlertTriangle,
  ArrowRight,
  Check,
  Clock,
  Copy,
  KeyRound,
  PlusCircle,
  ShieldCheck,
  UserCheck,
  X,
} from 'lucide-react';
import { APP_BUILD, APP_VERSION, DEFAULTS } from '../constants/nyachat';
import { useNyaChat } from '../context/NyaChatContext';

export function PinConnectScreen() {
  const {
    session,
    pendingJoinPin,
    newlyCreatedPin,
    acknowledgeCreatedPin,
    signInProfile,
    createWorkspaceWithPin,
    joinWorkspaceWithPin,
    cancelPendingJoin,
    showSnackbar,
  } = useNyaChat();

  // Login profile form state (when !session)
  const [loginName, setLoginName] = useState('');
  const [loginEmail, setLoginEmail] = useState('');

  // Workspace setup state (when session exists)
  const [displayName, setDisplayName] = useState(() => session?.name || '');
  const [mode, setMode] = useState<'choose' | 'join' | 'created'>('choose');
  const [pinInput, setPinInput] = useState('');
  const [createdPin, setCreatedPin] = useState<string | null>(null);
  const [pasteTruncated, setPasteTruncated] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [lockSeconds, setLockSeconds] = useState(0);
  const [copiedPin, setCopiedPin] = useState(false);

  useEffect(() => {
    if (lockSeconds <= 0) return;
    const t = window.setTimeout(() => setLockSeconds((s) => Math.max(0, s - 1)), 1000);
    return () => window.clearTimeout(t);
  }, [lockSeconds]);

  const handleLoginSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const cleanName = loginName.trim() || DEFAULTS.USER_NAME;
    const cleanEmail = loginEmail.trim() || `${cleanName.toLowerCase().replace(/\s+/g, '.')}@nyachat.app`;
    signInProfile(cleanName, cleanEmail);
    setDisplayName(cleanName);
  };

  const handleCreateWorkspace = () => {
    setErrorMsg(null);
    const res = createWorkspaceWithPin(displayName.trim() || session?.name || DEFAULTS.USER_NAME);
    if (!res.ok) {
      setErrorMsg(res.error || 'Gagal membuat workspace.');
      return;
    }
    if (res.pin) {
      setCreatedPin(res.pin);
      setMode('created');
    }
  };

  const handlePinChange = (raw: string) => {
    const digits = raw.replace(/\D/g, '');
    if (digits.length > 8) {
      setPasteTruncated(true);
      setPinInput(digits.slice(0, 8));
    } else {
      setPasteTruncated(false);
      setPinInput(digits);
    }
    setErrorMsg(null);
  };

  const handleJoinSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setErrorMsg(null);
    const res = joinWorkspaceWithPin(
      pinInput,
      displayName.trim() || session?.name || DEFAULTS.USER_NAME
    );
    if (!res.ok) {
      if (res.lockSeconds) setLockSeconds(res.lockSeconds);
      setErrorMsg(res.error || 'Gagal bergabung ke workspace.');
      return;
    }
  };

  const handleCopyCreatedPin = async () => {
    const activePin = createdPin || newlyCreatedPin;
    if (!activePin) return;
    try {
      await navigator.clipboard.writeText(activePin);
      setCopiedPin(true);
      showSnackbar('PIN berhasil disalin');
      window.setTimeout(() => setCopiedPin(false), 2000);
    } catch {
      showSnackbar('Gagal menyalin PIN');
    }
  };

  // Membership gate screen (waiting for owner approval)
  if (pendingJoinPin) {
    return (
      <div className="relative flex min-h-screen flex-col items-center justify-center overflow-hidden bg-bg px-4 py-10">
        <div
          aria-hidden="true"
          className="pointer-events-none fixed inset-0 opacity-60"
          style={{
            background:
              'radial-gradient(circle at 20% 20%, rgba(26, 115, 232, 0.14), transparent 45%), radial-gradient(circle at 80% 75%, rgba(15, 157, 88, 0.10), transparent 45%)',
          }}
        />
        <div className="relative z-10 w-full max-w-md rounded-3xl border border-outline-variant bg-surface p-6 text-center shadow-lg">
          <div className="mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl bg-primary-container text-primary">
            <Clock className="h-7 w-7 animate-pulse" />
          </div>
          <h1 className="text-xl font-bold text-on-surface">Menunggu persetujuan pemilik</h1>
          <p className="mt-2 text-sm text-on-surface-variant">
            Permintaan bergabung ke workspace dengan PIN berikut sedang diproses.
          </p>

          <div className="my-5 rounded-2xl border border-outline-variant bg-surface-variant px-4 py-3">
            <span className="text-xs font-medium uppercase tracking-wider text-on-surface-variant">
              PIN Workspace
            </span>
            <p className="mt-1 font-mono text-2xl font-bold tracking-[0.25em] text-on-surface tabular-nums">
              {pendingJoinPin}
            </p>
          </div>

          <p className="mb-6 text-xs text-on-surface-variant">
            Persetujuan otomatis hanya berjalan saat aplikasi terbuka.
          </p>

          <button
            type="button"
            onClick={cancelPendingJoin}
            className="w-full rounded-2xl border border-outline-variant bg-surface px-4 py-3 text-sm font-semibold text-on-surface hover:bg-surface-variant transition-colors"
          >
            Batal
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="relative flex min-h-screen flex-col items-center justify-center overflow-hidden bg-bg px-4 py-8">
      {/* Subtle radial glow inspired by GlowingBackground.kt */}
      <div
        aria-hidden="true"
        className="pointer-events-none fixed inset-0"
        style={{
          background:
            'radial-gradient(circle at 18% 15%, rgba(26, 115, 232, 0.14), transparent 45%), radial-gradient(circle at 85% 82%, rgba(25, 103, 210, 0.10), transparent 42%)',
        }}
      />

      <div className="relative z-10 flex w-full max-w-md flex-col items-center">
        {/* Two-tone NyaChat brand header */}
        <div className="mb-2 flex items-center gap-2.5">
          <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-primary text-white shadow-md">
            <span className="text-lg font-extrabold tracking-tight">NC</span>
          </div>
          <h1 className="text-3xl font-extrabold tracking-tight">
            <span className="text-on-surface">Nya</span>
            <span className="text-brand-accent">Chat</span>
          </h1>
        </div>
        <p className="mb-6 text-center text-sm text-on-surface-variant">
          Nyatat keuangan cukup dengan Chat
        </p>

        {/* Step 1: Google / Local Profile Login */}
        {!session ? (
          <div className="w-full rounded-3xl border border-outline-variant bg-surface p-6 shadow-md">
            <div className="mb-5 flex items-center gap-3">
              <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-primary-container text-primary">
                <UserCheck className="h-5 w-5" />
              </div>
              <div>
                <h2 className="text-base font-bold text-on-surface">Masuk ke NyaChat</h2>
                <p className="text-xs text-on-surface-variant">
                  Atur nama & email akun untuk mulai mencatat keuangan
                </p>
              </div>
            </div>

            <form onSubmit={handleLoginSubmit} className="space-y-4">
              <div>
                <label className="mb-1.5 block text-xs font-semibold text-on-surface-variant">
                  Nama Tampilan
                </label>
                <input
                  type="text"
                  required
                  maxLength={40}
                  value={loginName}
                  onChange={(e) => setLoginName(e.target.value)}
                  placeholder="Contoh: Budi / Ani"
                  className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface placeholder:text-on-surface-variant/60 focus:border-primary focus:outline-none"
                />
              </div>

              <div>
                <label className="mb-1.5 block text-xs font-semibold text-on-surface-variant">
                  Email Akun
                </label>
                <input
                  type="email"
                  value={loginEmail}
                  onChange={(e) => setLoginEmail(e.target.value)}
                  placeholder="nama@email.com (opsional)"
                  className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface placeholder:text-on-surface-variant/60 focus:border-primary focus:outline-none"
                />
              </div>

              <button
                type="submit"
                className="flex w-full items-center justify-center gap-2 rounded-2xl bg-primary px-4 py-3 text-sm font-semibold text-white shadow-sm hover:opacity-95 transition-opacity"
              >
                <svg className="h-4 w-4" viewBox="0 0 24 24" aria-hidden="true">
                  <path
                    fill="currentColor"
                    d="M21.35 11.1h-9.17v2.73h6.51c-.33 3.81-3.5 5.44-6.5 5.44C8.36 19.27 5 16.25 5 12c0-4.1 3.2-7.27 7.2-7.27c3.09 0 4.9 1.97 4.9 1.97L19 4.72S16.56 2 12.1 2C6.42 2 2.03 6.8 2.03 12c0 5.05 4.13 10 10.22 10c5.35 0 9.25-3.67 9.25-9.09c0-1.15-.15-1.81-.15-1.81Z"
                  />
                </svg>
                <span>Masuk & Lanjutkan</span>
              </button>
            </form>
          </div>
        ) : (mode === 'created' && createdPin) || newlyCreatedPin ? (
          <div className="w-full rounded-3xl border border-outline-variant bg-surface p-6 shadow-md">
            <div className="mb-3 flex items-center gap-2.5 text-income">
              <ShieldCheck className="h-6 w-6" />
              <h2 className="text-lg font-bold text-on-surface">Workspace Berhasil Dibuat!</h2>
            </div>
            <p className="text-sm text-on-surface-variant">
              Bagikan PIN 8 digit ini hanya kepada pasangan atau anggota keluarga tepercaya.
            </p>

            <div className="my-5 flex items-center justify-between rounded-2xl border border-outline-variant bg-surface-variant px-4 py-3">
              <div>
                <span className="text-[11px] font-medium uppercase tracking-wider text-on-surface-variant">
                  PIN Workspace
                </span>
                <p className="font-mono text-2xl font-extrabold tracking-[0.22em] text-on-surface tabular-nums">
                  {createdPin || newlyCreatedPin}
                </p>
              </div>
              <button
                type="button"
                onClick={handleCopyCreatedPin}
                className="flex items-center gap-1.5 rounded-xl bg-primary-container px-3 py-2 text-xs font-semibold text-on-primary-container"
              >
                {copiedPin ? <Check className="h-4 w-4" /> : <Copy className="h-4 w-4" />}
                <span>{copiedPin ? 'Disalin' : 'Salin PIN'}</span>
              </button>
            </div>

            <div className="mb-5 flex items-start gap-2.5 rounded-2xl bg-error-container/70 px-3.5 py-2.5 text-xs text-error">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
              <span>
                Jaga kerahasiaan PIN ini. Siapa pun dengan PIN dapat mengirim permintaan bergabung ke
                workspace kamu.
              </span>
            </div>

            <button
              type="button"
              onClick={() => {
                setMode('choose');
                acknowledgeCreatedPin();
              }}
              className="flex w-full items-center justify-center gap-2 rounded-2xl bg-primary px-4 py-3 text-sm font-semibold text-white"
            >
              <span>Masuk ke Workspace</span>
              <ArrowRight className="h-4 w-4" />
            </button>
          </div>
        ) : (
          /* Step 2: Create or Join Workspace via PIN */
          <div className="w-full rounded-3xl border border-outline-variant bg-surface p-6 shadow-md space-y-5">
            <div>
              <label className="mb-1.5 block text-xs font-semibold text-on-surface-variant">
                Nama Anda (Cth: Suami / Istri)
              </label>
              <div className="relative">
                <input
                  type="text"
                  maxLength={40}
                  value={displayName}
                  onChange={(e) => setDisplayName(e.target.value)}
                  placeholder="Nama Anda (Cth: Suami / Istri)"
                  className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 pr-9 text-sm text-on-surface placeholder:text-on-surface-variant/60 focus:border-primary focus:outline-none"
                />
                {displayName && (
                  <button
                    type="button"
                    aria-label="Hapus nama"
                    onClick={() => setDisplayName('')}
                    className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-full p-1 text-on-surface-variant hover:bg-surface-variant"
                  >
                    <X className="h-4 w-4" />
                  </button>
                )}
              </div>
            </div>

            {errorMsg && (
              <div className="rounded-2xl bg-error-container px-3.5 py-2.5 text-xs font-medium text-error">
                {lockSeconds > 0
                  ? `Terlalu banyak percobaan PIN. Coba lagi dalam ${lockSeconds} detik.`
                  : errorMsg}
              </div>
            )}

            {mode === 'choose' ? (
              <div className="space-y-3">
                <button
                  type="button"
                  onClick={handleCreateWorkspace}
                  className="flex w-full items-center justify-between rounded-2xl bg-primary px-4 py-3.5 text-left text-white shadow-sm hover:opacity-95 transition-opacity"
                >
                  <div className="flex items-center gap-3">
                    <PlusCircle className="h-5 w-5 shrink-0" />
                    <div>
                      <p className="text-sm font-bold">Buat PIN Workspace Baru</p>
                      <p className="text-xs text-white/80">
                        Buat workspace keuangan baru & dapatkan PIN 8 digit
                      </p>
                    </div>
                  </div>
                  <ArrowRight className="h-4 w-4 shrink-0" />
                </button>

                <button
                  type="button"
                  onClick={() => {
                    setErrorMsg(null);
                    setMode('join');
                  }}
                  className="flex w-full items-center justify-between rounded-2xl border border-outline-variant bg-surface-variant/60 px-4 py-3.5 text-left text-on-surface hover:bg-surface-variant transition-colors"
                >
                  <div className="flex items-center gap-3">
                    <KeyRound className="h-5 w-5 shrink-0 text-primary" />
                    <div>
                      <p className="text-sm font-bold">Gunakan PIN</p>
                      <p className="text-xs text-on-surface-variant">
                        Gabung ke workspace yang sudah ada dengan PIN 8 digit
                      </p>
                    </div>
                  </div>
                  <ArrowRight className="h-4 w-4 shrink-0 text-on-surface-variant" />
                </button>
              </div>
            ) : (
              <form onSubmit={handleJoinSubmit} className="space-y-4">
                <div>
                  <div className="mb-1.5 flex items-center justify-between">
                    <label className="text-xs font-semibold text-on-surface-variant">
                      Masukkan PIN Workspace (8 digit)
                    </label>
                    <span className="text-xs font-semibold text-primary tabular-nums">
                      {pinInput.length}/8 digit
                    </span>
                  </div>
                  <input
                    type="text"
                    inputMode="numeric"
                    autoFocus
                    value={pinInput}
                    onChange={(e) => handlePinChange(e.target.value)}
                    placeholder="12345678"
                    className="w-full rounded-2xl border border-outline-variant bg-bg px-4 py-3 text-center font-mono text-xl font-bold tracking-[0.25em] text-on-surface placeholder:tracking-normal placeholder:text-on-surface-variant/40 focus:border-primary focus:outline-none tabular-nums"
                  />
                  {pasteTruncated && (
                    <p className="mt-1.5 text-[11px] text-expense">
                      Teks tempelan dipotong ke 8 digit angka pertama.
                    </p>
                  )}
                </div>

                <div className="flex gap-2.5">
                  <button
                    type="button"
                    onClick={() => {
                      setMode('choose');
                      setErrorMsg(null);
                    }}
                    className="flex-1 rounded-2xl border border-outline-variant bg-surface px-4 py-2.5 text-sm font-semibold text-on-surface hover:bg-surface-variant"
                  >
                    Kembali
                  </button>
                  <button
                    type="submit"
                    disabled={lockSeconds > 0 || (pinInput.length !== 8 && pinInput.length !== 6)}
                    className="flex-1 rounded-2xl bg-primary px-4 py-2.5 text-sm font-semibold text-white disabled:opacity-40"
                  >
                    Gabung
                  </button>
                </div>
              </form>
            )}
          </div>
        )}

        <p className="mt-6 text-center text-xs text-on-surface-variant">
          NyaChat {APP_VERSION} · build {APP_BUILD}
        </p>
      </div>
    </div>
  );
}
