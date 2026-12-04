import React, { useEffect, useRef, useState } from 'react';
import { ChevronDown, Info, MessageSquarePlus, Sparkles, X } from 'lucide-react';
import { DEFAULTS, SENDER_AI } from '../constants/nyachat';
import { useNyaChat } from '../context/NyaChatContext';
import type { ChatMessage } from '../types/models';
import { dayLabel, isSameDay } from '../utils/dateLabels';
import { ChatBubble } from './ChatBubble';
import { ChatInput } from './ChatInput';

export function ChatScreen() {
  const {
    messages,
    session,
    workspace,
    settings,
    quickSuggestions,
    isAiThinking,
    sendChatMessage,
    askAiInChat,
    editChatMessage,
    deleteChatMessage,
    retryChatMessage,
    navigateToTransactionForMessage,
    setViewerImageUrl,
    showSnackbar,
    markAllRead,
  } = useNyaChat();

  const [replyTo, setReplyTo] = useState<{ sender: string; text: string } | null>(null);
  const [editingMsg, setEditingMsg] = useState<ChatMessage | null>(null);
  const [editDraft, setEditDraft] = useState('');
  const [deletingMsg, setDeletingMsg] = useState<ChatMessage | null>(null);
  const [infoMsg, setInfoMsg] = useState<ChatMessage | null>(null);
  const [showJumpBottom, setShowJumpBottom] = useState(false);

  const listRef = useRef<HTMLDivElement | null>(null);
  const bottomRef = useRef<HTMLDivElement | null>(null);
  const isNearBottomRef = useRef(true);
  const initialMountRef = useRef(true);

  const scrollToBottom = (smooth = true) => {
    bottomRef.current?.scrollIntoView({ behavior: smooth ? 'smooth' : 'auto' });
  };

  useEffect(() => {
    markAllRead();
    if (initialMountRef.current || isNearBottomRef.current) {
      initialMountRef.current = false;
      scrollToBottom(false);
    }
  }, [messages.length, markAllRead]);

  const handleScroll = () => {
    const el = listRef.current;
    if (!el) return;
    const distanceFromBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    isNearBottomRef.current = distanceFromBottom <= 180;
    setShowJumpBottom(distanceFromBottom > 180);
  };

  const membersByUid = new Map(workspace?.members.map((m) => [m.uid, m]) ?? []);
  const memberCount = workspace?.members.length ?? 1;
  const myName = session?.name || DEFAULTS.USER_NAME;

  const handleCopy = async (msg: ChatMessage) => {
    try {
      await navigator.clipboard.writeText(msg.messageText);
      showSnackbar('Disalin');
    } catch {
      showSnackbar('Gagal menyalin teks');
    }
  };

  const resolveMemberName = (uid: string) => {
    const m = membersByUid.get(uid);
    return m ? m.label || m.name : uid === session?.uid ? myName : 'Anggota';
  };

  return (
    <div className="relative flex h-full flex-col chat-grid-bg">
      {/* Scrollable chat feed */}
      <div
        ref={listRef}
        onScroll={handleScroll}
        className="flex-1 overflow-y-auto px-3 py-4 sm:px-5"
      >
        <div className="mx-auto flex max-w-4xl flex-col gap-2">
          {messages.length === 0 ? (
            <div className="flex min-h-[55vh] flex-col items-center justify-center px-6 text-center">
              <div className="mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-primary-container/60 text-primary">
                <MessageSquarePlus className="h-8 w-8" />
              </div>
              <h2 className="text-lg font-bold text-on-surface">Belum ada diskusi</h2>
              <p className="mt-1.5 max-w-sm text-sm text-on-surface-variant">
                Kirim pesan atau catat transaksi untuk memulai. Contoh: &ldquo;Makan siang 25rb&rdquo; atau &ldquo;Gajian 5jt&rdquo;.
              </p>
            </div>
          ) : (
            messages.map((msg, idx) => {
              const prev = idx > 0 ? messages[idx - 1] : null;
              const showDateDivider = !prev || !isSameDay(prev.timestamp, msg.timestamp);
              const isMine =
                msg.sender !== SENDER_AI &&
                (msg.senderUid ? msg.senderUid === session?.uid : msg.sender === myName);
              const showSenderHeader =
                !prev ||
                showDateDivider ||
                prev.sender !== msg.sender ||
                prev.senderUid !== msg.senderUid;
              const member = msg.senderUid ? membersByUid.get(msg.senderUid) : undefined;

              return (
                <React.Fragment key={msg.id}>
                  {showDateDivider && (
                    <div className="my-3 flex justify-center">
                      <span className="rounded-full bg-surface-variant/85 px-3.5 py-1 text-[11px] font-semibold text-on-surface-variant shadow-2xs">
                        {dayLabel(msg.timestamp)}
                      </span>
                    </div>
                  )}

                  <div className={showSenderHeader ? 'mt-2' : 'mt-0.5'}>
                    <ChatBubble
                      message={msg}
                      isMine={isMine}
                      showSenderHeader={showSenderHeader}
                      isDark={settings.isDarkMode}
                      memberCount={memberCount}
                      senderPhotoUrl={member?.photoUrl}
                      senderCustomAvatarUrl={member?.customAvatarUrl}
                      senderAvatarSource={member?.avatarSource}
                      onReply={(m) =>
                        setReplyTo({
                          sender: m.sender === SENDER_AI ? 'Asisten AI' : m.sender,
                          text: m.messageText || 'Lampiran',
                        })
                      }
                      onEdit={(m) => {
                        setEditingMsg(m);
                        setEditDraft(m.messageText);
                      }}
                      onDelete={(m) => setDeletingMsg(m)}
                      onCopy={(m) => void handleCopy(m)}
                      onRetry={(m) => void retryChatMessage(m.id)}
                      onShowInfo={(m) => setInfoMsg(m)}
                      onOpenImage={(url) => setViewerImageUrl(url)}
                      onOpenTransaction={navigateToTransactionForMessage}
                    />
                  </div>
                </React.Fragment>
              );
            })
          )}

          {isAiThinking && (
            <div className="mt-2 flex items-center gap-2 self-start rounded-2xl border border-ai/25 bg-ai-bg px-3.5 py-2 text-xs font-medium text-ai-text">
              <Sparkles className="h-3.5 w-3.5 animate-spin" />
              <span>AI sedang memproses…</span>
            </div>
          )}

          <div ref={bottomRef} />
        </div>
      </div>

      {/* Jump to bottom floating button */}
      {showJumpBottom && (
        <button
          type="button"
          onClick={() => scrollToBottom(true)}
          aria-label="Ke pesan terbaru"
          className="absolute bottom-24 right-5 z-20 flex h-11 w-11 items-center justify-center rounded-full border border-outline-variant bg-surface text-on-surface shadow-md hover:bg-surface-variant transition-colors"
        >
          <ChevronDown className="h-5 w-5" />
        </button>
      )}

      {/* Composer */}
      <ChatInput
        quickSuggestions={quickSuggestions}
        replyTo={replyTo}
        onCancelReply={() => setReplyTo(null)}
        onSend={async (txt, opts) => {
          const currentReply = replyTo ?? undefined;
          setReplyTo(null);
          await sendChatMessage(txt, { ...opts, replyTo: currentReply });
        }}
        onAskAi={askAiInChat}
        disabled={isAiThinking}
      />

      {/* Edit Message Modal */}
      {editingMsg && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        >
          <div className="w-full max-w-md rounded-2xl bg-surface p-5 shadow-xl border border-outline-variant/50">
            <h3 className="text-base font-bold text-on-surface">Edit Pesan</h3>
            <p className="mt-1 text-xs text-on-surface-variant">
              Ubah isi pesan. Jika berisi catatan keuangan, Rekap diperbarui otomatis.
            </p>
            <textarea
              rows={3}
              value={editDraft}
              onChange={(e) => setEditDraft(e.target.value)}
              className="mt-3 w-full rounded-xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
            <div className="mt-4 flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setEditingMsg(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant/60"
              >
                Batal
              </button>
              <button
                type="button"
                disabled={!editDraft.trim()}
                onClick={async () => {
                  const id = editingMsg.id;
                  const txt = editDraft;
                  setEditingMsg(null);
                  await editChatMessage(id, txt);
                }}
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-on-primary disabled:opacity-40"
              >
                Simpan Perubahan
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Delete Message Confirm */}
      {deletingMsg && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        >
          <div className="w-full max-w-sm rounded-2xl bg-surface p-5 shadow-xl border border-outline-variant/50">
            <h3 className="text-base font-bold text-on-surface">Hapus pesan?</h3>
            <p className="mt-1.5 text-sm text-on-surface-variant">
              Pesan ini akan dihapus permanen dari obrolan.
            </p>
            <div className="mt-5 flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setDeletingMsg(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant/60"
              >
                Batal
              </button>
              <button
                type="button"
                onClick={() => {
                  const id = deletingMsg.id;
                  setDeletingMsg(null);
                  deleteChatMessage(id);
                }}
                className="rounded-xl bg-error px-4 py-2 text-sm font-semibold text-white"
              >
                Hapus
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Message Info Modal */}
      {infoMsg && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        >
          <div className="w-full max-w-sm rounded-2xl bg-surface p-5 shadow-xl border border-outline-variant/50">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Info className="h-5 w-5 text-primary" />
                <h3 className="text-base font-bold text-on-surface">Info Pesan</h3>
              </div>
              <button
                type="button"
                onClick={() => setInfoMsg(null)}
                className="rounded-full p-1 text-on-surface-variant hover:bg-surface-variant"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <div className="mt-4 space-y-3 text-sm">
              <div>
                <div className="text-xs font-bold uppercase tracking-wide text-on-surface-variant">
                  Diterima
                </div>
                <div className="mt-1 text-on-surface">
                  {(infoMsg.deliveredBy ?? []).length > 0
                    ? (infoMsg.deliveredBy ?? []).map(resolveMemberName).join(', ')
                    : '—'}
                </div>
              </div>
              <div>
                <div className="text-xs font-bold uppercase tracking-wide text-on-surface-variant">
                  Dibaca
                </div>
                <div className="mt-1 text-on-surface">
                  {(infoMsg.readBy ?? []).length > 0
                    ? (infoMsg.readBy ?? []).map(resolveMemberName).join(', ')
                    : '—'}
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
