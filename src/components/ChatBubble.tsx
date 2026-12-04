import React from 'react';
import {
  AlertCircle,
  ArrowDownLeft,
  ArrowUpRight,
  Copy,
  FileText,
  Info,
  MoreVertical,
  Pencil,
  Reply,
  RotateCw,
  Sparkles,
  Trash2,
  Zap,
} from 'lucide-react';
import { SENDER_AI, TRANSACTION_TYPES } from '../constants/nyachat';
import type { ChatMessage } from '../types/models';
import { avatarNameColor } from '../utils/avatar';
import { formatRupiah } from '../utils/currency';
import { formatClockTime } from '../utils/dateLabels';
import { Avatar } from './Avatar';

interface ChatBubbleProps {
  message: ChatMessage;
  isMine: boolean;
  showSenderHeader: boolean;
  isDark: boolean;
  memberCount: number;
  senderPhotoUrl?: string;
  senderCustomAvatarUrl?: string;
  senderAvatarSource?: 'google' | 'custom' | 'default';
  onReply: (msg: ChatMessage) => void;
  onEdit: (msg: ChatMessage) => void;
  onDelete: (msg: ChatMessage) => void;
  onCopy: (msg: ChatMessage) => void;
  onRetry: (msg: ChatMessage) => void;
  onShowInfo: (msg: ChatMessage) => void;
  onOpenImage: (url: string) => void;
  onOpenTransaction: (msg: ChatMessage) => void;
}

