import React, { useRef, useState } from 'react';
import {
  Camera,
  FileText,
  Image as ImageIcon,
  Plus,
  Send,
  Sparkles,
  X,
} from 'lucide-react';

interface ChatInputProps {
  quickSuggestions: string[];
  replyTo: { sender: string; text: string } | null;
  onCancelReply: () => void;
  onSend: (
    text: string,
    opts?: { imageDataUrl?: string; fileDataUrl?: string; fileName?: string }
  ) => Promise<void>;
  onAskAi: (prompt: string) => Promise<void>;
  disabled?: boolean;
}

async function compressImageFile(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Gagal membaca file'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('Gagal memuat gambar'));
      img.onload = () => {
        const maxDim = 1280;
        let { width, height } = img;
        if (width > maxDim || height > maxDim) {
          const ratio = Math.min(maxDim / width, maxDim / height);
          width = Math.round(width * ratio);
          height = Math.round(height * ratio);
        }
        const canvas = document.createElement('canvas');
        canvas.width = width;
        canvas.height = height;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          resolve(String(reader.result));
          return;
        }
        ctx.drawImage(img, 0, 0, width, height);
        resolve(canvas.toDataURL('image/jpeg', 0.82));
      };
      img.src = String(reader.result);
    };
    reader.readAsDataURL(file);
  });
}

function readFileAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('Gagal membaca dokumen'));
    reader.onload = () => resolve(String(reader.result));
    reader.readAsDataURL(file);
  });
}

