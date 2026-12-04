import React, { useEffect, useState } from 'react';
import { BarChart3, MessageSquareText, Settings, Users, X } from 'lucide-react';
import { DEFAULTS, PRESENCE, ROLES } from '../constants/nyachat';
import { useNyaChat } from '../context/NyaChatContext';
import { isMemberOnline } from '../services/storage';
import { Avatar } from './Avatar';

export function AppShell({ children }: { children: React.ReactNode }) {
  const {
    workspace,
    session,
    activeTab,
    setActiveTab,
    openSheet,
    snackbar,
    dismissSnackbar,
  } = useNyaChat();

  const [nowTick, setNowTick] = useState(() => Date.now());

  useEffect(() => {
    const id = window.setInterval(() => setNowTick(Date.now()), PRESENCE.UI_REFRESH_MS);
    return () => window.clearInterval(id);
  }, []);

  const members = workspace?.members ?? [];
  const onlineMembers = members.filter((m) => isMemberOnline(m, nowTick));
  const totalCount = members.length;
  const onlineCount = onlineMembers.length;
  const visibleAvatars = (onlineMembers.length > 0 ? onlineMembers : members).slice(0, 6);
  const extraCount = Math.max(0, (onlineMembers.length > 0 ? onlineMembers : members).length - 6);
  const isOwner = session?.role === ROLES.OWNER;
  const pendingReqCount = isOwner ? (workspace?.joinRequests.length ?? 0) : 0;

  const subtitle =
    totalCount > 0
      ? `${onlineCount} dari ${totalCount} anggota online`
      : session?.name || DEFAULTS.USER_NAME;

  const snackToneClasses =
    snackbar?.tone === 'income'
      ? 'bg-income text-white'
      : snackbar?.tone === 'expense'
        ? 'bg-expense text-white'
        : snackbar?.tone === 'error'
          ? 'bg-error text-white'
          : 'bg-on-surface text-surface';

  return (
    <div className="flex h-dvh w-full flex-col bg-bg text-on-surface overflow-hidden">
      {/* Main Top Bar */}
      <header className="shrink-0 border-b border-outline-variant/60 bg-surface/95 backdrop-blur-sm z-20">
        <div className="mx-auto flex h-16 max-w-5xl items-center justify-between gap-3 px-3 sm:px-5">
          {/* Left: stacked avatars + workspace name + presence subtitle */}
          <div className="flex min-w-0 items-center gap-3">
            <button
              type="button"
              onClick={() => openSheet('members')}
              aria-label="Kelola Anggota"
              className="flex items-center -space-x-2.5 shrink-0 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary rounded-full p-0.5"
            >
              {visibleAvatars.map((m) => (
                <div
                  key={m.uid}
                  className="relative rounded-full ring-2 ring-surface"
                  title={`${m.label || m.name} (${isMemberOnline(m, nowTick) ? 'Online' : 'Offline'})`}
                >
                  <Avatar
                    name={m.label || m.name}
                    size={32}
                    photoUrl={m.photoUrl}
                    customAvatarUrl={m.customAvatarUrl}
                    avatarSource={m.avatarSource}
                  />
                </div>
              ))}
              {extraCount > 0 && (
                <div className="flex h-8 w-8 items-center justify-center rounded-full bg-surface-variant text-xs font-bold text-on-surface-variant ring-2 ring-surface">
                  +{extraCount}
                </div>
              )}
            </button>

            <div className="min-w-0">
              <div className="flex items-center gap-2">
                <h1 className="truncate text-[15px] sm:text-base font-bold leading-tight text-on-surface">
                  {workspace?.name || DEFAULTS.FAMILY_NAME}
                </h1>
              </div>
              <p className="truncate text-xs text-on-surface-variant">{subtitle}</p>
            </div>
          </div>

          {/* Center desktop navigation tabs (hidden on narrow mobile) */}
          <nav
            aria-label="Navigasi utama"
            className="hidden md:flex items-center gap-1 rounded-xl bg-surface-variant/65 p-1"
          >
            <button
              type="button"
              onClick={() => setActiveTab('diskusi')}
              className={`flex items-center gap-2 rounded-lg px-4 py-1.5 text-sm font-semibold transition-colors ${
                activeTab === 'diskusi'
                  ? 'bg-surface text-primary shadow-xs'
                  : 'text-on-surface-variant hover:text-on-surface'
              }`}
            >
              <MessageSquareText className="h-4 w-4" />
              <span>Diskusi</span>
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('rekap')}
              className={`flex items-center gap-2 rounded-lg px-4 py-1.5 text-sm font-semibold transition-colors ${
                activeTab === 'rekap'
                  ? 'bg-surface text-primary shadow-xs'
                  : 'text-on-surface-variant hover:text-on-surface'
              }`}
            >
              <BarChart3 className="h-4 w-4" />
              <span>Rekap</span>
            </button>
          </nav>

          {/* Right actions: Kelola Anggota + Pengaturan */}
          <div className="flex items-center gap-1 shrink-0">
            <button
              type="button"
              onClick={() => openSheet('members')}
              aria-label="Kelola Anggota"
              title="Kelola Anggota"
              className="relative flex h-11 w-11 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant/60 hover:text-on-surface transition-colors"
            >
              <Users className="h-5 w-5" />
              {pendingReqCount > 0 && (
                <span className="absolute right-2 top-2 flex h-4 min-w-4 items-center justify-center rounded-full bg-error px-1 text-[10px] font-bold text-white">
                  {pendingReqCount}
                </span>
              )}
            </button>
            <button
              type="button"
              onClick={() => openSheet('settings')}
              aria-label="Pengaturan"
              title="Pengaturan"
              className="flex h-11 w-11 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant/60 hover:text-on-surface transition-colors"
            >
              <Settings className="h-5 w-5" />
            </button>
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="relative flex-1 min-h-0 overflow-hidden">
        {children}

        {/* Global AppSnackbar */}
        {snackbar && (
          <div className="pointer-events-none fixed inset-x-0 bottom-20 md:bottom-6 z-40 flex justify-center px-4">
            <div
              role="status"
              aria-live="polite"
              className={`pointer-events-auto flex max-w-md items-center gap-3 rounded-2xl px-4 py-3 text-sm font-medium shadow-lg ${snackToneClasses}`}
            >
              <span className="flex-1 leading-snug">{snackbar.message}</span>
              {snackbar.actionLabel && snackbar.onAction && (
                <button
                  type="button"
                  onClick={() => {
                    snackbar.onAction?.();
                    dismissSnackbar();
                  }}
                  className="shrink-0 rounded-lg bg-white/20 px-3 py-1.5 text-xs font-bold uppercase tracking-wide hover:bg-white/30 transition-colors"
                >
                  {snackbar.actionLabel}
                </button>
              )}
              <button
                type="button"
                onClick={dismissSnackbar}
                aria-label="Tutup notifikasi"
                className="shrink-0 rounded-full p-1 opacity-80 hover:opacity-100"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
          </div>
        )}
      </main>

      {/* Mobile Bottom Navigation Bar */}
      <nav
        aria-label="Navigasi bawah"
        className="md:hidden shrink-0 border-t border-outline-variant/60 bg-surface/95 backdrop-blur-sm"
      >
        <div className="grid h-16 grid-cols-2">
          <button
            type="button"
            onClick={() => setActiveTab('diskusi')}
            className={`flex flex-col items-center justify-center gap-1 transition-colors ${
              activeTab === 'diskusi' ? 'text-primary' : 'text-on-surface-variant'
            }`}
          >
            <span
              className={`flex h-7 w-14 items-center justify-center rounded-full transition-colors ${
                activeTab === 'diskusi' ? 'bg-primary-container text-on-primary-container' : ''
              }`}
            >
              <MessageSquareText className="h-5 w-5" />
            </span>
            <span className="text-xs font-semibold">Diskusi</span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('rekap')}
            className={`flex flex-col items-center justify-center gap-1 transition-colors ${
              activeTab === 'rekap' ? 'text-primary' : 'text-on-surface-variant'
            }`}
          >
            <span
              className={`flex h-7 w-14 items-center justify-center rounded-full transition-colors ${
                activeTab === 'rekap' ? 'bg-primary-container text-on-primary-container' : ''
              }`}
            >
              <BarChart3 className="h-5 w-5" />
            </span>
            <span className="text-xs font-semibold">Rekap</span>
          </button>
        </div>
      </nav>
    </div>
  );
}