export function ChatBubble({
  message,
  isMine,
  showSenderHeader,
  isDark,
  memberCount,
  senderPhotoUrl,
  senderCustomAvatarUrl,
  senderAvatarSource,
  onReply,
  onEdit,
  onDelete,
  onCopy,
  onRetry,
  onShowInfo,
  onOpenImage,
  onOpenTransaction,
}: ChatBubbleProps) {
  const [menuOpen, setMenuOpen] = React.useState(false);
  const menuRef = React.useRef<HTMLDivElement | null>(null);

  React.useEffect(() => {
    if (!menuOpen) return;
    const onDown = (e: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
        setMenuOpen(false);
      }
    };
    document.addEventListener('mousedown', onDown);
    return () => document.removeEventListener('mousedown', onDown);
  }, [menuOpen]);

  const isAi = message.sender === SENDER_AI;
  const senderColor = avatarNameColor(message.sender, isDark);

  const deliveredCount = message.deliveredBy?.length ?? 1;
  const readCount = message.readBy?.length ?? 1;
  const allRead = memberCount > 1 && readCount >= memberCount;
  const anyOtherRead = readCount > 1;

  const bubbleBg = isAi
    ? 'bg-ai-bg border border-ai/25 text-on-surface'
    : isMine
      ? 'bg-primary-container/85 text-on-primary-container'
      : 'bg-surface border border-outline-variant/60 text-on-surface shadow-2xs';

  const bubbleRadius = isMine
    ? 'rounded-2xl rounded-br-sm'
    : 'rounded-2xl rounded-bl-sm';

  const hasMixed = Boolean(message.hasMixedTypes);
  const isIncome = message.detectedType === TRANSACTION_TYPES.INCOME;

  return (
    <div
      className={`group flex w-full items-end gap-2 ${
        isMine ? 'justify-end' : 'justify-start'
      }`}
    >
      {/* Left avatar for other members / AI */}
      {!isMine && (
        <div className="w-8 shrink-0">
          {showSenderHeader ? (
            isAi ? (
              <div className="flex h-8 w-8 items-center justify-center rounded-full bg-ai/15 text-ai">
                <Sparkles className="h-4 w-4" />
              </div>
            ) : (
              <Avatar
                name={message.sender}
                size={32}
                photoUrl={senderPhotoUrl}
                customAvatarUrl={senderCustomAvatarUrl}
                avatarSource={senderAvatarSource}
              />
            )
          ) : null}
        </div>
      )}

      <div
        className={`relative flex max-w-[85%] sm:max-w-[70%] flex-col ${
          isMine ? 'items-end' : 'items-start'
        }`}
      >
        {/* Sender header */}
        {!isMine && showSenderHeader && (
          <div className="mb-1 flex items-center gap-1.5 px-1">
            <span
              style={{ color: isAi ? 'var(--nya-ai-text)' : senderColor }}
              className="text-xs font-bold"
            >
              {isAi ? 'Asisten AI' : message.sender}
            </span>
          </div>
        )}

        {/* Bubble */}
        <div
          onContextMenu={(e) => {
            e.preventDefault();
            setMenuOpen(true);
          }}
          className={`relative px-3.5 py-2.5 ${bubbleBg} ${bubbleRadius}`}
        >
          {/* Quick hover / tap menu trigger */}
          <div
            ref={menuRef}
            className={`absolute top-1.5 ${
              isMine ? '-left-9' : '-right-9'
            } opacity-100 sm:opacity-0 sm:group-hover:opacity-100 transition-opacity`}
          >
            <button
              type="button"
              onClick={() => setMenuOpen((v) => !v)}
              aria-label="Buka menu pesan"
              className="flex h-8 w-8 items-center justify-center rounded-full bg-surface/90 text-on-surface-variant shadow-xs border border-outline-variant/50 hover:text-on-surface"
            >
              <MoreVertical className="h-4 w-4" />
            </button>

            {menuOpen && (
              <div
                className={`absolute top-9 z-30 w-44 rounded-xl border border-outline-variant bg-surface py-1 text-on-surface shadow-lg ${
                  isMine ? 'right-0' : 'left-0'
                }`}
              >
                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    onReply(message);
                  }}
                  className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium hover:bg-surface-variant/60"
                >
                  <Reply className="h-3.5 w-3.5" /> Balas
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    onCopy(message);
                  }}
                  className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium hover:bg-surface-variant/60"
                >
                  <Copy className="h-3.5 w-3.5" /> Salin
                </button>
                {isMine && !isAi && (
                  <button
                    type="button"
                    onClick={() => {
                      setMenuOpen(false);
                      onEdit(message);
                    }}
                    className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium hover:bg-surface-variant/60"
                  >
                    <Pencil className="h-3.5 w-3.5" /> Edit Pesan
                  </button>
                )}
                {isMine && !isAi && (
                  <button
                    type="button"
                    onClick={() => {
                      setMenuOpen(false);
                      onShowInfo(message);
                    }}
                    className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium hover:bg-surface-variant/60"
                  >
                    <Info className="h-3.5 w-3.5" /> Info Pesan
                  </button>
                )}
                {message.deliveryStatus === 'FAILED' && (
                  <button
                    type="button"
                    onClick={() => {
                      setMenuOpen(false);
                      onRetry(message);
                    }}
                    className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium text-primary hover:bg-surface-variant/60"
                  >
                    <RotateCw className="h-3.5 w-3.5" /> Kirim ulang
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    onDelete(message);
                  }}
                  className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium text-error hover:bg-error-container/40"
                >
                  <Trash2 className="h-3.5 w-3.5" /> Hapus Pesan
                </button>
              </div>
            )}
          </div>

          {/* Reply quote */}
          {message.replyToSender && message.replyToText && (
            <div className="mb-2 rounded-lg border-l-2 border-primary bg-black/5 dark:bg-white/5 px-2.5 py-1.5 text-xs">
              <div className="font-bold text-primary truncate">{message.replyToSender}</div>
              <div className="text-on-surface-variant line-clamp-2">{message.replyToText}</div>
            </div>
          )}

          {/* Attached image */}
          {message.imageDataUrl && (
            <button
              type="button"
              onClick={() => onOpenImage(message.imageDataUrl!)}
              className="mb-2 block overflow-hidden rounded-xl border border-black/10 dark:border-white/10 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              <img
                src={message.imageDataUrl}
                alt="Foto nota"
                className="max-h-60 w-full object-cover"
              />
            </button>
          )}

          {/* Attached document / PDF */}
          {message.fileName && !message.imageDataUrl && (
            <a
              href={message.fileDataUrl || '#'}
              download={message.fileName}
              onClick={(e) => {
                if (!message.fileDataUrl) e.preventDefault();
              }}
              className="mb-2 flex items-center gap-2.5 rounded-xl bg-black/5 dark:bg-white/5 px-3 py-2 text-xs font-medium hover:bg-black/10 dark:hover:bg-white/10"
            >
              <FileText className="h-4 w-4 shrink-0 text-primary" />
              <span className="truncate">{message.fileName}</span>
            </a>
          )}

          {/* Message text */}
          {message.messageText && (
            <p className="whitespace-pre-wrap break-words text-[14.5px] leading-relaxed">
              {message.messageText}
            </p>
          )}

          {/* Financial detection badge */}
          {message.isFinancial && message.detectedAmount != null && (
            <button
              type="button"
              onClick={() => onOpenTransaction(message)}
              title="Buka transaksi di Rekap"
              className={`mt-2 flex w-full items-center justify-between gap-2 rounded-xl px-2.5 py-1.5 text-left text-xs font-semibold transition-opacity hover:opacity-90 ${
                hasMixed
                  ? 'mixed-badge-gradient text-money-mixed-text'
                  : isIncome
                    ? 'bg-money-income-bg text-income'
                    : 'bg-money-expense-bg text-expense'
              }`}
            >
              <span className="flex items-center gap-1.5 min-w-0">
                {!hasMixed &&
                  (isIncome ? (
                    <ArrowDownLeft className="h-3.5 w-3.5 shrink-0" />
                  ) : (
                    <ArrowUpRight className="h-3.5 w-3.5 shrink-0" />
                  ))}
                <span className="truncate font-mono tabular-nums font-bold">
                  {hasMixed ? '' : isIncome ? '+ ' : '- '}
                  {formatRupiah(message.detectedAmount)}
                </span>
                <span className="truncate font-medium opacity-85">
                  ·{' '}
                  {message.detectedCount && message.detectedCount > 1
                    ? `${message.detectedCount} transaksi`
                    : message.detectedCategory}
                </span>
              </span>

              <span
                className="flex shrink-0 items-center gap-0.5 text-[10px] font-bold opacity-80"
                title={
                  message.detectedBy === 'AI'
                    ? 'Transaksi dikenali oleh AI'
                    : 'Transaksi dikenali secara otomatis di perangkat tanpa AI'
                }
              >
                {message.detectedBy === 'AI' ? (
                  <>
                    <Sparkles className="h-3 w-3" />
                    <span>AI</span>
                  </>
                ) : (
                  <Zap className="h-3 w-3" />
                )}
              </span>
            </button>
          )}

          {/* Footer: timestamp, edited label, delivery/read receipt dots */}
          <div className="mt-1 flex items-center justify-end gap-1.5 text-[10.5px] opacity-75">
            {message.editedAt && <span>diedit ·</span>}
            <span className="tabular-nums">{formatClockTime(message.timestamp)}</span>

            {isMine && !isAi && (
              <button
                type="button"
                onClick={() => onShowInfo(message)}
                aria-label="Info Pesan"
                className="inline-flex items-center"
              >
                {message.deliveryStatus === 'FAILED' ? (
                  <AlertCircle className="h-3.5 w-3.5 text-error" />
                ) : message.deliveryStatus === 'PENDING' ? (
                  <span className="inline-block h-2 w-2 rounded-full bg-receipt-pending/50" />
                ) : allRead ? (
                  <span className="inline-block h-2.5 w-2.5 rounded-full rainbow-dot-gradient" />
                ) : anyOtherRead ? (
                  <span className="inline-block h-2 w-2 rounded-full bg-receipt-read" />
                ) : (
                  <span
                    className={`inline-block h-2 w-2 rounded-full ${
                      deliveredCount > 1 ? 'bg-receipt-read/70' : 'bg-receipt-pending'
                    }`}
                  />
                )}
              </button>
            )}
          </div>
        </div>

        {/* Failed inline retry bar */}
        {message.deliveryStatus === 'FAILED' && (
          <button
            type="button"
            onClick={() => onRetry(message)}
            className="mt-1 flex items-center gap-1 px-1 text-xs font-semibold text-error hover:underline"
          >
            <RotateCw className="h-3 w-3" />
            <span>Gagal terkirim · Kirim ulang</span>
          </button>
        )}
      </div>
    </div>
  );
}
