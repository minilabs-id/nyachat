import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} from '@firebase/rules-unit-testing';
import {
  doc,
  getDoc,
  setDoc,
  updateDoc,
  deleteDoc,
  serverTimestamp,
  arrayUnion,
} from 'firebase/firestore';
import { ref, uploadBytes, getBytes, deleteObject } from 'firebase/storage';

const PROJECT_ID = 'demo-nyachat-rules';
const firestoreRules = fs.readFileSync(path.resolve('firestore.rules'), 'utf8');
const storageRules = fs.readFileSync(path.resolve('storage.rules'), 'utf8');

let testEnv;

function googleCtx(uid) {
  return testEnv.authenticatedContext(uid, {
    firebase: { sign_in_provider: 'google.com' },
  });
}

test.before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: { rules: firestoreRules },
    storage: { rules: storageRules },
  });
});

test.beforeEach(async () => {
  await testEnv.clearFirestore();
  await testEnv.clearStorage();
});

test.after(async () => {
  await testEnv.cleanup();
});

test('Spark families.create: PIN/UUID oleh pemilik sendiri tanpa claimToken, plan tetap free', async () => {
  const ownerCtx = googleCtx('owner1');
  const db = ownerCtx.firestore();

  // SPARK (r1.9): create keluarga langsung dari klien — tanpa pinClaims/claimToken.
  await assertSucceeds(
    setDoc(doc(db, 'families/12345678'), {
      ownerId: 'owner1',
      plan: 'free',
      name: 'Rumah',
      inviteCode: 'ABCD2345',
      inviteExpiresAt: Date.now() + 86400000,
    })
  );

  // UUID v4 juga diterima sebagai id workspace.
  await assertSucceeds(
    setDoc(doc(db, 'families/0b4e7c1a-2d3f-4a5b-8c6d-7e8f9a0b1c2d'), {
      ownerId: 'owner1',
      plan: 'free',
    })
  );

  // Plan berbayar tetap ditolak (server-authoritative).
  await assertFails(
    setDoc(doc(db, 'families/23456789'), {
      ownerId: 'owner1',
      plan: 'pro',
    })
  );

  // Mencatut ownerId orang lain ditolak.
  await assertFails(
    setDoc(doc(db, 'families/34567890'), {
      ownerId: 'other-uid',
      plan: 'free',
    })
  );

  // Id bukan 8 digit / UUID ditolak.
  await assertFails(
    setDoc(doc(db, 'families/abc'), { ownerId: 'owner1', plan: 'free' })
  );

  // Update nama + rotasi kode undangan oleh owner diperbolehkan. Owner harus
  // menjadi anggota dulu (member doc) — isOwner() membaca member/{auth.uid}.
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), 'families/12345678/members/owner1'), {
      uid: 'owner1',
      role: 'owner',
    });
  });
  await assertSucceeds(
    updateDoc(doc(db, 'families/12345678'), {
      name: 'Rumah Baru',
      inviteCode: 'ZZZZ9999',
    })
  );
  await assertFails(updateDoc(doc(db, 'families/12345678'), { plan: 'pro' }));
});

test('Spark joinRequests: pemohon non-anggota bisa meminta gabung tanpa pinAttempts', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await setDoc(doc(adminDb, 'families/12345678'), { ownerId: 'owner1', plan: 'free' });
    await setDoc(doc(adminDb, 'families/12345678/members/owner1'), { uid: 'owner1', role: 'owner' });
  });
  const joinerDb = googleCtx('joiner').firestore();
  await assertSucceeds(
    setDoc(doc(joinerDb, 'families/12345678/joinRequests/joiner'), {
      uid: 'joiner',
      name: 'Joiner',
      email: 'joiner@example.com',
      requestedAt: Date.now(),
    })
  );
  // Anggota lama tidak boleh minta gabung lagi.
  await assertFails(
    setDoc(doc(googleCtx('owner1').firestore(), 'families/12345678/joinRequests/owner1'), {
      uid: 'owner1',
      requestedAt: Date.now(),
    })
  );
  // Owner approve: menulis member doc orang lain (rules owner sudah mengizinkan).
  await assertSucceeds(
    setDoc(doc(googleCtx('owner1').firestore(), 'families/12345678/members/joiner'), {
      uid: 'joiner',
      role: 'member',
      name: 'Joiner',
    })
  );
});

test('members rules allow null avatarBytes self-update and block invalid role or owner self-demote', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await setDoc(doc(adminDb, 'families/12345678'), { ownerId: 'owner1', plan: 'free' });
    await setDoc(doc(adminDb, 'families/12345678/members/owner1'), {
      uid: 'owner1',
      role: 'owner',
      name: 'Owner',
    });
    await setDoc(doc(adminDb, 'families/12345678/members/mem1'), {
      uid: 'mem1',
      role: 'member',
      name: 'Member',
    });
  });

  const memDb = googleCtx('mem1').firestore();
  await assertSucceeds(
    updateDoc(doc(memDb, 'families/12345678/members/mem1'), {
      avatarBytes: null,
      lastActiveAt: serverTimestamp(),
    })
  );

  const ownerDb = googleCtx('owner1').firestore();
  await assertFails(
    updateDoc(doc(ownerDb, 'families/12345678/members/mem1'), {
      role: 'superadmin',
    })
  );
  await assertFails(
    updateDoc(doc(ownerDb, 'families/12345678/members/owner1'), {
      role: 'member',
    })
  );
});

