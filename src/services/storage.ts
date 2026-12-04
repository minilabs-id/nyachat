import { DEFAULTS, LIMITS, PLANS, PRESENCE, ROLES } from '../constants/nyachat';
import type {
  AppSettings,
  ChatMessage,
  FinancialTransaction,
  UserSession,
  Workspace,
  WorkspaceMember,
  WorkspacePlan,
  WorkspaceRole,
} from '../types/models';

const KEYS = {
  SETTINGS: 'nyachat:settings',
  SESSION: 'nyachat:session',
  WORKSPACES: 'nyachat:workspaces',
  PIN_ATTEMPTS: 'nyachat:pin_attempts',
  MESSAGES_PREFIX: 'nyachat:messages:',
  TRANSACTIONS_PREFIX: 'nyachat:transactions:',
} as const;

export const DEFAULT_SETTINGS: AppSettings = {
  isDarkMode:
    typeof window !== 'undefined' &&
    localStorage.getItem('nyachat:is_dark_mode') === 'true',
  chatNotificationsEnabled: true,
  geminiApiKey: '',
  openRouterApiKey: '',
  backupEncrypted: false,
};

function readJson<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

function writeJson(key: string, value: unknown): void {
  localStorage.setItem(key, JSON.stringify(value));
}

export function loadSettings(): AppSettings {
  const saved = readJson<Partial<AppSettings>>(KEYS.SETTINGS, {});
  const darkFlag = localStorage.getItem('nyachat:is_dark_mode');
  return {
    ...DEFAULT_SETTINGS,
    ...saved,
    isDarkMode: darkFlag !== null ? darkFlag === 'true' : (saved.isDarkMode ?? false),
  };
}

export function saveSettings(settings: AppSettings): void {
  localStorage.setItem('nyachat:is_dark_mode', String(settings.isDarkMode));
  writeJson(KEYS.SETTINGS, settings);
}

export function loadSession(): UserSession | null {
  return readJson<UserSession | null>(KEYS.SESSION, null);
}

export function saveSession(session: UserSession | null): void {
  if (!session) {
    localStorage.removeItem(KEYS.SESSION);
  } else {
    writeJson(KEYS.SESSION, session);
  }
}

export function loadWorkspaces(): Record<string, Workspace> {
  return readJson<Record<string, Workspace>>(KEYS.WORKSPACES, {});
}

export function saveWorkspaces(workspaces: Record<string, Workspace>): void {
  writeJson(KEYS.WORKSPACES, workspaces);
}

export function loadWorkspaceMessages(pin: string): ChatMessage[] {
  const list = readJson<ChatMessage[]>(`${KEYS.MESSAGES_PREFIX}${pin}`, []);
  return [...list].sort((a, b) => a.timestamp - b.timestamp);
}

export function saveWorkspaceMessages(pin: string, messages: ChatMessage[]): void {
  const sorted = [...messages].sort((a, b) => a.timestamp - b.timestamp);
  writeJson(`${KEYS.MESSAGES_PREFIX}${pin}`, sorted);
}

export function loadWorkspaceTransactions(pin: string): FinancialTransaction[] {
  const list = readJson<FinancialTransaction[]>(`${KEYS.TRANSACTIONS_PREFIX}${pin}`, []);
  return [...list].sort((a, b) => b.timestamp - a.timestamp);
}

export function saveWorkspaceTransactions(
  pin: string,
  transactions: FinancialTransaction[]
): void {
  const sorted = [...transactions].sort((a, b) => b.timestamp - a.timestamp);
  writeJson(`${KEYS.TRANSACTIONS_PREFIX}${pin}`, sorted);
}

export function clearWorkspaceData(pin: string): void {
  localStorage.removeItem(`${KEYS.MESSAGES_PREFIX}${pin}`);
  localStorage.removeItem(`${KEYS.TRANSACTIONS_PREFIX}${pin}`);
}

