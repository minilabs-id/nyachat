import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import {
  CATEGORIES,
  DEFAULT_SUGGESTIONS,
  DEFAULTS,
  PRESENCE,
  ROLES,
  SENDER_AI,
  TRANSACTION_TYPES,
} from '../constants/nyachat';
import type {
  AppSettings,
  BackupData,
  ChatMessage,
  FinancialTransaction,
  SnackbarState,
  SyncState,
  TabId,
  TransactionType,
  UserSession,
  Workspace,
  WorkspaceRole,
} from '../types/models';
import { formatRupiah, normalizeAmount } from '../utils/currency';
import { formatTimestampForFile } from '../utils/dateLabels';
import {
  askAiChat,
  generateFinancialAuditReport,
  generateFrequentTransactionSuggestions,
  generateMonthlyAnalysisReport,
  isAiAvailable,
  parseChatMessageWithAi,
} from '../services/aiService';
import { answerFinancialQuestionFromData } from '../services/analytics';
import {
  encryptToEnvelope,
  generateRecoveryKey,
  generateSecurePin,
  isEncryptedEnvelope,
  PinAttemptLimiter,
} from '../services/crypto';
import {
  buildBackupJson,
  buildRecapCsv,
  parseBackupJson,
  triggerFileDownload,
} from '../services/exporter';
import { isFinancialQuestion } from '../services/offlineParser';
import {
  clearWorkspaceData,
  createOwnerWorkspace,
  deleteWorkspaceIfEmpty,
  getMemberLimit,
  loadPinAttempts,
  loadSession,
  loadSettings,
  loadWorkspaceMessages,
  loadWorkspaces,
  loadWorkspaceTransactions,
  savePinAttempts,
  saveSession,
  saveSettings,
  saveWorkspaceMessages,
  saveWorkspaces,
  saveWorkspaceTransactions,
  updateMemberPresence,
  updateMemberRoleInWorkspace,
} from '../services/storage';

interface NyaChatContextValue {
  settings: AppSettings;
  session: UserSession | null;
  workspace: Workspace | null;
  messages: ChatMessage[];
  transactions: FinancialTransaction[];
  activeTab: TabId;
  setActiveTab: (tab: TabId) => void;
  highlightedTransactionId: string | null;
  clearHighlightedTransaction: () => void;
  syncState: SyncState;
  lastSyncedAt: number | null;
  isAiThinking: boolean;
  quickSuggestions: string[];
  snackbar: SnackbarState | null;
  dismissSnackbar: () => void;
  showSnackbar: (
    message: string,
    opts?: { tone?: SnackbarState['tone']; actionLabel?: string; onAction?: () => void }
  ) => void;

  // Onboarding & Auth
  signInProfile: (name: string, email: string, photoUrl?: string) => void;
  createWorkspaceWithPin: (displayName: string) => {
    ok: boolean;
    pin?: string;
    error?: string;
  };
  newlyCreatedPin: string | null;
  acknowledgeCreatedPin: () => void;
  joinWorkspaceWithPin: (
    pin: string,
    displayName: string
  ) => { ok: boolean; status?: 'member' | 'pending'; error?: string; lockSeconds?: number };
  cancelPendingJoin: () => void;
  pendingJoinPin: string | null;

  // Navigation / Sheet triggers
  activeSheet:
    | null
    | 'settings'
    | 'profile'
    | 'members'
    | 'addTx'
    | 'editTx'
    | 'aiReport'
    | 'pin'
    | 'geminiKey'
    | 'openRouterKey'
    | 'clearData'
    | 'logout'
    | 'leaveWorkspace'
    | 'privacyUpdate';
  openSheet: (sheet: NyaChatContextValue['activeSheet']) => void;
  closeSheet: () => void;
  editingTransaction: FinancialTransaction | null;
  openEditTransaction: (tx: FinancialTransaction) => void;
  viewerImageUrl: string | null;
  setViewerImageUrl: (url: string | null) => void;
  aiReportState: { text: string; isError: boolean; kind: 'audit' | 'monthly' } | null;
  isLoadingReport: boolean;
  openAuditReport: () => Promise<void>;
  openMonthlyReport: () => Promise<void>;
  retryReport: () => Promise<void>;

  // Chat actions
  sendChatMessage: (
    text: string,
    opts?: {
      imageDataUrl?: string;
      fileDataUrl?: string;
      fileName?: string;
      replyTo?: { sender: string; text: string };
    }
  ) => Promise<void>;
  askAiInChat: (prompt: string) => Promise<void>;
  editChatMessage: (messageId: string, newText: string) => Promise<void>;
  deleteChatMessage: (messageId: string) => void;
  retryChatMessage: (messageId: string) => Promise<void>;
  navigateToTransactionForMessage: (message: ChatMessage) => void;
  markAllRead: () => void;

  // Transaction actions
  addManualTransaction: (data: {
    type: TransactionType;
    category: string;
    amount: number;
    description: string;
    timestamp: number;
  }) => void;
  updateTransaction: (
    id: string,
    data: {
      type: TransactionType;
      category: string;
      amount: number;
      description: string;
      timestamp: number;
    }
  ) => void;
  deleteTransaction: (id: string) => void;

  // Settings & Profile actions
  toggleDarkMode: () => void;
  toggleChatNotifications: () => void;
  saveGeminiKey: (key: string) => void;
  saveOpenRouterKey: (key: string) => void;
  toggleBackupEncrypted: () => void;
  exportCsv: () => void;
  downloadBackupFile: (passphrase?: string) => Promise<void>;
  restoreFromBackupText: (
    rawText: string,
    passphrase?: string
  ) => Promise<'ok' | 'need_passphrase' | 'wrong_passphrase' | 'cross_family' | 'invalid'>;
  confirmRestoreBackup: (data: BackupData) => void;
  pendingCrossFamilyRestore: BackupData | null;
  clearPendingCrossFamilyRestore: () => void;
  clearAllLocalData: () => void;
  updateProfileName: (name: string) => void;
  updateProfileAvatar: (source: 'google' | 'custom' | 'default', customDataUrl?: string) => void;
  logout: (deleteLocalData: boolean) => void;
  leaveWorkspace: () => { ok: boolean; error?: string };

  // Member management
  renameWorkspace: (newName: string) => void;
  approveJoinRequest: (uid: string) => { ok: boolean; error?: string };
  rejectJoinRequest: (uid: string) => void;
  updateMemberLabel: (uid: string, label: string) => void;
  changeMemberRole: (uid: string, role: WorkspaceRole) => { ok: boolean; error?: string };
  removeMember: (uid: string) => void;
}

const NyaChatContext = createContext<NyaChatContextValue | null>(null);

const CHANNEL_NAME = 'nyachat_workspace_sync_v1';

function buildBadgePatchFromTransactions(
  msg: ChatMessage,
  allTxs: FinancialTransaction[]
): ChatMessage {
  const linked = allTxs.filter(
    (t) =>
      (t.sourceMessageCloudId && t.sourceMessageCloudId === msg.cloudId) ||
      (t.chatMessageId && t.chatMessageId === msg.id)
  );
  if (linked.length === 0) {
    return {
      ...msg,
      isFinancial: false,
      detectedAmount: undefined,
      detectedCategory: undefined,
      detectedType: undefined,
      detectedCount: undefined,
      hasMixedTypes: undefined,
    };
  }
  const hasIncome = linked.some((t) => t.type === TRANSACTION_TYPES.INCOME);
  const hasExpense = linked.some((t) => t.type === TRANSACTION_TYPES.EXPENSE);
  const totalAmount = linked.reduce((s, t) => s + t.amount, 0);
  return {
    ...msg,
    isFinancial: true,
    detectedAmount: totalAmount,
    detectedCategory: linked[0].category,
    detectedType: linked[0].type,
    detectedCount: linked.length,
    hasMixedTypes: hasIncome && hasExpense,
  };
}