test('transactions are shared-ledger: members can edit/delete, authorUid immutable, outsider denied', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await setDoc(doc(adminDb, 'families/12345678'), { ownerId: 'owner1', plan: 'free' });
    await setDoc(doc(adminDb, 'families/12345678/members/owner1'), { uid: 'owner1', role: 'owner' });
    await setDoc(doc(adminDb, 'families/12345678/members/mem1'), { uid: 'mem1', role: 'member' });
    await setDoc(doc(adminDb, 'families/12345678/members/mem2'), { uid: 'mem2', role: 'member' });
    await setDoc(doc(adminDb, 'families/12345678/transactions/tx1'), {
      cloudId: 'tx1',
      authorUid: 'mem1',
      timestamp: Date.now(),
      msgVersion: 1,
      enc: 'ciphertext',
    });
    await setDoc(doc(adminDb, 'families/12345678/transactions/tx2'), {
      cloudId: 'tx2',
      authorUid: 'mem1',
      timestamp: Date.now(),
      msgVersion: 1,
      enc: 'ciphertext',
    });
    await setDoc(doc(adminDb, 'families/12345678/transactions/tx3'), {
      cloudId: 'tx3',
      authorUid: 'mem1',
      timestamp: Date.now(),
      msgVersion: 1,
      enc: 'ciphertext',
    });
  });

  const mem2Db = googleCtx('mem2').firestore();
  // r1.9: anggota lain boleh mengoreksi transaksi (buku kas kolektif), authorUid tetap.
  await assertSucceeds(updateDoc(doc(mem2Db, 'families/12345678/transactions/tx1'), {
    enc: 'ciphertext-revised',
  }));
  await assertFails(updateDoc(doc(mem2Db, 'families/12345678/transactions/tx2'), {
    authorUid: 'mem2',
  }));
  await assertFails(deleteDoc(doc(googleCtx('outsider').firestore(), 'families/12345678/transactions/tx1')));
  await assertSucceeds(deleteDoc(doc(mem2Db, 'families/12345678/transactions/tx1')));
  await assertSucceeds(deleteDoc(doc(googleCtx('owner1').firestore(), 'families/12345678/transactions/tx2')));
  await assertSucceeds(deleteDoc(doc(mem2Db, 'families/12345678/transactions/tx3')));
});

test('receipts require updatedAt == serverTimestamp when updated and grow-only arrays', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await setDoc(doc(adminDb, 'families/12345678/members/u1'), { uid: 'u1', role: 'owner' });
    await setDoc(doc(adminDb, 'families/12345678/members/u2'), { uid: 'u2', role: 'member' });
    await setDoc(doc(adminDb, 'families/12345678/receipts/m1'), {
      deliveredBy: ['u1'],
      readBy: [],
      senderUid: 'u1',
      updatedAt: new Date(Date.now() - 10_000),
    });
  });

  const u2Db = googleCtx('u2').firestore();
  await assertFails(
    updateDoc(doc(u2Db, 'families/12345678/receipts/m1'), {
      deliveredBy: ['u2'],
      updatedAt: serverTimestamp(),
    })
  );
  await assertFails(
    updateDoc(doc(u2Db, 'families/12345678/receipts/m1'), {
      deliveredBy: arrayUnion('u2'),
      updatedAt: new Date(Date.now() + 60_000),
    })
  );
  await assertSucceeds(
    updateDoc(doc(u2Db, 'families/12345678/receipts/m1'), {
      deliveredBy: arrayUnion('u2'),
      readBy: arrayUnion('u2'),
      updatedAt: serverTimestamp(),
    })
  );
});