export function deleteWorkspaceIfEmpty(pin: string, uid?: string): void {
  const workspaces = loadWorkspaces();
  const ws = workspaces[pin];
  if (!ws) return;
  if (uid) {
    ws.members = ws.members.filter((m) => m.uid !== uid);
  }
  if (ws.members.length === 0) {
    delete workspaces[pin];
  } else {
    workspaces[pin] = ws;
  }
  saveWorkspaces(workspaces);
  clearWorkspaceData(pin);
}

export function loadPinAttempts(): number[] {
  return readJson<number[]>(KEYS.PIN_ATTEMPTS, []);
}

export function savePinAttempts(attempts: number[]): void {
  writeJson(KEYS.PIN_ATTEMPTS, attempts);
}

export function createOwnerWorkspace(
  pin: string,
  user: UserSession
): { ok: true; workspace: Workspace } | { ok: false; reason: 'pin_owned' | 'owned_elsewhere' } {
  const workspaces = loadWorkspaces();
  const existing = workspaces[pin];
  if (existing && existing.ownerId !== user.uid) {
    return { ok: false, reason: 'pin_owned' };
  }
  const ownsAnother = Object.values(workspaces).some(
    (w) => w.pin !== pin && w.members.some((m) => m.uid === user.uid && m.role === ROLES.OWNER)
  );
  if (ownsAnother) {
    return { ok: false, reason: 'owned_elsewhere' };
  }

  const now = Date.now();
  const ownerMember: WorkspaceMember = {
    uid: user.uid,
    name: user.name,
    email: user.email,
    label: user.name || DEFAULTS.LABEL,
    role: ROLES.OWNER,
    photoUrl: user.photoUrl,
    customAvatarUrl: user.customAvatarUrl,
    avatarSource: user.avatarSource,
    lastActiveAt: now,
    addedAt: now,
  };

  const ws: Workspace = existing
    ? {
        ...existing,
        members: existing.members.some((m) => m.uid === user.uid)
          ? existing.members
          : [ownerMember, ...existing.members],
      }
    : {
        pin,
        name: DEFAULTS.FAMILY_NAME,
        plan: PLANS.FREE,
        ownerId: user.uid,
        createdAt: now,
        members: [ownerMember],
        joinRequests: [],
      };

  workspaces[pin] = ws;
  saveWorkspaces(workspaces);
  return { ok: true, workspace: ws };
}

export function getMemberLimit(plan: WorkspacePlan): number {
  return plan === PLANS.PRO ? LIMITS.PRO_MAX_MEMBERS : LIMITS.FREE_MAX_MEMBERS;
}

export function isMemberOnline(member: WorkspaceMember, now = Date.now()): boolean {
  return now - member.lastActiveAt <= PRESENCE.ONLINE_WINDOW_MS;
}

export function updateMemberPresence(pin: string, uid: string): Workspace | null {
  const workspaces = loadWorkspaces();
  const ws = workspaces[pin];
  if (!ws) return null;
  const now = Date.now();
  let changed = false;
  const updatedMembers = ws.members.map((m) => {
    if (m.uid === uid) {
      changed = true;
      return { ...m, lastActiveAt: now };
    }
    return m;
  });
  if (!changed) return ws;
  const updated = { ...ws, members: updatedMembers };
  workspaces[pin] = updated;
  saveWorkspaces(workspaces);
  return updated;
}

export function updateMemberRoleInWorkspace(
  pin: string,
  actorUid: string,
  targetUid: string,
  newRole: WorkspaceRole
): Workspace | null {
  const workspaces = loadWorkspaces();
  const ws = workspaces[pin];
  if (!ws) return null;
  const actor = ws.members.find((m) => m.uid === actorUid);
  if (!actor || actor.role !== ROLES.OWNER) return null;
  if (actorUid === targetUid && newRole === ROLES.MEMBER) return null; // cannot self-demote

  const updated: Workspace = {
    ...ws,
    members: ws.members.map((m) => (m.uid === targetUid ? { ...m, role: newRole } : m)),
  };
  workspaces[pin] = updated;
  saveWorkspaces(workspaces);
  return updated;
}
