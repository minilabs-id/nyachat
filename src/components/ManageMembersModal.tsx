import React, { useState } from 'react';
import {
  Check,
  Crown,
  Edit3,
  MoreVertical,
  Shield,
  Sparkles,
  Tag,
  Trash2,
  UserPlus,
  Users,
  X,
} from 'lucide-react';
import { PLANS, ROLES } from '../constants/nyachat';
import { useNyaChat } from '../context/NyaChatContext';
import { getMemberLimit, isMemberOnline } from '../services/storage';
import type { JoinRequest, WorkspaceMember } from '../types/models';
import { Avatar } from './Avatar';

export function ManageMembersModal() {
  const {
    workspace,
    session,
    closeSheet,
    renameWorkspace,
    approveJoinRequest,
    rejectJoinRequest,
    updateMemberLabel,
    changeMemberRole,
    removeMember,
    showSnackbar,
  } = useNyaChat();

  const [showRename, setShowRename] = useState(false);
  const [nameDraft, setNameDraft] = useState(workspace?.name ?? '');
  const [showUpgradeInfo, setShowUpgradeInfo] = useState(false);

  const [menuUid, setMenuUid] = useState<string | null>(null);
  const [labelTarget, setLabelTarget] = useState<WorkspaceMember | null>(null);
  const [labelDraft, setLabelDraft] = useState('');
  const [roleTarget, setRoleTarget] = useState<WorkspaceMember | null>(null);
  const [removeTarget, setRemoveTarget] = useState<WorkspaceMember | null>(null);
  const [rejectTarget, setRejectTarget] = useState<JoinRequest | null>(null);

  if (!workspace || !session) return null;

  const isOwner = workspace.members.some(
    (m) => m.uid === session.uid && m.role === ROLES.OWNER
  );
  const memberLimit = getMemberLimit(workspace.plan);
  const isPro = workspace.plan === PLANS.PRO;

  const handleRenameSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!nameDraft.trim()) return;
    renameWorkspace(nameDraft.trim());
    setShowRename(false);
  };

  const handleApprove = (uid: string) => {
    const res = approveJoinRequest(uid);
    if (!res.ok && res.error) {
      showSnackbar(res.error, { tone: 'error' });
    }
  };

  const handleRoleConfirm = () => {
    if (!roleTarget) return;
    const nextRole = roleTarget.role === ROLES.OWNER ? ROLES.MEMBER : ROLES.OWNER;
    const res = changeMemberRole(roleTarget.uid, nextRole);
    if (!res.ok && res.error) {
      showSnackbar(res.error, { tone: 'error' });
    }
    setRoleTarget(null);
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Kelola Anggota"
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/50 sm:items-center sm:p-4"
      onClick={closeSheet}
    >
      <div
        className="flex max-h-[90vh] w-full max-w-lg flex-col overflow-hidden rounded-t-3xl bg-surface shadow-2xl sm:rounded-3xl"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Header */}
        <div className="flex items-center justify-between border-b border-outline-variant px-5 py-4">
          <div className="flex items-center gap-2.5">
            <Users className="h-5 w-5 text-primary" />
            <h2 className="text-lg font-bold text-on-surface">Kelola Anggota</h2>
          </div>
          <button
            type="button"
            onClick={closeSheet}
            aria-label="Tutup"
            className="rounded-full p-1.5 text-on-surface-variant hover:bg-surface-variant"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Content */}
        <div className="flex-1 space-y-5 overflow-y-auto px-5 py-4">
          {/* Workspace name card */}
          <div className="flex items-center justify-between rounded-2xl border border-outline-variant bg-bg px-4 py-3">
            <div className="min-w-0">
              <span className="text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant">
                Nama Workspace
              </span>
              <p className="truncate text-base font-bold text-on-surface">{workspace.name}</p>
            </div>
            {isOwner && (
              <button
                type="button"
                onClick={() => {
                  setNameDraft(workspace.name);
                  setShowRename(true);
                }}
                className="flex items-center gap-1.5 rounded-xl bg-primary-container px-3 py-1.5 text-xs font-semibold text-on-primary-container"
              >
                <Edit3 className="h-3.5 w-3.5" />
                <span>Ubah Nama</span>
              </button>
            )}
          </div>

          {/* Plan card */}
          <div className="flex items-center justify-between rounded-2xl border border-outline-variant bg-bg px-4 py-3">
            <div>
              <div className="flex items-center gap-2">
                <Crown className={`h-4 w-4 ${isPro ? 'text-primary' : 'text-on-surface-variant'}`} />
                <span className="text-sm font-bold text-on-surface">
                  Paket: {isPro ? 'Pro' : 'Gratis'}
                </span>
              </div>
              <p className="mt-0.5 text-xs text-on-surface-variant tabular-nums">
                {workspace.members.length}/{memberLimit} anggota
              </p>
            </div>
            {!isPro && (
              <button
                type="button"
                onClick={() => setShowUpgradeInfo(true)}
                className="flex items-center gap-1.5 rounded-xl bg-ai-bg px-3 py-1.5 text-xs font-semibold text-ai-text hover:opacity-90"
              >
                <Sparkles className="h-3.5 w-3.5" />
                <span>Upgrade ke Pro</span>
              </button>
            )}
          </div>

          {/* Join Requests (Owner only) */}
          {isOwner && workspace.joinRequests.length > 0 && (
            <section>
              <div className="mb-2.5 flex items-center gap-2">
                <UserPlus className="h-4 w-4 text-primary" />
                <h3 className="text-sm font-bold text-on-surface">
                  Permintaan Bergabung ({workspace.joinRequests.length})
                </h3>
              </div>
              <div className="space-y-2">
                {workspace.joinRequests.map((req) => (
                  <div
                    key={req.uid}
                    className="flex items-center justify-between gap-3 rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5"
                  >
                    <div className="flex min-w-0 items-center gap-3">
                      <Avatar name={req.name} photoUrl={req.photoUrl} size={36} />
                      <div className="min-w-0">
                        <p className="truncate text-sm font-semibold text-on-surface">{req.name}</p>
                        <p className="truncate text-xs text-on-surface-variant">{req.email}</p>
                      </div>
                    </div>
                    <div className="flex shrink-0 items-center gap-1.5">
                      <button
                        type="button"
                        onClick={() => setRejectTarget(req)}
                        className="rounded-xl border border-outline-variant px-2.5 py-1.5 text-xs font-semibold text-error hover:bg-error-container"
                      >
                        Tolak
                      </button>
                      <button
                        type="button"
                        onClick={() => handleApprove(req.uid)}
                        className="flex items-center gap-1 rounded-xl bg-primary px-2.5 py-1.5 text-xs font-semibold text-white"
                      >
                        <Check className="h-3.5 w-3.5" />
                        <span>Setujui</span>
                      </button>
                    </div>
                  </div>
                ))}
              </div>
            </section>
          )}

          {/* Member list */}
          <section>
            <h3 className="mb-2.5 text-sm font-bold text-on-surface">Anggota Workspace</h3>
            <div className="space-y-2">
              {workspace.members.map((member) => {
                const isSelf = member.uid === session.uid;
                const online = isMemberOnline(member);
                const roleLabel = member.role === ROLES.OWNER ? 'Pemilik' : 'Anggota';

                return (
                  <div
                    key={member.uid}
                    className="relative flex items-center justify-between gap-3 rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5"
                  >
                    <div className="flex min-w-0 items-center gap-3">
                      <div className="relative">
                        <Avatar
                          name={member.name}
                          photoUrl={member.photoUrl}
                          customAvatarUrl={member.customAvatarUrl}
                          avatarSource={member.avatarSource}
                          size={40}
                        />
                        {online && (
                          <span
                            title="Online"
                            className="absolute bottom-0 right-0 h-3 w-3 rounded-full border-2 border-bg bg-income"
                          />
                        )}
                      </div>
                      <div className="min-w-0">
                        <div className="flex items-center gap-1.5">
                          <p className="truncate text-sm font-bold text-on-surface">
                            {member.name} {isSelf ? '(kamu)' : ''}
                          </p>
                          <span
                            className={`rounded-md px-1.5 py-0.5 text-[10px] font-bold ${
                              member.role === ROLES.OWNER
                                ? 'bg-primary-container text-on-primary-container'
                                : 'bg-surface-variant text-on-surface-variant'
                            }`}
                          >
                            {roleLabel}
                          </span>
                        </div>
                        <p className="truncate text-xs text-on-surface-variant">
                          {member.label && member.label !== member.name
                            ? `${member.label} · `
                            : ''}
                          {online ? 'Aktif sekarang' : member.email}
                        </p>
                      </div>
                    </div>

                    {isOwner && (
                      <div className="relative">
                        <button
                          type="button"
                          aria-label={`Opsi untuk ${member.name}`}
                          onClick={() => setMenuUid(menuUid === member.uid ? null : member.uid)}
                          className="rounded-full p-1.5 text-on-surface-variant hover:bg-surface-variant"
                        >
                          <MoreVertical className="h-4 w-4" />
                        </button>

                        {menuUid === member.uid && (
                          <div className="absolute right-0 top-9 z-20 w-48 overflow-hidden rounded-2xl border border-outline-variant bg-surface py-1 shadow-xl">
                            <button
                              type="button"
                              onClick={() => {
                                setLabelTarget(member);
                                setLabelDraft(member.label || member.name);
                                setMenuUid(null);
                              }}
                              className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium text-on-surface hover:bg-surface-variant"
                            >
                              <Tag className="h-3.5 w-3.5 text-on-surface-variant" />
                              <span>Ubah Label</span>
                            </button>

                            {!(isSelf && member.role === ROLES.OWNER) && (
                              <button
                                type="button"
                                onClick={() => {
                                  setRoleTarget(member);
                                  setMenuUid(null);
                                }}
                                className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium text-on-surface hover:bg-surface-variant"
                              >
                                <Shield className="h-3.5 w-3.5 text-primary" />
                                <span>
                                  {member.role === ROLES.OWNER
                                    ? 'Jadikan Anggota'
                                    : 'Jadikan Pemilik'}
                                </span>
                              </button>
                            )}

                            {!isSelf && (
                              <button
                                type="button"
                                onClick={() => {
                                  setRemoveTarget(member);
                                  setMenuUid(null);
                                }}
                                className="flex w-full items-center gap-2.5 px-3.5 py-2 text-left text-xs font-medium text-error hover:bg-error-container/60"
                              >
                                <Trash2 className="h-3.5 w-3.5" />
                                <span>Hapus</span>
                              </button>
                            )}
                          </div>
                        )}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          </section>
        </div>
      </div>

      {/* Rename Workspace Dialog */}
      {showRename && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setShowRename(false)}
        >
          <form
            onSubmit={handleRenameSubmit}
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Ubah Nama Workspace</h3>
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
                onClick={() => setShowRename(false)}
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

      {/* Edit Member Label Dialog */}
      {labelTarget && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setLabelTarget(null)}
        >
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (!labelDraft.trim()) return;
              updateMemberLabel(labelTarget.uid, labelDraft.trim());
              setLabelTarget(null);
            }}
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">
              Ubah Label untuk {labelTarget.name}
            </h3>
            <input
              type="text"
              autoFocus
              maxLength={30}
              value={labelDraft}
              onChange={(e) => setLabelDraft(e.target.value)}
              placeholder="Misal: Suami, Istri, Anak"
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setLabelTarget(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="submit"
                disabled={!labelDraft.trim()}
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white disabled:opacity-40"
              >
                Simpan
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Role Change Confirm Dialog */}
      {roleTarget && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setRoleTarget(null)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">
              {roleTarget.role === ROLES.OWNER ? 'Jadikan Anggota?' : 'Jadikan Pemilik?'}
            </h3>
            <p className="text-sm text-on-surface-variant">
              {roleTarget.role === ROLES.OWNER
                ? `${roleTarget.name} tidak lagi memiliki akses pemilik untuk menyetujui atau menghapus anggota.`
                : `${roleTarget.name} akan mendapat hak penuh sebagai pemilik workspace ini.`}
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRoleTarget(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="button"
                onClick={handleRoleConfirm}
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white"
              >
                Konfirmasi
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Remove Member Confirm Dialog */}
      {removeTarget && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setRemoveTarget(null)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Keluarkan Anggota?</h3>
            <p className="text-sm text-on-surface-variant">
              {removeTarget.name} akan dikeluarkan dari workspace {workspace.name}.
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRemoveTarget(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="button"
                onClick={() => {
                  removeMember(removeTarget.uid);
                  setRemoveTarget(null);
                }}
                className="rounded-xl bg-error px-4 py-2 text-sm font-semibold text-white"
              >
                Keluarkan
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Reject Request Confirm Dialog */}
      {rejectTarget && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setRejectTarget(null)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Tolak Permintaan?</h3>
            <p className="text-sm text-on-surface-variant">
              Permintaan bergabung dari {rejectTarget.name} akan ditolak.
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRejectTarget(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant"
              >
                Batal
              </button>
              <button
                type="button"
                onClick={() => {
                  rejectJoinRequest(rejectTarget.uid);
                  setRejectTarget(null);
                }}
                className="rounded-xl bg-error px-4 py-2 text-sm font-semibold text-white"
              >
                Tolak
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Upgrade to Pro Info Dialog */}
      {showUpgradeInfo && (
        <div
          className="fixed inset-0 z-60 flex items-center justify-center bg-black/50 p-4"
          onClick={() => setShowUpgradeInfo(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="w-full max-w-sm rounded-3xl bg-surface p-5 shadow-2xl space-y-4"
          >
            <div className="flex items-center gap-2.5 text-primary">
              <Crown className="h-5 w-5" />
              <h3 className="text-base font-bold text-on-surface">Upgrade ke NyaChat Pro</h3>
            </div>
            <p className="text-sm text-on-surface-variant">
              Paket Gratis mendukung hingga 2 anggota. Paket Pro membuka kapasitas hingga 6
              anggota dalam satu workspace keuangan bersama. Pembelian Google Play belum tersedia di
              versi web — hubungi pengelola melalui repositori resmi untuk aktivasi paket Pro.
            </p>
            <div className="flex justify-end">
              <button
                type="button"
                onClick={() => setShowUpgradeInfo(false)}
                className="rounded-xl bg-primary px-4 py-2 text-sm font-semibold text-white"
              >
                Mengerti
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