test('invites collection blocks direct client reads/writes; Fase 2 multi-device & deliveries enforce uid+deviceId', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await setDoc(doc(adminDb, 'invites/ABCD2345'), { workspaceId: 'ws-uuid-1' });
    await setDoc(doc(adminDb, 'families/ws-uuid-1/members/u1'), { uid: 'u1', role: 'owner' });
    await setDoc(doc(adminDb, 'families/ws-uuid-1/messages/m1'), {
      cloudId: 'm1',
      sender: 'u1',
      timestamp: Date.now(),
      msgVersion: 1,
      enc: 'cipher',
    });
  });

  const u1Db = googleCtx('u1').firestore();
  await assertFails(getDoc(doc(u1Db, 'invites/ABCD2345')));
  await assertFails(setDoc(doc(u1Db, 'invites/HACK1234'), { workspaceId: 'ws-uuid-1' }));

  await assertSucceeds(
    setDoc(doc(u1Db, 'families/ws-uuid-1/devices/u1_device0001'), {
      uid: 'u1',
      deviceId: 'device0001',
      e2eePubKey: 'pub-base64',
      e2eeKeyVersion: 1,
      lastActiveAt: serverTimestamp(),
    })
  );
  await assertFails(
    setDoc(doc(u1Db, 'families/ws-uuid-1/devices/u2_device0001'), {
      uid: 'u2',
      deviceId: 'device0001',
      e2eePubKey: 'spoof',
      e2eeKeyVersion: 1,
      lastActiveAt: serverTimestamp(),
    })
  );

  await assertSucceeds(
    setDoc(doc(u1Db, 'families/ws-uuid-1/messages/m1/deliveries/u1_device0001'), {
      uid: 'u1',
      deviceId: 'device0001',
      deliveredAt: serverTimestamp(),
    })
  );
  await assertFails(
    setDoc(doc(u1Db, 'families/ws-uuid-1/messages/m1/deliveries/u2_device0001'), {
      uid: 'u2',
      deviceId: 'device0001',
      deliveredAt: serverTimestamp(),
    })
  );

  // FASE 2.2: recovery kit hanya bisa dibaca/ditulis pemilik akun anggota.
  await assertSucceeds(
    setDoc(doc(u1Db, 'families/ws-uuid-1/recovery/u1'), {
      blob: 'encrypted-recovery-kit',
      updatedAt: Date.now(),
      keyVersion: 1,
    })
  );
  await assertFails(
    setDoc(doc(googleCtx('u2').firestore(), 'families/ws-uuid-1/recovery/u1'), {
      blob: 'hijack',
      updatedAt: Date.now(),
      keyVersion: 1,
    })
  );
  await assertFails(
    getDoc(doc(googleCtx('outsider').firestore(), 'families/ws-uuid-1/recovery/u1'))
  );
});

test('Fase 3 budgets and recurringRules enforce membership and schema validation', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await setDoc(doc(adminDb, 'families/12345678/members/u1'), { uid: 'u1', role: 'owner' });
    await setDoc(doc(adminDb, 'families/12345678/members/u2'), { uid: 'u2', role: 'member' });
  });

  const u1Db = googleCtx('u1').firestore();
  const outsiderDb = googleCtx('outsider').firestore();

  await assertSucceeds(
    setDoc(doc(u1Db, 'families/12345678/budgets/makan'), {
      category: 'Makan',
      monthlyLimitAmount: 1500000,
      alertThresholdPercent: 80,
      updatedAt: Date.now(),
      authorUid: 'u1',
    })
  );
  await assertFails(
    setDoc(doc(u1Db, 'families/12345678/budgets/makan'), {
      category: 'Makan',
      monthlyLimitAmount: -100,
      updatedAt: Date.now(),
    })
  );
  await assertFails(getDoc(doc(outsiderDb, 'families/12345678/budgets/makan')));

  await assertSucceeds(
    setDoc(doc(u1Db, 'families/12345678/recurringRules/rule1'), {
      id: 'rule1',
      title: 'Listrik PLN',
      amount: 350000,
      type: 'PENGELUARAN',
      category: 'Tagihan',
      cadence: 'MONTHLY',
      dayOfCycle: 5,
      nextRunAt: Date.now() + 86400000,
      autoPost: false,
      isActive: true,
      updatedAt: Date.now(),
      authorUid: 'u1',
    })
  );
  // r1.9: aturan berulang dikelola kolektif — anggota boleh edit/hapus, authorUid tetap.
  const u2Db = googleCtx('u2').firestore();
  await assertSucceeds(updateDoc(doc(u2Db, 'families/12345678/recurringRules/rule1'), {
    title: 'Listrik PLN 2',
    updatedAt: Date.now(),
  }));
  await assertFails(updateDoc(doc(u2Db, 'families/12345678/recurringRules/rule1'), {
    authorUid: 'u2',
    updatedAt: Date.now(),
  }));
  await assertFails(deleteDoc(doc(outsiderDb, 'families/12345678/recurringRules/rule1')));
  await assertSucceeds(deleteDoc(doc(u2Db, 'families/12345678/recurringRules/rule1')));
});

test('storage.rules denies reading .jpg after backing message document is deleted', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await setDoc(doc(adminDb, 'families/12345678/members/u1'), { uid: 'u1', role: 'owner' });
    await setDoc(doc(adminDb, 'families/12345678/messages/msg_photo'), {
      cloudId: 'msg_photo',
      sender: 'u1',
      timestamp: Date.now(),
      msgVersion: 1,
      enc: 'cipher',
    });
  });

  const u1Storage = googleCtx('u1').storage();
  const fileRef = ref(u1Storage, 'families/12345678/messages/msg_photo.jpg');
  const bytes = new Uint8Array([1, 2, 3, 4]);

  await assertSucceeds(
    uploadBytes(fileRef, bytes, {
      contentType: 'application/octet-stream',
      customMetadata: { uploaderUid: 'u1' },
    })
  );
  await assertSucceeds(getBytes(fileRef));

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await deleteDoc(doc(ctx.firestore(), 'families/12345678/messages/msg_photo'));
  });

  await assertFails(getBytes(fileRef));
  await assertSucceeds(deleteObject(fileRef));
});
