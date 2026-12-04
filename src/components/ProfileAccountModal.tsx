import React, { useRef, useState } from 'react';
import { Camera, Edit3, Image, LogOut, Mail, User, X } from 'lucide-react';
import { useNyaChat } from '../context/NyaChatContext';
import { Avatar } from './Avatar';

function compressAvatarFile(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Gagal membaca gambar'));
    reader.onload = () => {
      const img = document.createElement('img');
      img.onerror = () => reject(new Error('Format gambar tidak didukung'));
      img.onload = () => {
        const maxSide = 360;
        const scale = Math.min(1, maxSide / Math.max(img.width, img.height));
        const canvas = document.createElement('canvas');
        canvas.width = Math.max(1, Math.round(img.width * scale));
        canvas.height = Math.max(1, Math.round(img.height * scale));
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          resolve(String(reader.result));
          return;
        }
        ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
        resolve(canvas.toDataURL('image/jpeg', 0.85));
      };
      img.src = String(reader.result);
    };
    reader.readAsDataURL(file);
  });
}

export function ProfileAccountModal() {
  const {
    session,
    closeSheet,
    openSheet,
    updateProfileName,
    updateProfileAvatar,
    showSnackbar,
  } = useNyaChat();

  const [editingName, setEditingName] = useState(false);
  const [nameDraft, setNameDraft] = useState(session?.name ?? '');
  const [showPhotoMenu, setShowPhotoMenu] = useState(false);
  const fileRef = useRef<HTMLInputElement | null>(null);

  if (!session) return null;

  const handleFileChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    try {
      const dataUrl = await compressAvatarFile(file);
      updateProfileAvatar('custom', dataUrl);
      setShowPhotoMenu(false);
      showSnackbar('Foto profil diperbarui');
    } catch {
      showSnackbar('Gagal memproses foto profil', { tone: 'error' });
    }
  };

  const handleSaveName = (e: React.FormEvent) => {
    e.preventDefault();
    if (!nameDraft.trim()) return;
    updateProfileName(nameDraft.trim());
    setEditingName(false);
    showSnackbar('Nama diperbarui');
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Profil & Akun"
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/50 sm:items-center sm:p-4"
      onClick={closeSheet}
    >
      <div
        className="w-full max-w-md overflow-hidden rounded-t-3xl bg-surface shadow-2xl sm:rounded-3xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-outline-variant px-5 py-4">
          <h2 className="text-lg font-bold text-on-surface">Profil & Akun</h2>
          <button
            type="button"
            onClick={closeSheet}
            aria-label="Tutup"
            className="rounded-full p-1.5 text-on-surface-variant hover:bg-surface-variant"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="space-y-5 p-5">
          {/* Avatar block */}
          <div className="flex flex-col items-center text-center">
            <div className="relative">
              <Avatar
                name={session.name}
                photoUrl={session.photoUrl}
                customAvatarUrl={session.customAvatarUrl}
                avatarSource={session.avatarSource}
                size={84}
              />
              <button
                type="button"
                onClick={() => setShowPhotoMenu((v) => !v)}
                aria-label="Ganti foto profil"
                className="absolute bottom-0 right-0 flex h-8 w-8 items-center justify-center rounded-full bg-primary text-white shadow-md hover:opacity-95"
              >
                <Camera className="h-4 w-4" />
              </button>
            </div>
            <button
              type="button"
              onClick={() => setShowPhotoMenu((v) => !v)}
              className="mt-2.5 text-xs font-semibold text-primary hover:underline"
            >
              Ganti foto profil
            </button>

            <input
              ref={fileRef}
              type="file"
              accept="image/*"
              className="hidden"
              onChange={handleFileChange}
            />

            {showPhotoMenu && (
              <div className="mt-3 w-full space-y-1 rounded-2xl border border-outline-variant bg-bg p-2 text-left">
                {session.photoUrl && (
                  <button
                    type="button"
                    onClick={() => {
                      updateProfileAvatar('google');
                      setShowPhotoMenu(false);
                      showSnackbar('Menggunakan foto Google');
                    }}
                    className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-on-surface hover:bg-surface-variant"
                  >
                    <User className="h-4 w-4 text-primary" />
                    <span>Gunakan foto Google</span>
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => fileRef.current?.click()}
                  className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-on-surface hover:bg-surface-variant"
                >
                  <Image className="h-4 w-4 text-primary" />
                  <span>Pilih dari Galeri</span>
                </button>
                <button
                  type="button"
                  onClick={() => {
                    updateProfileAvatar('default');
                    setShowPhotoMenu(false);
                    showSnackbar('Menggunakan avatar bawaan');
                  }}
                  className="flex w-full items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-semibold text-on-surface hover:bg-surface-variant"
                >
                  <User className="h-4 w-4 text-on-surface-variant" />
                  <span>Avatar bawaan</span>
                </button>
              </div>
            )}
          </div>

          {/* Account rows */}
          <div className="space-y-2.5">
            <div className="flex items-center justify-between rounded-2xl border border-outline-variant bg-bg px-4 py-3">
              <div className="min-w-0">
                <span className="text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant">
                  Nama
                </span>
                <p className="truncate text-sm font-bold text-on-surface">{session.name}</p>
              </div>
              <button
                type="button"
                onClick={() => {
                  setNameDraft(session.name);
                  setEditingName(true);
                }}
                className="flex items-center gap-1 rounded-xl bg-primary-container px-3 py-1.5 text-xs font-semibold text-on-primary-container"
              >
                <Edit3 className="h-3.5 w-3.5" />
                <span>Ubah</span>
              </button>
            </div>

            <div className="flex items-center gap-3 rounded-2xl border border-outline-variant bg-bg px-4 py-3">
              <Mail className="h-4 w-4 shrink-0 text-on-surface-variant" />
              <div className="min-w-0">
                <span className="text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant">
                  Akun
                </span>
                <p className="truncate text-sm font-medium text-on-surface">{session.email}</p>
              </div>
            </div>
          </div>

          {/* Logout button */}
          <button
            type="button"
            onClick={() => openSheet('logout')}
            className="flex w-full items-center justify-center gap-2 rounded-2xl bg-error-container px-4 py-3 text-sm font-bold text-error hover:opacity-90 transition-opacity"
          >
            <LogOut className="h-4 w-4" />
            <span>Logout</span>
          </button>
        </div>
      </div>

      {/* Edit Name Subdialog */}
      {editingName && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setEditingName(false)}
        >
          <form
            onSubmit={handleSaveName}
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Ubah Nama Tampilan</h3>
            <input
              type="text"
              autoFocus
              maxLength={40}
              value={nameDraft}
              onChange={(e) => setNameDraft(e.target.value)}
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setEditingName(false)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="submit"
                disabled={!nameDraft.trim()}
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white disabled:opacity-40"
              >
                Simpan
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
