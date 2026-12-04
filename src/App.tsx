import React from 'react';
import { NyaChatProvider, useNyaChat } from './context/NyaChatContext';
import { AddTransactionModal } from './components/AddTransactionModal';
import { AiReportModal } from './components/AiReportModal';
import { AppShell } from './components/AppShell';
import { ChatScreen } from './components/ChatScreen';
import { ImageViewerModal } from './components/ImageViewerModal';
import { ManageMembersModal } from './components/ManageMembersModal';
import { PinConnectScreen } from './components/PinConnectScreen';
import { ProfileAccountModal } from './components/ProfileAccountModal';
import { RekapScreen } from './components/RekapScreen';
import { SettingsModal } from './components/SettingsModal';

function NyaChatRouter() {
  const {
    session,
    workspace,
    newlyCreatedPin,
    activeTab,
    activeSheet,
    editingTransaction,
    viewerImageUrl,
    setViewerImageUrl,
  } = useNyaChat();

  if (!session?.workspacePin || !workspace || newlyCreatedPin) {
    return <PinConnectScreen />;
  }

  return (
    <>
      <AppShell>{activeTab === 'diskusi' ? <ChatScreen /> : <RekapScreen />}</AppShell>

      {activeSheet === 'members' && <ManageMembersModal />}
      {activeSheet === 'profile' && <ProfileAccountModal />}
      {(activeSheet === 'settings' ||
        activeSheet === 'pin' ||
        activeSheet === 'geminiKey' ||
        activeSheet === 'openRouterKey' ||
        activeSheet === 'clearData' ||
        activeSheet === 'logout' ||
        activeSheet === 'leaveWorkspace' ||
        activeSheet === 'privacyUpdate') && <SettingsModal />}

      {activeSheet === 'aiReport' && <AiReportModal />}

      {(activeSheet === 'addTx' || activeSheet === 'editTx') && (
        <AddTransactionModal key={editingTransaction?.id ?? 'new'} />
      )}

      {viewerImageUrl && (
        <ImageViewerModal imageUrl={viewerImageUrl} onClose={() => setViewerImageUrl(null)} />
      )}
    </>
  );
}

export default function App() {
  return (
    <NyaChatProvider>
      <NyaChatRouter />
    </NyaChatProvider>
  );
}
