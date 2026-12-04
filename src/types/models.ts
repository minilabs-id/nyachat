export type TransactionType = 'PEMASUKAN' | 'PENGELUARAN';
export type WorkspaceRole = 'owner' | 'member';
export type WorkspacePlan = 'free' | 'pro';
export type DetectedBy = 'AI' | 'HEURISTIK';
export type DeliveryStatus = 'PENDING' | 'RETRYING' | 'FAILED' | 'SYNCED';
export type SyncState = 'SYNCED' | 'SYNCING' | 'OFFLINE' | 'ERROR';
export type TabId = 'diskusi' | 'rekap';

export interface ChatMessage {
  id: string;
  cloudId: string;
  sender: string;
  senderUid?: string;
  messageText: string;
  timestamp: number;
  isFinancial: boolean;
  detectedAmount?: number;
  detectedCategory?: string;
  detectedType?: TransactionType;
  detectedCount?: number;
  hasMixedTypes?: boolean;
  detectedBy?: DetectedBy;
  imageDataUrl?: string;
  fileDataUrl?: string;
  fileName?: string;
  replyToSender?: string;
  replyToText?: string;
  editedAt?: number;
  sourceMessageCloudId?: string;
  deliveryStatus?: DeliveryStatus;
  deliveredBy?: string[];
  readBy?: string[];
}

export interface FinancialTransaction {
  id: string;
  cloudId: string;
  type: TransactionType;
  category: string;
  amount: number;
  description: string;
  loggedBy: string;
  authorUid?: string;
  timestamp: number;
  editedAt?: number;
  chatMessageId?: string;
  sourceMessageCloudId?: string;
}

export interface WorkspaceMember {
  uid: string;
  name: string;
  email: string;
  label: string;
  role: WorkspaceRole;
  photoUrl?: string;
  customAvatarUrl?: string;
  avatarSource?: 'google' | 'custom' | 'default';
  lastActiveAt: number;
  addedAt: number;
}

export interface JoinRequest {
  uid: string;
  name: string;
  email: string;
  photoUrl?: string;
  requestedAt: number;
}

export interface Workspace {
  pin: string;
  name: string;
  plan: WorkspacePlan;
  ownerId: string;
  createdAt: number;
  members: WorkspaceMember[];
  joinRequests: JoinRequest[];
}

export interface UserSession {
  uid: string;
  name: string;
  email: string;
  photoUrl?: string;
  customAvatarUrl?: string;
  avatarSource?: 'google' | 'custom' | 'default';
  workspacePin: string | null;
  role: WorkspaceRole | null;
}

export interface AiTransaction {
  type: TransactionType;
  category: string;
  amount: number;
  description: string;
  timestamp?: number | null;
}

export interface AiChatParseResult {
  containsTransaction: boolean;
  type?: TransactionType;
  category?: string;
  amount?: number;
  description?: string;
  aiReply: string;
  detectedBy?: DetectedBy;
  transactions: AiTransaction[];
}

export interface BackupData {
  messages: ChatMessage[];
  transactions: FinancialTransaction[];
  familyId?: string | null;
  formatVersion: number;
}

export interface AppSettings {
  isDarkMode: boolean;
  chatNotificationsEnabled: boolean;
  geminiApiKey: string;
  openRouterApiKey: string;
  backupEncrypted: boolean;
  lastBackupAt?: number;
  lastBackupEncrypted?: boolean;
  autoBackupRecoveryKey?: string;
}

export interface SnackbarState {
  id: number;
  message: string;
  tone?: 'default' | 'income' | 'expense' | 'error';
  actionLabel?: string;
  onAction?: () => void;
}