export function ChatInput({
  quickSuggestions,
  replyTo,
  onCancelReply,
  onSend,
  onAskAi,
  disabled,
}: ChatInputProps) {
  const [text, setText] = useState('');
  const [attachOpen, setAttachOpen] = useState(false);
  const [attachedImage, setAttachedImage] = useState<string | null>(null);
  const [attachedFile, setAttachedFile] = useState<{ name: string; dataUrl: string } | null>(
    null
  );
  const [savingAttach, setSavingAttach] = useState(false);

  const galleryInputRef = useRef<HTMLInputElement | null>(null);
  const cameraInputRef = useRef<HTMLInputElement | null>(null);
  const docInputRef = useRef<HTMLInputElement | null>(null);

  const canSend =
    !disabled &&
    !savingAttach &&
    (text.trim().length > 0 || attachedImage !== null || attachedFile !== null);

  const handleSend = async () => {
    if (!canSend) return;
    const msgText = text;
    const img = attachedImage ?? undefined;
    const doc = attachedFile ?? undefined;
    setText('');
    setAttachedImage(null);
    setAttachedFile(null);
    await onSend(msgText, {
      imageDataUrl: img,
      fileDataUrl: doc?.dataUrl,
      fileName: doc?.name,
    });
  };

  const handleAskAi = async () => {
    if (disabled || !text.trim()) return;
    const prompt = text.trim();
    setText('');
    await onAskAi(prompt);
  };

  const onImagePicked = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    setAttachOpen(false);
    if (!file) return;
    setSavingAttach(true);
    try {
      const dataUrl = await compressImageFile(file);
      setAttachedImage(dataUrl);
      setAttachedFile(null);
    } finally {
      setSavingAttach(false);
    }
  };

  const onDocPicked = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    setAttachOpen(false);
    if (!file) return;
    setSavingAttach(true);
    try {
      const dataUrl = await readFileAsDataUrl(file);
      setAttachedFile({ name: file.name, dataUrl });
      setAttachedImage(null);
    } finally {
      setSavingAttach(false);
    }
  };

  const showSuggestions =
    text.trim().length === 0 && !attachedImage && !attachedFile && quickSuggestions.length > 0;

  return (
    <div className="shrink-0 px-3 pb-3 pt-1.5 sm:px-5">
      <div className="mx-auto max-w-4xl">
        {/* Quick Suggestion Chips (hidden while typing) */}
        {showSuggestions && (
          <div className="mb-2 flex items-center gap-2 overflow-x-auto pb-1 no-scrollbar">
            {quickSuggestions.map((s) => (
              <button
                key={s}
                type="button"
                onClick={() => setText(s)}
                className="shrink-0 rounded-full border border-outline-variant/70 bg-surface/90 px-3.5 py-1.5 text-xs font-semibold text-on-surface hover:border-primary hover:text-primary transition-colors"
              >
                {s}
              </button>
            ))}
          </div>
        )}

        {/* Composer + Send Row */}
        <div className="relative flex items-end gap-2">
          {/* Attachment menu popover */}
          {attachOpen && (
            <div className="absolute bottom-14 left-0 z-30 w-56 rounded-2xl border border-outline-variant bg-surface p-1.5 shadow-xl">
              <button
                type="button"
                onClick={() => cameraInputRef.current?.click()}
                className="flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-left text-sm font-medium text-on-surface hover:bg-surface-variant/60"
              >
                <Camera className="h-4 w-4 text-primary" />
                <span>Ambil Foto</span>
              </button>
              <button
                type="button"
                onClick={() => galleryInputRef.current?.click()}
                className="flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-left text-sm font-medium text-on-surface hover:bg-surface-variant/60"
              >
                <ImageIcon className="h-4 w-4 text-primary" />
                <span>Pilih dari Galeri</span>
              </button>
              <button
                type="button"
                onClick={() => docInputRef.current?.click()}
                className="flex w-full items-center gap-3 rounded-xl px-3 py-2.5 text-left text-sm font-medium text-on-surface hover:bg-surface-variant/60"
              >
                <FileText className="h-4 w-4 text-primary" />
                <span>Kirim PDF / Dokumen</span>
              </button>
              <p className="px-3 py-1.5 text-[11px] leading-snug text-on-surface-variant">
                Foto nota akan dibaca otomatis jika AI aktif.
              </p>
            </div>
          )}

          {/* Hidden file inputs */}
          <input
            ref={cameraInputRef}
            type="file"
            accept="image/*"
            capture="environment"
            className="hidden"
            onChange={onImagePicked}
          />
          <input
            ref={galleryInputRef}
            type="file"
            accept="image/*"
            className="hidden"
            onChange={onImagePicked}
          />
          <input
            ref={docInputRef}
            type="file"
            accept=".pdf,application/pdf,.doc,.docx,.xls,.xlsx,.txt"
            className="hidden"
            onChange={onDocPicked}
          />

          {/* Telegram-style composer pill */}
          <div className="flex flex-1 flex-col rounded-3xl border border-outline-variant/80 bg-surface shadow-sm focus-within:border-primary transition-colors">
            {/* Inside-pill reply preview */}
            {replyTo && (
              <div className="flex items-center justify-between gap-2 border-b border-outline-variant/50 px-4 py-2 text-xs">
                <div className="min-w-0 border-l-2 border-primary pl-2">
                  <div className="font-bold text-primary">Membalas {replyTo.sender}</div>
                  <div className="truncate text-on-surface-variant">{replyTo.text}</div>
                </div>
                <button
                  type="button"
                  onClick={onCancelReply}
                  aria-label="Batalkan balasan"
                  className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
            )}

            {/* Inside-pill image / doc preview */}
            {(attachedImage || attachedFile || savingAttach) && (
              <div className="flex items-center justify-between gap-2 border-b border-outline-variant/50 px-4 py-2">
                {savingAttach ? (
                  <span className="text-xs text-on-surface-variant">Menyimpan lampiran…</span>
                ) : attachedImage ? (
                  <div className="flex items-center gap-2.5 min-w-0">
                    <img
                      src={attachedImage}
                      alt="Lampiran nota"
                      className="h-10 w-10 rounded-lg object-cover border border-outline-variant"
                    />
                    <span className="truncate text-xs font-medium text-on-surface">
                      Foto nota terlampir — AI akan membacanya
                    </span>
                  </div>
                ) : attachedFile ? (
                  <div className="flex items-center gap-2 min-w-0 text-xs font-medium text-on-surface">
                    <FileText className="h-4 w-4 shrink-0 text-primary" />
                    <span className="truncate">{attachedFile.name}</span>
                  </div>
                ) : null}

                {!savingAttach && (
                  <button
                    type="button"
                    onClick={() => {
                      setAttachedImage(null);
                      setAttachedFile(null);
                    }}
                    aria-label="Hapus lampiran"
                    className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant"
                  >
                    <X className="h-4 w-4" />
                  </button>
                )}
              </div>
            )}

            <div className="flex items-center gap-1 px-1.5 py-1">
              <button
                type="button"
                onClick={() => setAttachOpen((v) => !v)}
                aria-label="Lampirkan foto"
                title="Lampirkan foto atau dokumen"
                className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant/70 hover:text-on-surface transition-colors"
              >
                <Plus className="h-5 w-5" />
              </button>

              <textarea
                rows={1}
                value={text}
                onChange={(e) => setText(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' && !e.shiftKey) {
                    e.preventDefault();
                    void handleSend();
                  }
                }}
                placeholder="Ketik pesan…"
                aria-label="Ketik pesan"
                className="max-h-28 flex-1 resize-none bg-transparent py-2 text-sm text-on-surface placeholder:text-on-surface-variant/70 focus:outline-none"
              />

              <button
                type="button"
                onClick={() => void handleAskAi()}
                disabled={disabled || !text.trim()}
                aria-label="Tanya AI"
                title="Tanya AI langsung"
                className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full text-ai disabled:opacity-35 hover:bg-ai/10 transition-colors"
              >
                <Sparkles className="h-5 w-5" />
              </button>
            </div>
          </div>

          {/* Circular Send Button */}
          <button
            type="button"
            onClick={() => void handleSend()}
            disabled={!canSend}
            aria-label="Kirim"
            className="flex h-12 w-12 shrink-0 items-center justify-center rounded-full bg-primary text-on-primary shadow-sm disabled:opacity-40 hover:opacity-95 transition-opacity"
          >
            <Send className="h-5 w-5" />
          </button>
        </div>
      </div>
    </div>
  );
}