export function NyaChatProvider({ children }: { children: React.ReactNode }) {
  const [settings, setSettings] = useState<AppSettings>(() => loadSettings());
  const [session, setSession] = useState<UserSession | null>(() => loadSession());
  const [workspace, setWorkspace] = useState<Workspace | null>(() => {
    const s = loadSession();
    if (!s?.workspacePin) return null;
    const all = loadWorkspaces();
    const ws = all[s.workspacePin];
    if (!ws || !ws.members.some((m) => m.uid === s.uid)) return null;
    return ws;
  });
  const [newlyCreatedPin, setNewlyCreatedPin] = useState<string | null>(null);
  const [pendingJoinPin, setPendingJoinPin] = useState<string | null>(null);
  const [messages, setMessages] = useState<ChatMessage[]>(() => {
    const s = loadSession();
    return s?.workspacePin ? loadWorkspaceMessages(s.workspacePin) : [];
  });
  const [transactions, setTransactions] = useState<FinancialTransaction[]>(() => {
    const s = loadSession();
    return s?.workspacePin ? loadWorkspaceTransactions(s.workspacePin) : [];
  });

  const [activeTab, setActiveTab] = useState<TabId>('diskusi');
  const [highlightedTransactionId, setHighlightedTransactionId] = useState<string | null>(null);
  const [syncState, setSyncState] = useState<SyncState>(() =>
    typeof navigator !== 'undefined' && navigator.onLine ? 'SYNCED' : 'OFFLINE'
  );
  const [lastSyncedAt, setLastSyncedAt] = useState<number | null>(() => Date.now());
  const [isAiThinking, setIsAiThinking] = useState(false);
  const [quickSuggestions, setQuickSuggestions] = useState<string[]>(DEFAULT_SUGGESTIONS);
  const [snackbar, setSnackbar] = useState<SnackbarState | null>(null);

  const [activeSheet, setActiveSheet] = useState<NyaChatContextValue['activeSheet']>(null);
  const [editingTransaction, setEditingTransaction] = useState<FinancialTransaction | null>(null);
  const [viewerImageUrl, setViewerImageUrl] = useState<string | null>(null);
  const [aiReportState, setAiReportState] = useState<{
    text: string;
    isError: boolean;
    kind: 'audit' | 'monthly';
  } | null>(null);
  const [isLoadingReport, setIsLoadingReport] = useState(false);
  const [pendingCrossFamilyRestore, setPendingCrossFamilyRestore] = useState<BackupData | null>(null);

  const snackTimerRef = useRef<number | null>(null);
  const broadcastRef = useRef<BroadcastChannel | null>(null);
  const pendingJoinPinRef = useRef<string | null>(pendingJoinPin);
  useEffect(() => {
    pendingJoinPinRef.current = pendingJoinPin;
  }, [pendingJoinPin]);

  const dismissSnackbar = useCallback(() => {
    if (snackTimerRef.current) clearTimeout(snackTimerRef.current);
    setSnackbar(null);
  }, []);

  const showSnackbar = useCallback(
    (
      message: string,
      opts?: { tone?: SnackbarState['tone']; actionLabel?: string; onAction?: () => void }
    ) => {
      if (snackTimerRef.current) clearTimeout(snackTimerRef.current);
      const id = Date.now();
      setSnackbar({
        id,
        message,
        tone: opts?.tone ?? 'default',
        actionLabel: opts?.actionLabel,
        onAction: opts?.onAction,
      });
      snackTimerRef.current = window.setTimeout(() => {
        setSnackbar((prev) => (prev?.id === id ? null : prev));
      }, 4500);
    },
    []
  );

  // Sync dark class on <html>
  useEffect(() => {
    const root = document.documentElement;
    if (settings.isDarkMode) root.classList.add('dark');
    else root.classList.remove('dark');
  }, [settings.isDarkMode]);

  // Network status listener
  useEffect(() => {
    const onOnline = () => setSyncState('SYNCED');
    const onOffline = () => setSyncState('OFFLINE');
    window.addEventListener('online', onOnline);
    window.addEventListener('offline', onOffline);
    return () => {
      window.removeEventListener('online', onOnline);
      window.removeEventListener('offline', onOffline);
    };
  }, []);

  const checkPendingJoinStatus = useCallback(
    (pinToCheck: string | null, activeSession: UserSession | null) => {
      if (!pinToCheck || !activeSession?.uid) return;
      const all = loadWorkspaces();
      const ws = all[pinToCheck];
      if (!ws) {
        setPendingJoinPin(null);
        showSnackbar('Workspace tidak ditemukan lagi.', { tone: 'error' });
        return;
      }
      const member = ws.members.find((m) => m.uid === activeSession.uid);
      if (member) {
        const nextSession: UserSession = {
          ...activeSession,
          workspacePin: pinToCheck,
          role: member.role,
        };
        saveSession(nextSession);
        setSession(nextSession);
        setWorkspace(ws);
        setMessages(loadWorkspaceMessages(pinToCheck));
        setTransactions(loadWorkspaceTransactions(pinToCheck));
        setPendingJoinPin(null);
        showSnackbar('Permintaan disetujui! Selamat datang.');
        return;
      }
      const stillPending = ws.joinRequests.some((r) => r.uid === activeSession.uid);
      if (!stillPending) {
        setPendingJoinPin(null);
        showSnackbar('Permintaan bergabung ditolak oleh pemilik workspace.', { tone: 'error' });
      }
    },
    [showSnackbar]
  );

  const reloadFromStorage = useCallback(() => {
    setSettings(loadSettings());
    const s = loadSession();
    setSession(s);

    if (!s) {
      setWorkspace(null);
      setMessages([]);
      setTransactions([]);
      setPendingJoinPin(null);
      setNewlyCreatedPin(null);
      return;
    }

    if (pendingJoinPinRef.current) {
      checkPendingJoinStatus(pendingJoinPinRef.current, s);
    }

    if (!s.workspacePin) {
      setWorkspace(null);
      setMessages([]);
      setTransactions([]);
      return;
    }

    const all = loadWorkspaces();
    const ws = all[s.workspacePin] ?? null;
    const member = ws?.members.find((m) => m.uid === s.uid);

    if (!ws || !member) {
      const nextSession: UserSession = { ...s, workspacePin: null, role: null };
      saveSession(nextSession);
      setSession(nextSession);
      setWorkspace(null);
      setMessages([]);
      setTransactions([]);
      return;
    }

    if (s.role !== member.role) {
      const syncedSession: UserSession = { ...s, role: member.role };
      saveSession(syncedSession);
      setSession(syncedSession);
    }

    setWorkspace(ws);
    setMessages(loadWorkspaceMessages(s.workspacePin));
    setTransactions(loadWorkspaceTransactions(s.workspacePin));
    setLastSyncedAt(Date.now());
  }, [checkPendingJoinStatus]);

  // Cross-tab BroadcastChannel sync so multi-tab sessions stay live
  useEffect(() => {
    if (typeof BroadcastChannel === 'undefined') return;
    const ch = new BroadcastChannel(CHANNEL_NAME);
    broadcastRef.current = ch;
    ch.onmessage = () => {
      reloadFromStorage();
    };
    const onStorage = (e: StorageEvent) => {
      if (e.key && e.key.startsWith('nyachat:')) reloadFromStorage();
    };
    window.addEventListener('storage', onStorage);
    return () => {
      ch.close();
      window.removeEventListener('storage', onStorage);
    };
  }, [reloadFromStorage]);

  const notifyBroadcast = useCallback(() => {
    setLastSyncedAt(Date.now());
    broadcastRef.current?.postMessage({ type: 'sync', at: Date.now() });
  }, []);

  // Presence heartbeat
  useEffect(() => {
    if (!session?.workspacePin || !session.uid) return;
    const updated = updateMemberPresence(session.workspacePin, session.uid);
    if (updated) setWorkspace(updated);
    const interval = window.setInterval(() => {
      if (document.visibilityState !== 'visible') return;
      if (!session?.workspacePin) return;
      const ws = updateMemberPresence(session.workspacePin, session.uid);
      if (ws) setWorkspace(ws);
    }, PRESENCE.HEARTBEAT_INTERVAL_MS);
    return () => window.clearInterval(interval);
  }, [session?.workspacePin, session?.uid]);

  // Poll pending join approval / rejection
  useEffect(() => {
    if (!pendingJoinPin || !session?.uid) return;
    const id = window.setInterval(() => {
      checkPendingJoinStatus(pendingJoinPin, session);
    }, 2000);
    return () => window.clearInterval(id);
  }, [pendingJoinPin, session, checkPendingJoinStatus]);

  // Refresh quick suggestions when transactions change
  useEffect(() => {
    let active = true;
    generateFrequentTransactionSuggestions(
      transactions,
      settings.geminiApiKey,
      settings.openRouterApiKey
    ).then((list) => {
      if (active) setQuickSuggestions(list);
    });
    return () => {
      active = false;
    };
  }, [transactions, settings.geminiApiKey, settings.openRouterApiKey]);

  const persistMessages = useCallback(
    (pin: string, next: ChatMessage[]) => {
      saveWorkspaceMessages(pin, next);
      setMessages(loadWorkspaceMessages(pin));
      notifyBroadcast();
    },
    [notifyBroadcast]
  );

  const persistTransactions = useCallback(
    (pin: string, next: FinancialTransaction[]) => {
      saveWorkspaceTransactions(pin, next);
      setTransactions(loadWorkspaceTransactions(pin));
      notifyBroadcast();
    },
    [notifyBroadcast]
  );

  const syncLinkedMessageBadges = useCallback(
    (pin: string, nextTxs: FinancialTransaction[], targetIds: Set<string>) => {
      if (targetIds.size === 0) return;
      const currentMsgs = loadWorkspaceMessages(pin);
      let changed = false;
      const updatedMsgs = currentMsgs.map((m) => {
        if (!targetIds.has(m.id) && !targetIds.has(m.cloudId)) return m;
        changed = true;
        return buildBadgePatchFromTransactions(m, nextTxs);
      });
      if (changed) {
        persistMessages(pin, updatedMsgs);
      }
    },
    [persistMessages]
  );

  const signInProfile = useCallback((name: string, email: string, photoUrl?: string) => {
    const cleanEmail = email.trim().toLowerCase() || 'pengguna@nyachat.local';
    const uid = `user_${btoa(unescape(encodeURIComponent(cleanEmail))).replace(/[^a-zA-Z0-9]/g, '').slice(0, 16)}`;
    const next: UserSession = {
      uid,
      name: name.trim() || DEFAULTS.USER_NAME,
      email: cleanEmail,
      photoUrl,
      avatarSource: photoUrl ? 'google' : 'default',
      workspacePin: null,
      role: null,
    };
    saveSession(next);
    setSession(next);
  }, []);

  const createWorkspaceWithPin = useCallback(
    (displayName: string) => {
      const activeUser: UserSession = session ?? {
        uid: `user_${crypto.randomUUID().slice(0, 12)}`,
        name: displayName.trim() || DEFAULTS.USER_NAME,
        email: 'lokal@nyachat.app',
        avatarSource: 'default',
        workspacePin: null,
        role: null,
      };
      const updatedUser: UserSession = {
        ...activeUser,
        name: displayName.trim() || activeUser.name || DEFAULTS.USER_NAME,
      };
      const pin = generateSecurePin(DEFAULTS.PIN_LENGTH);
      const res = createOwnerWorkspace(pin, updatedUser);
      if (!res.ok) {
        return {
          ok: false,
          error:
            res.reason === 'owned_elsewhere'
              ? 'Kamu sudah punya workspace lain sebagai pemilik. Hapus workspace lama atau serahkan kepemilikan sebelum membuat baru.'
              : 'PIN ini sudah dimiliki oleh pengguna lain.',
        };
      }
      const nextSession: UserSession = {
        ...updatedUser,
        workspacePin: pin,
        role: ROLES.OWNER,
      };
      saveSession(nextSession);
      setSession(nextSession);
      setWorkspace(res.workspace);
      setMessages(loadWorkspaceMessages(pin));
      setTransactions(loadWorkspaceTransactions(pin));
      setNewlyCreatedPin(pin);
      notifyBroadcast();
      return { ok: true, pin };
    },
    [session, notifyBroadcast]
  );

  const acknowledgeCreatedPin = useCallback(() => {
    setNewlyCreatedPin(null);
  }, []);

  const joinWorkspaceWithPin = useCallback(
    (pinRaw: string, displayName: string) => {
      const pin = pinRaw.replace(/\D/g, '');
      const attempts = loadPinAttempts();
      const now = Date.now();
      const lockSec = PinAttemptLimiter.remainingLockSeconds(attempts, now);
      if (lockSec > 0) {
        return {
          ok: false,
          lockSeconds: lockSec,
          error: `Terlalu banyak percobaan PIN. Coba lagi dalam ${lockSec} detik.`,
        };
      }

      if (pin.length !== 8 && pin.length !== 6) {
        return { ok: false, error: 'PIN harus 8 digit angka (PIN 6 digit lama tetap diterima).' };
      }

      const nextAttempts = [...attempts.filter((t) => now - t < PinAttemptLimiter.WINDOW_MS), now];
      savePinAttempts(nextAttempts);

      const all = loadWorkspaces();
      const ws = all[pin];
      if (!ws) {
        return {
          ok: false,
          error: 'PIN tidak ditemukan. Pastikan PIN yang dimasukkan benar dan workspace sudah dibuat.',
        };
      }

      const activeUser: UserSession = {
        ...(session ?? {
          uid: `user_${crypto.randomUUID().slice(0, 12)}`,
          email: 'anggota@nyachat.app',
          avatarSource: 'default',
        }),
        name: displayName.trim() || session?.name || DEFAULTS.USER_NAME,
        workspacePin: session?.workspacePin ?? null,
        role: session?.role ?? null,
      };

      const existingMember = ws.members.find((m) => m.uid === activeUser.uid);
      if (existingMember) {
        const nextSession: UserSession = {
          ...activeUser,
          workspacePin: pin,
          role: existingMember.role,
        };
        saveSession(nextSession);
        setSession(nextSession);
        setWorkspace(ws);
        setMessages(loadWorkspaceMessages(pin));
        setTransactions(loadWorkspaceTransactions(pin));
        setNewlyCreatedPin(null);
        return { ok: true, status: 'member' as const };
      }

      const hasReq = ws.joinRequests.some((r) => r.uid === activeUser.uid);
      if (!hasReq) {
        ws.joinRequests = [
          ...ws.joinRequests,
          {
            uid: activeUser.uid,
            name: activeUser.name,
            email: activeUser.email,
            photoUrl: activeUser.photoUrl,
            requestedAt: now,
          },
        ];
        all[pin] = ws;
        saveWorkspaces(all);
        notifyBroadcast();
      }
      saveSession(activeUser);
      setSession(activeUser);
      setPendingJoinPin(pin);
      return { ok: true, status: 'pending' as const };
    },
    [session, notifyBroadcast]
  );

  const cancelPendingJoin = useCallback(() => {
    if (pendingJoinPin && session?.uid) {
      const all = loadWorkspaces();
      const ws = all[pendingJoinPin];
      if (ws) {
        ws.joinRequests = ws.joinRequests.filter((r) => r.uid !== session.uid);
        all[pendingJoinPin] = ws;
        saveWorkspaces(all);
        notifyBroadcast();
      }
    }
    setPendingJoinPin(null);
  }, [pendingJoinPin, session?.uid, notifyBroadcast]);

  const sendChatMessage = useCallback(
    async (
      text: string,
      opts?: {
        imageDataUrl?: string;
        fileDataUrl?: string;
        fileName?: string;
        replyTo?: { sender: string; text: string };
      }
    ) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const trimmed = text.trim();
      if (!trimmed && !opts?.imageDataUrl && !opts?.fileDataUrl) return;

      const msgCloudId = crypto.randomUUID();
      const now = Date.now();
      const senderName = session.name || DEFAULTS.USER_NAME;

      const baseMsg: ChatMessage = {
        id: msgCloudId,
        cloudId: msgCloudId,
        sender: senderName,
        senderUid: session.uid,
        messageText: trimmed || (opts?.imageDataUrl ? 'Foto nota' : opts?.fileName || 'Dokumen'),
        timestamp: now,
        isFinancial: false,
        imageDataUrl: opts?.imageDataUrl,
        fileDataUrl: opts?.fileDataUrl,
        fileName: opts?.fileName,
        replyToSender: opts?.replyTo?.sender,
        replyToText: opts?.replyTo?.text,
        deliveryStatus: 'PENDING',
        deliveredBy: [session.uid],
        readBy: [session.uid],
      };

      const currentMsgs = loadWorkspaceMessages(pin);
      persistMessages(pin, [...currentMsgs, baseMsg]);

      setIsAiThinking(true);
      try {
        // Check if financial question first (without image)
        if (!opts?.imageDataUrl && trimmed && isFinancialQuestion(trimmed)) {
          const latestBeforeAnswer = loadWorkspaceMessages(pin);
          if (!latestBeforeAnswer.some((m) => m.id === msgCloudId)) return;

          const currentTxs = loadWorkspaceTransactions(pin);
          const answer = answerFinancialQuestionFromData(trimmed, currentTxs);
          const syncedUserMsg: ChatMessage = { ...baseMsg, deliveryStatus: 'SYNCED' };
          const aiMsgId = crypto.randomUUID();
          const aiMsg: ChatMessage = {
            id: aiMsgId,
            cloudId: aiMsgId,
            sender: SENDER_AI,
            senderUid: 'ai',
            messageText: answer,
            timestamp: Math.max(Date.now(), now + 1),
            isFinancial: false,
            deliveryStatus: 'SYNCED',
            deliveredBy: [session.uid],
            readBy: [session.uid],
          };
          const latest = latestBeforeAnswer.map((m) =>
            m.id === msgCloudId ? syncedUserMsg : m
          );
          persistMessages(pin, [...latest, aiMsg]);
          return;
        }

        const parsed = await parseChatMessageWithAi(
          trimmed,
          senderName,
          currentMsgs.slice(-6),
          settings.geminiApiKey,
          settings.openRouterApiKey,
          opts?.imageDataUrl,
          now
        );

        // Guard: ensure source message wasn't deleted while AI/parser was running
        const latestMsgsBeforeSave = loadWorkspaceMessages(pin);
        if (!latestMsgsBeforeSave.some((m) => m.id === msgCloudId)) {
          return;
        }

        let updatedMsg: ChatMessage = {
          ...baseMsg,
          deliveryStatus: 'SYNCED',
        };

        if (parsed.containsTransaction && parsed.transactions.length > 0) {
          const txsToAdd: FinancialTransaction[] = parsed.transactions
            .map((t) => ({
              id: crypto.randomUUID(),
              cloudId: '',
              type: t.type,
              category: t.category,
              amount: normalizeAmount(t.amount),
              description: t.description || trimmed || 'Transaksi chat',
              loggedBy: senderName,
              authorUid: session.uid,
              timestamp: t.timestamp ?? now,
              chatMessageId: msgCloudId,
              sourceMessageCloudId: msgCloudId,
            }))
            .filter((tx) => tx.amount > 0)
            .map((tx) => ({ ...tx, cloudId: tx.id }));

          if (txsToAdd.length > 0) {
            const existingTxs = loadWorkspaceTransactions(pin);
            const nextTxs = [...txsToAdd, ...existingTxs];
            persistTransactions(pin, nextTxs);

            updatedMsg = {
              ...buildBadgePatchFromTransactions(updatedMsg, nextTxs),
              detectedBy: parsed.detectedBy ?? 'HEURISTIK',
            };

            const addedIds = new Set(txsToAdd.map((t) => t.id));
            const totalAmount = txsToAdd.reduce((s, t) => s + t.amount, 0);
            const hasIncome = txsToAdd.some((t) => t.type === TRANSACTION_TYPES.INCOME);
            const hasExpense = txsToAdd.some((t) => t.type === TRANSACTION_TYPES.EXPENSE);
            const summaryLabel =
              txsToAdd.length === 1
                ? `${txsToAdd[0].category} · ${formatRupiah(txsToAdd[0].amount)}`
                : `${txsToAdd.length} transaksi · ${formatRupiah(totalAmount)}`;

            showSnackbar(`Tercatat: ${summaryLabel}`, {
              tone: hasIncome && !hasExpense ? 'income' : 'expense',
              actionLabel: 'Urungkan',
              onAction: () => {
                const latestTxs = loadWorkspaceTransactions(pin).filter((t) => !addedIds.has(t.id));
                persistTransactions(pin, latestTxs);
                syncLinkedMessageBadges(pin, latestTxs, new Set([msgCloudId]));
              },
            });
          }
        }

        const latestMsgs = loadWorkspaceMessages(pin).map((m) =>
          m.id === msgCloudId ? updatedMsg : m
        );
        persistMessages(pin, latestMsgs);
      } finally {
        setIsAiThinking(false);
      }
    },
    [
      session,
      settings.geminiApiKey,
      settings.openRouterApiKey,
      persistMessages,
      persistTransactions,
      showSnackbar,
      syncLinkedMessageBadges,
    ]
  );

  const askAiInChat = useCallback(
    async (prompt: string) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const trimmed = prompt.trim();
      if (!trimmed) return;

      const now = Date.now();
      const userId = crypto.randomUUID();
      const userMsg: ChatMessage = {
        id: userId,
        cloudId: userId,
        sender: session.name || DEFAULTS.USER_NAME,
        senderUid: session.uid,
        messageText: trimmed,
        timestamp: now,
        isFinancial: false,
        deliveryStatus: 'SYNCED',
        deliveredBy: [session.uid],
        readBy: [session.uid],
      };

      persistMessages(pin, [...loadWorkspaceMessages(pin), userMsg]);
      setIsAiThinking(true);
      try {
        const currentTxs = loadWorkspaceTransactions(pin);
        let reply: string;
        if (
          isFinancialQuestion(trimmed) &&
          !isAiAvailable(settings.geminiApiKey, settings.openRouterApiKey)
        ) {
          reply = answerFinancialQuestionFromData(trimmed, currentTxs);
        } else {
          reply = await askAiChat(
            trimmed,
            settings.geminiApiKey,
            settings.openRouterApiKey,
            currentTxs
          );
        }
        const aiId = crypto.randomUUID();
        const aiMsg: ChatMessage = {
          id: aiId,
          cloudId: aiId,
          sender: SENDER_AI,
          senderUid: 'ai',
          messageText: reply,
          timestamp: Math.max(Date.now(), now + 1),
          isFinancial: false,
          deliveryStatus: 'SYNCED',
          deliveredBy: [session.uid],
          readBy: [session.uid],
        };
        persistMessages(pin, [...loadWorkspaceMessages(pin), aiMsg]);
      } finally {
        setIsAiThinking(false);
      }
    },
    [session, settings.geminiApiKey, settings.openRouterApiKey, persistMessages]
  );

  const editChatMessage = useCallback(
    async (messageId: string, newText: string) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const trimmed = newText.trim();
      if (!trimmed) return;

      const msgs = loadWorkspaceMessages(pin);
      const target = msgs.find((m) => m.id === messageId);
      if (!target) return;

      const parsed = isFinancialQuestion(trimmed)
        ? { containsTransaction: false, aiReply: '', transactions: [] }
        : await parseChatMessageWithAi(
            trimmed,
            target.sender,
            msgs.slice(-6),
            settings.geminiApiKey,
            settings.openRouterApiKey,
            undefined,
            target.timestamp
          );

      // Re-read storage after async parse so concurrent edits/deletes aren't clobbered
      const latestMsgs = loadWorkspaceMessages(pin);
      const latestTarget = latestMsgs.find((m) => m.id === messageId);
      if (!latestTarget) return;

      // Replace old linked transactions from this message
      const remainingTxs = loadWorkspaceTransactions(pin).filter(
        (t) =>
          t.sourceMessageCloudId !== latestTarget.cloudId &&
          t.chatMessageId !== latestTarget.id
      );

      let updatedMsg: ChatMessage = {
        ...latestTarget,
        messageText: trimmed,
        editedAt: Date.now(),
        isFinancial: false,
        detectedAmount: undefined,
        detectedCategory: undefined,
        detectedType: undefined,
        detectedCount: undefined,
        hasMixedTypes: undefined,
        detectedBy: undefined,
      };

      if (parsed.containsTransaction && parsed.transactions.length > 0) {
        const newTxs: FinancialTransaction[] = parsed.transactions
          .map((t) => {
            const txId = crypto.randomUUID();
            return {
              id: txId,
              cloudId: txId,
              type: t.type,
              category: t.category,
              amount: normalizeAmount(t.amount),
              description: t.description || trimmed,
              loggedBy: latestTarget.sender,
              authorUid: latestTarget.senderUid,
              timestamp: t.timestamp ?? latestTarget.timestamp,
              editedAt: Date.now(),
              chatMessageId: latestTarget.id,
              sourceMessageCloudId: latestTarget.cloudId,
            };
          })
          .filter((tx) => tx.amount > 0);

        const nextTxs = [...newTxs, ...remainingTxs];
        persistTransactions(pin, nextTxs);
        updatedMsg = {
          ...buildBadgePatchFromTransactions(updatedMsg, nextTxs),
          detectedBy: parsed.detectedBy ?? 'HEURISTIK',
        };
      } else {
        persistTransactions(pin, remainingTxs);
      }

      persistMessages(
        pin,
        loadWorkspaceMessages(pin).map((m) => (m.id === messageId ? updatedMsg : m))
      );
    },
    [
      session?.workspacePin,
      settings.geminiApiKey,
      settings.openRouterApiKey,
      persistMessages,
      persistTransactions,
    ]
  );

  const deleteChatMessage = useCallback(
    (messageId: string) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const currentMsgs = loadWorkspaceMessages(pin);
      const target = currentMsgs.find((m) => m.id === messageId);
      if (!target) return;

      const currentTxs = loadWorkspaceTransactions(pin);
      const linked = currentTxs.filter(
        (t) =>
          (t.sourceMessageCloudId && t.sourceMessageCloudId === target.cloudId) ||
          (t.chatMessageId && t.chatMessageId === target.id)
      );
      const linkedIds = new Set(linked.map((t) => t.id));

      persistMessages(
        pin,
        currentMsgs.filter((m) => m.id !== messageId)
      );
      if (linked.length > 0) {
        persistTransactions(
          pin,
          currentTxs.filter((t) => !linkedIds.has(t.id))
        );
      }

      showSnackbar('Pesan dihapus', {
        actionLabel: 'Urungkan',
        onAction: () => {
          const latestMsgs = loadWorkspaceMessages(pin);
          if (!latestMsgs.some((m) => m.id === target.id)) {
            persistMessages(pin, [...latestMsgs, target]);
          }
          if (linked.length > 0) {
            const latestTxs = loadWorkspaceTransactions(pin);
            const existingIds = new Set(latestTxs.map((t) => t.id));
            const toRestore = linked.filter((t) => !existingIds.has(t.id));
            if (toRestore.length > 0) {
              persistTransactions(pin, [...toRestore, ...latestTxs]);
            }
          }
        },
      });
    },
    [session?.workspacePin, persistMessages, persistTransactions, showSnackbar]
  );

  const retryChatMessage = useCallback(
    async (messageId: string) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const msgs = loadWorkspaceMessages(pin);
      const target = msgs.find((m) => m.id === messageId);
      if (!target) return;
      persistMessages(
        pin,
        msgs.map((m) => (m.id === messageId ? { ...m, deliveryStatus: 'SYNCED' } : m))
      );
      showSnackbar('Pesan dikirim ulang');
    },
    [session?.workspacePin, persistMessages, showSnackbar]
  );

  const navigateToTransactionForMessage = useCallback(
    (message: ChatMessage) => {
      const match = transactions.find(
        (t) =>
          (t.sourceMessageCloudId && t.sourceMessageCloudId === message.cloudId) ||
          (t.chatMessageId && t.chatMessageId === message.id)
      );
      if (!match) {
        showSnackbar('Transaksi untuk pesan ini tidak ditemukan.');
        return;
      }
      setHighlightedTransactionId(match.id);
      setActiveTab('rekap');
    },
    [transactions, showSnackbar]
  );

  const clearHighlightedTransaction = useCallback(() => {
    setHighlightedTransactionId(null);
  }, []);

  const markAllRead = useCallback(() => {
    if (!session?.workspacePin || !session.uid) return;
    const pin = session.workspacePin;
    const msgs = loadWorkspaceMessages(pin);
    let changed = false;
    const next = msgs.map((m) => {
      const readBy = m.readBy ?? [];
      if (!readBy.includes(session.uid)) {
        changed = true;
        return { ...m, readBy: [...readBy, session.uid] };
      }
      return m;
    });
    if (changed) persistMessages(pin, next);
  }, [session?.workspacePin, session?.uid, persistMessages]);

  const addManualTransaction = useCallback(
    (data: {
      type: TransactionType;
      category: string;
      amount: number;
      description: string;
      timestamp: number;
    }) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const normalized = normalizeAmount(data.amount);
      if (normalized <= 0) return;

      const txId = crypto.randomUUID();
      const tx: FinancialTransaction = {
        id: txId,
        cloudId: txId,
        type: data.type,
        category:
          data.category ||
          (data.type === TRANSACTION_TYPES.INCOME ? CATEGORIES.SALARY : CATEGORIES.MISC),
        amount: normalized,
        description: data.description.trim(),
        loggedBy: session.name || DEFAULTS.USER_NAME,
        authorUid: session.uid,
        timestamp: data.timestamp,
      };
      persistTransactions(pin, [tx, ...loadWorkspaceTransactions(pin)]);
      showSnackbar(`Tercatat: ${tx.category} · ${formatRupiah(tx.amount)}`, {
        tone: tx.type === TRANSACTION_TYPES.INCOME ? 'income' : 'expense',
        actionLabel: 'Urungkan',
        onAction: () => {
          persistTransactions(
            pin,
            loadWorkspaceTransactions(pin).filter((t) => t.id !== txId)
          );
        },
      });
    },
    [session, persistTransactions, showSnackbar]
  );

  const updateTransaction = useCallback(
    (
      id: string,
      data: {
        type: TransactionType;
        category: string;
        amount: number;
        description: string;
        timestamp: number;
      }
    ) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const normalized = normalizeAmount(data.amount);
      if (normalized <= 0) return;

      const current = loadWorkspaceTransactions(pin);
      const target = current.find((t) => t.id === id);
      if (!target) return;

      const next = current.map((t) =>
        t.id === id
          ? {
              ...t,
              type: data.type,
              category: data.category,
              amount: normalized,
              description: data.description.trim(),
              timestamp: data.timestamp,
              editedAt: Date.now(),
            }
          : t
      );
      persistTransactions(pin, next);

      const linkedMsgIds = new Set<string>();
      if (target.sourceMessageCloudId) linkedMsgIds.add(target.sourceMessageCloudId);
      if (target.chatMessageId) linkedMsgIds.add(target.chatMessageId);
      syncLinkedMessageBadges(pin, next, linkedMsgIds);
    },
    [session?.workspacePin, persistTransactions, syncLinkedMessageBadges]
  );

  const deleteTransaction = useCallback(
    (id: string) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      const current = loadWorkspaceTransactions(pin);
      const deletedTx = current.find((t) => t.id === id);
      if (!deletedTx) return;

      const next = current.filter((t) => t.id !== id);
      persistTransactions(pin, next);

      const linkedMsgIds = new Set<string>();
      if (deletedTx.sourceMessageCloudId) linkedMsgIds.add(deletedTx.sourceMessageCloudId);
      if (deletedTx.chatMessageId) linkedMsgIds.add(deletedTx.chatMessageId);
      syncLinkedMessageBadges(pin, next, linkedMsgIds);

      showSnackbar('Transaksi dihapus', {
        actionLabel: 'Urungkan',
        onAction: () => {
          const latest = loadWorkspaceTransactions(pin);
          const restored = latest.some((t) => t.id === deletedTx.id)
            ? latest
            : [deletedTx, ...latest];
          persistTransactions(pin, restored);
          syncLinkedMessageBadges(pin, restored, linkedMsgIds);
        },
      });
    },
    [session?.workspacePin, persistTransactions, showSnackbar, syncLinkedMessageBadges]
  );

  const openSheet = useCallback((sheet: NyaChatContextValue['activeSheet']) => {
    setActiveSheet(sheet);
  }, []);

  const closeSheet = useCallback(() => {
    setActiveSheet(null);
    setEditingTransaction(null);
  }, []);

  const openEditTransaction = useCallback((tx: FinancialTransaction) => {
    setEditingTransaction(tx);
    setActiveSheet('editTx');
  }, []);

  const runReport = useCallback(
    async (kind: 'audit' | 'monthly') => {
      setIsLoadingReport(true);
      setActiveSheet('aiReport');
      try {
        const sortedTxs = [...transactions].sort((a, b) => b.timestamp - a.timestamp);
        const income = sortedTxs
          .filter((t) => t.type === TRANSACTION_TYPES.INCOME)
          .reduce((s, t) => s + t.amount, 0);
        const expense = sortedTxs
          .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
          .reduce((s, t) => s + t.amount, 0);

        const text =
          kind === 'audit'
            ? await generateFinancialAuditReport(
                sortedTxs,
                income,
                expense,
                settings.geminiApiKey,
                settings.openRouterApiKey
              )
            : await generateMonthlyAnalysisReport(
                sortedTxs,
                settings.geminiApiKey,
                settings.openRouterApiKey
              );

        setAiReportState({ text, isError: false, kind });
      } catch {
        setAiReportState({
          text:
            kind === 'audit'
              ? 'Gagal memuat laporan audit. Periksa koneksi internet lalu coba lagi.'
              : 'Gagal memuat analisis bulanan. Periksa koneksi internet lalu coba lagi.',
          isError: true,
          kind,
        });
      } finally {
        setIsLoadingReport(false);
      }
    },
    [transactions, settings.geminiApiKey, settings.openRouterApiKey]
  );

  const openAuditReport = useCallback(() => runReport('audit'), [runReport]);
  const openMonthlyReport = useCallback(() => runReport('monthly'), [runReport]);
  const retryReport = useCallback(
    () => runReport(aiReportState?.kind ?? 'audit'),
    [runReport, aiReportState?.kind]
  );

  const updateSettings = useCallback(
    (updater: (prev: AppSettings) => AppSettings) => {
      setSettings((prev) => {
        const next = updater(prev);
        saveSettings(next);
        return next;
      });
      notifyBroadcast();
    },
    [notifyBroadcast]
  );

  const toggleDarkMode = useCallback(() => {
    updateSettings((s) => ({ ...s, isDarkMode: !s.isDarkMode }));
  }, [updateSettings]);

  const toggleChatNotifications = useCallback(() => {
    updateSettings((s) => ({ ...s, chatNotificationsEnabled: !s.chatNotificationsEnabled }));
  }, [updateSettings]);

  const saveGeminiKey = useCallback(
    (key: string) => {
      updateSettings((s) => ({ ...s, geminiApiKey: key.trim() }));
      showSnackbar('Kunci API tersimpan');
    },
    [updateSettings, showSnackbar]
  );

  const saveOpenRouterKey = useCallback(
    (key: string) => {
      updateSettings((s) => ({ ...s, openRouterApiKey: key.trim() }));
      showSnackbar('Kunci API tersimpan');
    },
    [updateSettings, showSnackbar]
  );

  const toggleBackupEncrypted = useCallback(() => {
    updateSettings((s) => ({
      ...s,
      backupEncrypted: !s.backupEncrypted,
      autoBackupRecoveryKey:
        !s.backupEncrypted && !s.autoBackupRecoveryKey
          ? generateRecoveryKey()
          : s.autoBackupRecoveryKey,
    }));
  }, [updateSettings]);

  const exportCsv = useCallback(() => {
    try {
      const csv = buildRecapCsv(transactions, messages);
      triggerFileDownload(
        `nyachat-rekap-${formatTimestampForFile()}.csv`,
        `\uFEFF${csv}`,
        'text/csv;charset=utf-8'
      );
      showSnackbar('File CSV rekapan berhasil dibuat.');
    } catch {
      showSnackbar('Gagal menyimpan file CSV. Coba lagi.', { tone: 'error' });
    }
  }, [transactions, messages, showSnackbar]);

  const downloadBackupFile = useCallback(
    async (passphrase?: string) => {
      const raw = buildBackupJson(transactions, messages, session?.workspacePin ?? null);
      const encrypted = Boolean(passphrase && passphrase.length >= 8);
      const payload = encrypted && passphrase ? await encryptToEnvelope(raw, passphrase) : raw;
      const filename = `nyachat-backup-${formatTimestampForFile()}.json`;
      triggerFileDownload(filename, payload, 'application/json;charset=utf-8');
      updateSettings((s) => ({
        ...s,
        lastBackupAt: Date.now(),
        lastBackupEncrypted: encrypted,
      }));
      showSnackbar(`Backup berhasil dibuat: ${filename}`);
    },
    [transactions, messages, session?.workspacePin, updateSettings, showSnackbar]
  );

  const confirmRestoreBackup = useCallback(
    (data: BackupData) => {
      if (!session?.workspacePin) return;
      const pin = session.workspacePin;
      persistTransactions(pin, data.transactions);
      persistMessages(pin, data.messages);
      setPendingCrossFamilyRestore(null);
      showSnackbar('Backup berhasil dipulihkan! Semua chat & transaksi sudah dikembalikan.');
    },
    [session?.workspacePin, persistTransactions, persistMessages, showSnackbar]
  );

  const restoreFromBackupText = useCallback(
    async (rawText: string, passphrase?: string) => {
      if (isEncryptedEnvelope(rawText) && !passphrase) {
        return 'need_passphrase' as const;
      }
      const parsed = await parseBackupJson(rawText, passphrase);
      if (!parsed) {
        return isEncryptedEnvelope(rawText)
          ? ('wrong_passphrase' as const)
          : ('invalid' as const);
      }
      if (
        parsed.familyId &&
        session?.workspacePin &&
        parsed.familyId !== session.workspacePin
      ) {
        setPendingCrossFamilyRestore(parsed);
        return 'cross_family' as const;
      }
      confirmRestoreBackup(parsed);
      return 'ok' as const;
    },
    [session?.workspacePin, confirmRestoreBackup]
  );

  const clearPendingCrossFamilyRestore = useCallback(() => {
    setPendingCrossFamilyRestore(null);
  }, []);

  const clearAllLocalData = useCallback(() => {
    if (!session?.workspacePin) return;
    const pin = session.workspacePin;
    persistMessages(pin, []);
    persistTransactions(pin, []);
    showSnackbar('Data berhasil dihapus');
  }, [session?.workspacePin, persistMessages, persistTransactions, showSnackbar]);

  const updateProfileName = useCallback(
    (name: string) => {
      const clean = name.trim();
      if (!clean || !session) return;
      const nextSession = { ...session, name: clean };
      saveSession(nextSession);
      setSession(nextSession);
      if (session.workspacePin) {
        const all = loadWorkspaces();
        const ws = all[session.workspacePin];
        if (ws) {
          const updated: Workspace = {
            ...ws,
            members: ws.members.map((m) =>
              m.uid === session.uid ? { ...m, name: clean } : m
            ),
          };
          all[session.workspacePin] = updated;
          saveWorkspaces(all);
          setWorkspace(updated);
          notifyBroadcast();
        }
      }
    },
    [session, notifyBroadcast]
  );

  const updateProfileAvatar = useCallback(
    (source: 'google' | 'custom' | 'default', customDataUrl?: string) => {
      if (!session) return;
      const nextSession: UserSession = {
        ...session,
        avatarSource: source,
        customAvatarUrl: source === 'custom' ? customDataUrl : session.customAvatarUrl,
      };
      saveSession(nextSession);
      setSession(nextSession);
      if (session.workspacePin) {
        const all = loadWorkspaces();
        const ws = all[session.workspacePin];
        if (ws) {
          const updated: Workspace = {
            ...ws,
            members: ws.members.map((m) =>
              m.uid === session.uid
                ? {
                    ...m,
                    avatarSource: source,
                    customAvatarUrl: nextSession.customAvatarUrl,
                  }
                : m
            ),
          };
          all[session.workspacePin] = updated;
          saveWorkspaces(all);
          setWorkspace(updated);
          notifyBroadcast();
        }
      }
    },
    [session, notifyBroadcast]
  );

  const logout = useCallback(
    (deleteLocalData: boolean) => {
      if (deleteLocalData && session?.workspacePin) {
        deleteWorkspaceIfEmpty(session.workspacePin, session.uid);
      }
      saveSession(null);
      setSession(null);
      setWorkspace(null);
      setMessages([]);
      setTransactions([]);
      setNewlyCreatedPin(null);
      setPendingJoinPin(null);
      setActiveSheet(null);
      notifyBroadcast();
    },
    [session?.workspacePin, session?.uid, notifyBroadcast]
  );

  const leaveWorkspace = useCallback(() => {
    if (!session?.workspacePin) return { ok: false, error: 'Tidak ada workspace aktif.' };
    const pin = session.workspacePin;
    const all = loadWorkspaces();
    const ws = all[pin];
    if (ws) {
      const me = ws.members.find((m) => m.uid === session.uid);
      if (me?.role === ROLES.OWNER) {
        const otherOwners = ws.members.filter(
          (m) => m.uid !== session.uid && m.role === ROLES.OWNER
        );
        if (otherOwners.length === 0 && ws.members.length > 1) {
          return {
            ok: false,
            error:
              'Kamu pemilik satu-satunya. Jadikan anggota lain pemilik (Kelola Anggota) sebelum keluar.',
          };
        }
      }
      ws.members = ws.members.filter((m) => m.uid !== session.uid);
      if (ws.members.length === 0) {
        delete all[pin];
        clearWorkspaceData(pin);
      } else {
        all[pin] = ws;
      }
      saveWorkspaces(all);
    }
    const nextSession: UserSession = { ...session, workspacePin: null, role: null };
    saveSession(nextSession);
    setSession(nextSession);
    setWorkspace(null);
    setMessages([]);
    setTransactions([]);
    setNewlyCreatedPin(null);
    setActiveSheet(null);
    notifyBroadcast();
    showSnackbar('Kamu keluar dari workspace.');
    return { ok: true };
  }, [session, notifyBroadcast, showSnackbar]);

  const renameWorkspace = useCallback(
    (newName: string) => {
      if (!workspace || !session?.workspacePin) return;
      const clean = newName.trim();
      if (!clean) return;
      const all = loadWorkspaces();
      const ws = all[workspace.pin];
      if (!ws) return;
      const actor = ws.members.find((m) => m.uid === session.uid);
      if (!actor || actor.role !== ROLES.OWNER) return;
      const updated = { ...ws, name: clean };
      all[workspace.pin] = updated;
      saveWorkspaces(all);
      setWorkspace(updated);
      notifyBroadcast();
      showSnackbar('Nama workspace diperbarui');
    },
    [workspace, session?.workspacePin, session?.uid, notifyBroadcast, showSnackbar]
  );

  const approveJoinRequest = useCallback(
    (uid: string) => {
      if (!workspace || !session?.uid) return { ok: false, error: 'Workspace tidak aktif' };
      const all = loadWorkspaces();
      const ws = all[workspace.pin];
      if (!ws) return { ok: false, error: 'Workspace tidak ditemukan' };
      const actor = ws.members.find((m) => m.uid === session.uid);
      if (!actor || actor.role !== ROLES.OWNER) {
        return { ok: false, error: 'Hanya pemilik yang dapat menyetujui permintaan.' };
      }
      const limit = getMemberLimit(ws.plan);
      if (ws.members.length >= limit) {
        return { ok: false, error: `Workspace sudah penuh (maksimal ${limit} anggota).` };
      }
      const req = ws.joinRequests.find((r) => r.uid === uid);
      if (!req) return { ok: false, error: 'Permintaan tidak ditemukan.' };
      const now = Date.now();
      const newMember = {
        uid: req.uid,
        name: req.name,
        email: req.email,
        label: req.name || DEFAULTS.LABEL,
        role: ROLES.MEMBER as WorkspaceRole,
        photoUrl: req.photoUrl,
        lastActiveAt: now,
        addedAt: now,
      };
      const updated: Workspace = {
        ...ws,
        members: [...ws.members, newMember],
        joinRequests: ws.joinRequests.filter((r) => r.uid !== uid),
      };
      all[workspace.pin] = updated;
      saveWorkspaces(all);
      setWorkspace(updated);
      notifyBroadcast();
      showSnackbar('Permintaan disetujui');
      return { ok: true };
    },
    [workspace, session?.uid, notifyBroadcast, showSnackbar]
  );

  const rejectJoinRequest = useCallback(
    (uid: string) => {
      if (!workspace || !session?.uid) return;
      const all = loadWorkspaces();
      const ws = all[workspace.pin];
      if (!ws) return;
      const actor = ws.members.find((m) => m.uid === session.uid);
      if (!actor || actor.role !== ROLES.OWNER) return;
      const updated: Workspace = {
        ...ws,
        joinRequests: ws.joinRequests.filter((r) => r.uid !== uid),
      };
      all[workspace.pin] = updated;
      saveWorkspaces(all);
      setWorkspace(updated);
      notifyBroadcast();
      showSnackbar('Permintaan ditolak');
    },
    [workspace, session?.uid, notifyBroadcast, showSnackbar]
  );

  const updateMemberLabel = useCallback(
    (uid: string, label: string) => {
      if (!workspace || !session?.uid) return;
      const clean = label.trim();
      if (!clean) return;
      const all = loadWorkspaces();
      const ws = all[workspace.pin];
      if (!ws) return;
      const actor = ws.members.find((m) => m.uid === session.uid);
      if (!actor || actor.role !== ROLES.OWNER) return;
      const updated: Workspace = {
        ...ws,
        members: ws.members.map((m) => (m.uid === uid ? { ...m, label: clean } : m)),
      };
      all[workspace.pin] = updated;
      saveWorkspaces(all);
      setWorkspace(updated);
      notifyBroadcast();
      showSnackbar('Label anggota diperbarui');
    },
    [workspace, session?.uid, notifyBroadcast, showSnackbar]
  );

  const changeMemberRole = useCallback(
    (uid: string, role: WorkspaceRole) => {
      if (!workspace || !session?.uid) return { ok: false, error: 'Tidak valid' };
      const updated = updateMemberRoleInWorkspace(workspace.pin, session.uid, uid, role);
      if (!updated) {
        return { ok: false, error: 'Aksi gagal. Coba lagi.' };
      }
      setWorkspace(updated);
      notifyBroadcast();
      showSnackbar('Peran anggota diperbarui');
      return { ok: true };
    },
    [workspace, session?.uid, notifyBroadcast, showSnackbar]
  );

  const removeMember = useCallback(
    (uid: string) => {
      if (!workspace || !session?.uid) return;
      if (uid === session.uid) return;
      const all = loadWorkspaces();
      const ws = all[workspace.pin];
      if (!ws) return;
      const actor = ws.members.find((m) => m.uid === session.uid);
      if (!actor || actor.role !== ROLES.OWNER) return;
      const updated: Workspace = {
        ...ws,
        members: ws.members.filter((m) => m.uid !== uid),
      };
      all[workspace.pin] = updated;
      saveWorkspaces(all);
      setWorkspace(updated);
      notifyBroadcast();
      showSnackbar('Anggota dikeluarkan');
    },
    [workspace, session?.uid, notifyBroadcast, showSnackbar]
  );

  const value = useMemo<NyaChatContextValue>(
    () => ({
      settings,
      session,
      workspace,
      messages,
      transactions,
      activeTab,
      setActiveTab,
      highlightedTransactionId,
      clearHighlightedTransaction,
      syncState,
      lastSyncedAt,
      isAiThinking,
      quickSuggestions,
      snackbar,
      dismissSnackbar,
      showSnackbar,
      signInProfile,
      createWorkspaceWithPin,
      newlyCreatedPin,
      acknowledgeCreatedPin,
      joinWorkspaceWithPin,
      cancelPendingJoin,
      pendingJoinPin,
      activeSheet,
      openSheet,
      closeSheet,
      editingTransaction,
      openEditTransaction,
      viewerImageUrl,
      setViewerImageUrl,
      aiReportState,
      isLoadingReport,
      openAuditReport,
      openMonthlyReport,
      retryReport,
      sendChatMessage,
      askAiInChat,
      editChatMessage,
      deleteChatMessage,
      retryChatMessage,
      navigateToTransactionForMessage,
      markAllRead,
      addManualTransaction,
      updateTransaction,
      deleteTransaction,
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
      updateProfileName,
      updateProfileAvatar,
      logout,
      leaveWorkspace,
      renameWorkspace,
      approveJoinRequest,
      rejectJoinRequest,
      updateMemberLabel,
      changeMemberRole,
      removeMember,
    }),
    [
      settings,
      session,
      workspace,
      messages,
      transactions,
      activeTab,
      highlightedTransactionId,
      clearHighlightedTransaction,
      syncState,
      lastSyncedAt,
      isAiThinking,
      quickSuggestions,
      snackbar,
      dismissSnackbar,
      showSnackbar,
      signInProfile,
      createWorkspaceWithPin,
      newlyCreatedPin,
      acknowledgeCreatedPin,
      joinWorkspaceWithPin,
      cancelPendingJoin,
      pendingJoinPin,
      activeSheet,
      openSheet,
      closeSheet,
      editingTransaction,
      openEditTransaction,
      viewerImageUrl,
      aiReportState,
      isLoadingReport,
      openAuditReport,
      openMonthlyReport,
      retryReport,
      sendChatMessage,
      askAiInChat,
      editChatMessage,
      deleteChatMessage,
      retryChatMessage,
      navigateToTransactionForMessage,
      markAllRead,
      addManualTransaction,
      updateTransaction,
      deleteTransaction,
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
      updateProfileName,
      updateProfileAvatar,
      logout,
      leaveWorkspace,
      renameWorkspace,
      approveJoinRequest,
      rejectJoinRequest,
      updateMemberLabel,
      changeMemberRole,
      removeMember,
    ]
  );

  return <NyaChatContext.Provider value={value}>{children}</NyaChatContext.Provider>;
}

export function useNyaChat(): NyaChatContextValue {
  const ctx = useContext(NyaChatContext);
  if (!ctx) throw new Error('useNyaChat must be used within NyaChatProvider');
  return ctx;
}
