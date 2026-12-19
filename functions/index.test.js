const test = require('node:test');
const assert = require('node:assert/strict');
const Module = require('node:module');

class MockHttpsError extends Error {
  constructor(code, message) {
    super(message);
    this.code = code;
  }
}

class MockTimestamp {
  constructor(ms) {
    this._ms = ms;
  }
  toMillis() {
    return this._ms;
  }
  static fromDate(d) {
    return new MockTimestamp(d.getTime());
  }
}

function createInMemoryFirestore() {
  const store = new Map();
  let batchCommits = [];
  let fcmResponses = [];
  let deletedFcmUpdates = [];
  let deletedStoragePaths = [];
  let deletedStoragePrefixes = [];
  let recursiveDeletedPaths = [];

  function cloneVal(v) {
    if (v && typeof v === 'object' && v.__serverTimestamp) {
      return new MockTimestamp(Date.now());
    }
    if (v instanceof MockTimestamp) return new MockTimestamp(v._ms);
    if (Array.isArray(v)) return v.map(cloneVal);
    if (v && typeof v === 'object') {
      const out = {};
      for (const [k, val] of Object.entries(v)) {
        if (val && typeof val === 'object' && val.__deleteField) continue;
        out[k] = cloneVal(val);
      }
      return out;
    }
    return v;
  }

  function applyMerge(existing, incoming) {
    const out = existing ? { ...existing } : {};
    for (const [k, val] of Object.entries(incoming || {})) {
      if (val && typeof val === 'object' && val.__deleteField) {
        delete out[k];
      } else {
        out[k] = cloneVal(val);
      }
    }
    return out;
  }

  function docRef(path) {
    const parts = path.split('/');
    const id = parts[parts.length - 1];
    return {
      id,
      path,
      collection(sub) {
        return collectionRef(`${path}/${sub}`);
      },
      async get() {
        const data = store.get(path);
        return {
          id,
          ref: docRef(path),
          exists: data !== undefined,
          data: () => (data === undefined ? undefined : { ...data }),
        };
      },
      async set(data, opts) {
        if (opts && opts.merge) {
          store.set(path, applyMerge(store.get(path), data));
        } else {
          store.set(path, applyMerge(null, data));
        }
      },
      async update(data) {
        if (!store.has(path)) throw new Error(`Not found: ${path}`);
        store.set(path, applyMerge(store.get(path), data));
        if (data && data.fcmToken && data.fcmToken.__deleteField) {
          deletedFcmUpdates.push(path);
        }
      },
      async delete() {
        store.delete(path);
      },
    };
  }

  function collectionRef(path, filters = [], limitCount = null) {
    function matchDocs() {
      const prefix = `${path}/`;
      const docs = [];
      for (const [k, v] of store.entries()) {
        if (!k.startsWith(prefix)) continue;
        const rest = k.slice(prefix.length);
        if (rest.includes('/')) continue;
        let ok = true;
        for (const f of filters) {
          const fieldVal = v[f.field];
          if (f.op === '==') {
            if (fieldVal !== f.value) ok = false;
          } else if (f.op === '<') {
            const cmpVal = fieldVal instanceof MockTimestamp ? fieldVal.toMillis() : fieldVal;
            const targetVal = f.value instanceof Date ? f.value.getTime() : f.value;
            if (!(typeof cmpVal === 'number' && cmpVal < targetVal)) ok = false;
          }
        }
        if (ok) {
          docs.push({
            id: rest,
            ref: docRef(k),
            exists: true,
            data: () => ({ ...v }),
          });
        }
      }
      const sliced = limitCount ? docs.slice(0, limitCount) : docs;
      return {
        docs: sliced,
        size: sliced.length,
        empty: sliced.length === 0,
        forEach(fn) {
          sliced.forEach(fn);
        },
      };
    }

    return {
      path,
      doc(id) {
        return docRef(`${path}/${id}`);
      },
      where(field, op, value) {
        return collectionRef(path, [...filters, { field, op, value }], limitCount);
      },
      limit(n) {
        return collectionRef(path, filters, n);
      },
      async get() {
        return matchDocs();
      },
    };
  }

  const db = {
    collection(name) {
      return collectionRef(name);
    },
    batch() {
      const ops = [];
      return {
        delete(ref) {
          ops.push({ type: 'delete', ref });
        },
        update(ref, data) {
          ops.push({ type: 'update', ref, data });
        },
        set(ref, data, opts) {
          ops.push({ type: 'set', ref, data, opts });
        },
        async commit() {
          if (ops.length > 500) {
            throw new Error(`WriteBatch cannot exceed 500 ops (got ${ops.length})`);
          }
          batchCommits.push(ops.length);
          for (const op of ops) {
            if (op.type === 'delete') store.delete(op.ref.path);
            else if (op.type === 'update') await op.ref.update(op.data);
            else if (op.type === 'set') await op.ref.set(op.data, op.opts);
          }
        },
      };
    },
    async runTransaction(fn) {
      const tx = {
        async get(refOrQuery) {
          return refOrQuery.get();
        },
        set(ref, data, opts) {
          if (opts && opts.merge) {
            store.set(ref.path, applyMerge(store.get(ref.path), data));
          } else {
            store.set(ref.path, applyMerge(null, data));
          }
        },
        create(ref, data) {
          if (store.has(ref.path)) {
            const err = new Error('Already exists');
            err.code = 6;
            throw err;
          }
          store.set(ref.path, applyMerge(null, data));
        },
        update(ref, data) {
          if (!store.has(ref.path)) throw new Error(`Not found: ${ref.path}`);
          store.set(ref.path, applyMerge(store.get(ref.path), data));
        },
        delete(ref) {
          store.delete(ref.path);
        },
      };
      return fn(tx);
    },
  };

  return {
    db,
    store,
    batchCommits,
    deletedFcmUpdates,
    deletedStoragePaths,
    deletedStoragePrefixes,
    recursiveDeletedPaths,
    setFcmResponses(resps) {
      fcmResponses = resps;
    },
    getFcmResponses() {
      return fcmResponses;
    },
  };
}

function loadFunctionsWithMocks() {
  const mem = createInMemoryFirestore();
  const loggerCalls = { info: [], warn: [], error: [] };
  const secretValues = new Map();

  const originalLoad = Module._load;
  Module._load = function (request, parent, isMain) {
    if (request === 'firebase-functions/v2/firestore') {
      return {
        onDocumentWritten: (_path, handler) => handler,
        onDocumentDeleted: (_path, handler) => handler,
      };
    }
    if (request === 'firebase-functions/v2/https') {
      return {
        onCall: (optsOrHandler, maybeHandler) =>
          typeof optsOrHandler === 'function' ? optsOrHandler : maybeHandler,
        HttpsError: MockHttpsError,
      };
    }
    if (request === 'firebase-functions/params') {
      return {
        defineSecret: (name) => ({
          name,
          value: () => {
            if (!secretValues.has(name)) throw new Error(`Missing secret ${name}`);
            return secretValues.get(name);
          },
        }),
      };
    }
    if (request === 'firebase-functions/logger') {
      return {
        info: (m) => loggerCalls.info.push(m),
        warn: (m) => loggerCalls.warn.push(m),
        error: (m) => loggerCalls.error.push(m),
      };
    }
    if (request === 'firebase-admin') {
      mem.db.recursiveDelete = async (ref) => {
        mem.recursiveDeletedPaths.push(ref.path);
        const prefix = `${ref.path}/`;
        for (const k of Array.from(mem.store.keys())) {
          if (k === ref.path || k.startsWith(prefix)) mem.store.delete(k);
        }
      };
      const firestoreFn = () => mem.db;
      firestoreFn.FieldValue = {
        serverTimestamp: () => ({ __serverTimestamp: true }),
        delete: () => ({ __deleteField: true }),
      };
      firestoreFn.Timestamp = MockTimestamp;
      return {
        initializeApp: () => {},
        firestore: firestoreFn,
        messaging: () => ({
          sendEachForMulticast: async ({ tokens }) => ({
            responses: mem.getFcmResponses().length
              ? mem.getFcmResponses()
              : tokens.map(() => ({ success: true })),
          }),
        }),
        storage: () => ({
          bucket: () => ({
            file: (p) => ({
              delete: async () => {
                mem.deletedStoragePaths.push(p);
              },
            }),
            deleteFiles: async (opts) => {
              mem.deletedStoragePrefixes.push(opts && opts.prefix);
            },
          }),
        }),
      };
    }
    return originalLoad.apply(this, arguments);
  };

  delete require.cache[require.resolve('./index.js')];
  try {
    const mod = require('./index.js');
    return { mod, mem, loggerCalls, secretValues, MockTimestamp, MockHttpsError };
  } finally {
    Module._load = originalLoad;
  }
}

test('exports strictly the 16 expected Cloud Functions', () => {
  const { mod } = loadFunctionsWithMocks();
  assert.deepEqual(Object.keys(mod).sort(), [
    'aiComplete',
    'approveJoinAtomic',
    'cleanupDeletedFamily',
    'cleanupDeliveredMessage',
    'cleanupOnMemberRemoved',
    'cleanupReceipt',
    'createWorkspace',
    'handleJoinRequest',
    'leaveWorkspaceAtomic',
    'notifyChatMessage',
    'registerPinAttempt',
    'reservePin',
    'resolveAndRequestJoin',
    'rotateWorkspaceInvite',
    'setWorkspacePlan',
    'verifyPlayPurchase',
  ]);
});

test('errDetail sanitizes API keys and caps length', () => {
  const { mod } = loadFunctionsWithMocks();
  const detail = mod.__testables.errDetail(
    new Error('https://example.com?key=SECRET123&foo=bar ' + 'x'.repeat(250))
  );
  assert.equal(detail.includes('SECRET123'), false);
  assert.equal(detail.includes('key=REDACTED'), true);
  assert.equal(detail.length, 200);
});

test('readSecret fails closed in production and falls back in emulator', () => {
  const { mod, secretValues } = loadFunctionsWithMocks();
  const prevEmu = process.env.FUNCTIONS_EMULATOR;
  const prevEnv = process.env.TEST_SEC;
  try {
    process.env.FUNCTIONS_EMULATOR = 'false';
    process.env.TEST_SEC = 'leaked-env';
    const sec = { name: 'TEST_SEC', value: () => '' };
    assert.equal(mod.__testables.readSecret(sec), null);

    process.env.FUNCTIONS_EMULATOR = 'true';
    assert.equal(mod.__testables.readSecret(sec), 'leaked-env');

    secretValues.set('OPENROUTER_API_KEY', 'real-secret');
    assert.equal(
      mod.__testables.readSecret({ name: 'OPENROUTER_API_KEY', value: () => secretValues.get('OPENROUTER_API_KEY') }),
      'real-secret'
    );
  } finally {
    process.env.FUNCTIONS_EMULATOR = prevEmu;
    if (prevEnv === undefined) delete process.env.TEST_SEC;
    else process.env.TEST_SEC = prevEnv;
  }
});

test('callGemini falls back from primary model to gemini-2.5-flash and passes timeout signal', async () => {
  const { mod } = loadFunctionsWithMocks();
  const originalFetch = global.fetch;
  const calledUrls = [];
  let sawSignal = false;
  global.fetch = async (url, init) => {
    calledUrls.push(url);
    if (init && init.signal) sawSignal = true;
    if (url.includes('gemini-3.5-flash')) {
      return { ok: false, status: 404, json: async () => ({}) };
    }
    return {
      ok: true,
      status: 200,
      json: async () => ({
        candidates: [{ content: { parts: [{ text: '{"amount":25000}' }] } }],
      }),
    };
  };
  try {
    const result = await mod.__testables.callGemini('gem-key', 'kopi 25rb', null, 5000);
    assert.deepEqual(result, { text: '{"amount":25000}', model: 'gemini-2.5-flash' });
    assert.equal(sawSignal, true);
    assert.equal(calledUrls.length, 2);
    assert.match(calledUrls[0], /gemini-3\.5-flash:generateContent$/);
    assert.match(calledUrls[1], /gemini-2\.5-flash:generateContent$/);
  } finally {
    global.fetch = originalFetch;
  }
});

test('aiComplete prioritizes Gemini with structured responseSchema when requested and validates responseMimeType', async () => {
  const { mod, secretValues, loggerCalls, MockHttpsError } = loadFunctionsWithMocks();
  secretValues.set('OPENROUTER_API_KEY', 'or-key');
  secretValues.set('GEMINI_API_KEY', 'gem-key');

  await assert.rejects(
    () => mod.aiComplete({
      auth: { uid: 'u1' },
      data: { prompt: 'kopi 20rb', responseMimeType: 'text/html' },
    }),
    (err) => err instanceof MockHttpsError && err.code === 'invalid-argument'
  );

  const originalFetch = global.fetch;
  const calls = [];
  global.fetch = async (url, init) => {
    calls.push({ url, body: JSON.parse(init.body) });
    return {
      ok: true,
      status: 200,
      json: async () => ({
        candidates: [{ content: { parts: [{ text: '{"transactions":[{"amount":20000}]}' }] } }],
      }),
    };
  };
  try {
    const schema = { type: 'OBJECT', properties: { transactions: { type: 'ARRAY' } } };
    const out = await mod.aiComplete({
      auth: { uid: 'u1' },
      data: {
        prompt: 'beli kopi 20rb',
        taskType: 'parse',
        responseSchema: schema,
      },
    });
    assert.equal(out.text, '{"transactions":[{"amount":20000}]}');
    assert.equal(calls.length, 1);
    assert.match(calls[0].url, /generativelanguage\.googleapis\.com/);
    assert.equal(calls[0].body.generationConfig.responseMimeType, 'application/json');
    assert.deepEqual(calls[0].body.generationConfig.responseSchema, schema);
    assert.equal(loggerCalls.info.some((m) => m.includes('task=parse') && m.includes('ms=')), true);
  } finally {
    global.fetch = originalFetch;
  }
});

test('sendMulticastAndCleanup only deletes tokens on permanent FCM errors', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  await mem.db.collection('families').doc('12345678').collection('members').doc('u_transient').set({
    fcmToken: 'tok-transient',
  });
  await mem.db.collection('families').doc('12345678').collection('members').doc('u_invalid').set({
    fcmToken: 'tok-invalid',
  });
  mem.setFcmResponses([
    { success: false, error: { code: 'messaging/server-unavailable' } },
    { success: false, error: { code: 'messaging/registration-token-not-registered' } },
  ]);

  await mod.__testables.sendMulticastAndCleanup(
    '12345678',
    [
      { uid: 'u_transient', token: 'tok-transient' },
      { uid: 'u_invalid', token: 'tok-invalid' },
    ],
    { type: 'chat' }
  );

  const transientDoc = await mem.db.collection('families').doc('12345678').collection('members').doc('u_transient').get();
  const invalidDoc = await mem.db.collection('families').doc('12345678').collection('members').doc('u_invalid').get();
  assert.equal(transientDoc.data().fcmToken, 'tok-transient');
  assert.equal(invalidDoc.data().fcmToken, undefined);
});

test('reservePin overwrites expired claim and rejects active workspace or other user active claim', async () => {
  const { mod, mem, MockTimestamp, MockHttpsError } = loadFunctionsWithMocks();
  const past = MockTimestamp.fromDate(new Date(Date.now() - 60_000));
  const future = MockTimestamp.fromDate(new Date(Date.now() + 120_000));

  // Expired claim from someone else should be reclaimable
  await mem.db.collection('pinClaims').doc('12345678').set({
    uid: 'other-user',
    token: 'old-token',
    expiresAt: past,
  });

  const res = await mod.reservePin({
    auth: { uid: 'user-a' },
    data: { familyId: '12345678' },
  });
  assert.equal(typeof res.token, 'string');
  assert.notEqual(res.token, 'old-token');

  // Active claim from user-a blocks user-b
  await mem.db.collection('pinClaims').doc('87654321').set({
    uid: 'user-a',
    token: 'active-tok',
    expiresAt: future,
  });
  await assert.rejects(
    () => mod.reservePin({ auth: { uid: 'user-b' }, data: { familyId: '87654321' } }),
    (err) => err instanceof MockHttpsError && err.code === 'already-exists'
  );

  // Existing workspace blocks reservation even without claim
  await mem.db.collection('families').doc('11223344').set({ ownerId: 'owner-1' });
  await assert.rejects(
    () => mod.reservePin({ auth: { uid: 'user-b' }, data: { familyId: '11223344' } }),
    (err) => err instanceof MockHttpsError && err.code === 'already-exists'
  );
});

test('registerPinAttempt allows 3 initial grace attempts before 5-minute cooldown and caps at 8/hour', async () => {
  const { mod, mem, MockHttpsError } = loadFunctionsWithMocks();
  const now = Date.now();

  // Attempt 1 -> ok
  await mod.registerPinAttempt({ auth: { uid: 'u1' }, data: { familyId: '12345678' } });

  // Simulate 6s elapsed -> attempt 2 & 3 succeed within grace period
  await mem.db.collection('pinAttempts').doc('u1').set({
    uid: 'u1',
    count: 1,
    windowStartedAtMillis: now - 10_000,
    lastAttemptAtMillis: now - 6_000,
  });
  await mod.registerPinAttempt({ auth: { uid: 'u1' }, data: { familyId: '12345678' } });

  // Simulate count = 3 (grace exhausted) and only 30s elapsed -> blocked by 5m cooldown
  await mem.db.collection('pinAttempts').doc('u1').set({
    uid: 'u1',
    count: 3,
    windowStartedAtMillis: now - 60_000,
    lastAttemptAtMillis: now - 30_000,
  });
  await assert.rejects(
    () => mod.registerPinAttempt({ auth: { uid: 'u1' }, data: { familyId: '12345678' } }),
    (err) => err instanceof MockHttpsError && err.code === 'resource-exhausted'
  );

  // Simulate count = 8 -> blocked by hourly max even after 6 minutes
  await mem.db.collection('pinAttempts').doc('u1').set({
    uid: 'u1',
    count: 8,
    windowStartedAtMillis: now - 1_800_000,
    lastAttemptAtMillis: now - 360_000,
  });
  await assert.rejects(
    () => mod.registerPinAttempt({ auth: { uid: 'u1' }, data: { familyId: '12345678' } }),
    (err) => err instanceof MockHttpsError && err.code === 'resource-exhausted'
  );
});

test('cleanupReceipt adalah no-op: marker receipts persisten (tidak dihapus saat semua baca / TTL)', async () => {
  const { mod, mem, MockTimestamp } = loadFunctionsWithMocks();
  const oldTs = MockTimestamp.fromDate(new Date(Date.now() - 20 * 86_400_000));
  for (let i = 0; i < 620; i++) {
    await mem.db.collection('families').doc('12345678').collection('receipts').doc(`r_${i}`).set({
      deliveredBy: ['u1'],
      readBy: [],
      senderUid: 'u1',
      updatedAt: oldTs,
    });
  }
  const fam = mem.db.collection('families').doc('12345678');
  await fam.collection('members').doc('u1').set({ uid: 'u1' });
  await fam.collection('members').doc('u2').set({ uid: 'u2' });
  await fam.collection('receipts').doc('all-read').set({
    deliveredBy: ['u1', 'u2'],
    readBy: ['u2'],
    senderUid: 'u1',
    updatedAt: MockTimestamp.fromDate(new Date()),
  });

  await mod.cleanupReceipt({
    params: { familyId: '12345678', cloudId: 'all-read' },
    data: {
      after: {
        exists: true,
        data: () => ({ deliveredBy: ['u1', 'u2'], readBy: ['u2'], senderUid: 'u1' }),
      },
    },
  });

  assert.equal(mem.batchCommits.length, 0);
  const remaining = await fam.collection('receipts').get();
  assert.equal(remaining.size, 621);
  assert.equal((await fam.collection('receipts').doc('all-read').get()).exists, true);
});

test('cleanupDeliveredMessage keeps encrypted message + delivery ACK + storage jpg (persistent history)', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  const fam = mem.db.collection('families').doc('12345678');
  await fam.collection('members').doc('u1').set({ uid: 'u1' });
  await fam.collection('members').doc('u2').set({ uid: 'u2' });
  const msg = fam.collection('messages').doc('msg1');
  await msg.set({
    msgVersion: 1,
    timestamp: Date.now(),
    enc: 'cipher',
    imageUrl: 'families/12345678/messages/msg1.jpg',
  });
  await msg.collection('deliveries').doc('u1').set({ deliveredAt: Date.now() });
  await msg.collection('deliveries').doc('u2').set({ deliveredAt: Date.now() });

  // Semua anggota sudah ACK -> pesan, ACK, dan foto TETAP ada (riwayat persisten).
  await mod.cleanupDeliveredMessage({
    params: { familyId: '12345678', cloudId: 'msg1', uid: 'u2' },
    data: { after: { exists: true } },
  });
  await mod.cleanupDeliveredMessage({
    params: { familyId: '12345678', cloudId: 'msg1', uid: 'u1' },
    data: { after: { exists: true } },
  });
  const saved = await msg.get();
  assert.equal(saved.exists, true);
  assert.equal(saved.data().enc, 'cipher');
  const deliveries = await msg.collection('deliveries').get();
  assert.equal(deliveries.size, 2);
  assert.deepEqual(mem.deletedStoragePaths, []);
});

test('notifyChatMessage delete event cleans up orphaned deliveries and storage photo', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  const fam = mem.db.collection('families').doc('12345678');
  const msg = fam.collection('messages').doc('msg_del');
  await msg.collection('deliveries').doc('u1').set({ deliveredAt: Date.now() });
  await fam.collection('receipts').doc('msg_del').set({ deliveredBy: ['u1'], readBy: ['u2'], senderUid: 'u1' });

  await mod.notifyChatMessage({
    params: { familyId: '12345678', cloudId: 'msg_del' },
    data: {
      before: {
        exists: true,
        data: () => ({ imageUrl: 'families/12345678/messages/msg_del.jpg' }),
      },
      after: { exists: false },
    },
  });

  const leftDeliveries = await msg.collection('deliveries').get();
  assert.equal(leftDeliveries.size, 0);
  assert.equal((await fam.collection('receipts').doc('msg_del').get()).exists, false);
  assert.deepEqual(mem.deletedStoragePaths, ['families/12345678/messages/msg_del.jpg']);
});

test('handleJoinRequest rejection skips member fcmToken cleanup when requester is not a member', async () => {
  const { mod, mem, loggerCalls } = loadFunctionsWithMocks();
  await mem.db.collection('families').doc('12345678').set({ name: 'Keluarga' });
  mem.setFcmResponses([
    { success: false, error: { code: 'messaging/registration-token-not-registered' } },
  ]);

  await mod.handleJoinRequest({
    params: { familyId: '12345678', uid: 'rejected-user' },
    data: {
      before: {
        exists: true,
        data: () => ({ fcmToken: 'dead-token', status: 'rejected' }),
      },
      after: { exists: false },
    },
  });

  assert.equal(mem.deletedFcmUpdates.length, 0);
  assert.equal(
    loggerCalls.warn.some((m) => m.includes('Hapus token FCM invalid gagal')),
    false
  );
});

test('cleanupDeletedFamily recursively cleans subcollections, pinClaim, and Storage prefix', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  await mem.db.collection('families').doc('12345678').collection('receipts').doc('r1').set({ deliveredBy: ['u1'] });
  await mem.db.collection('pinClaims').doc('12345678').set({ uid: 'u1', token: 't' });

  await mod.cleanupDeletedFamily({
    params: { familyId: '12345678' },
  });

  assert.deepEqual(mem.recursiveDeletedPaths, ['families/12345678']);
  assert.deepEqual(mem.deletedStoragePrefixes, ['families/12345678/']);
  assert.equal((await mem.db.collection('pinClaims').doc('12345678').get()).exists, false);
  assert.equal(
    (await mem.db.collection('families').doc('12345678').collection('receipts').get()).empty,
    true
  );
});

test('cleanupOnMemberRemoved removes devices/keys but keeps message history and receipts', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  const fam = mem.db.collection('families').doc('12345678');
  await fam.set({ ownerId: 'u1' });
  await fam.collection('members').doc('u1').set({ uid: 'u1', role: 'owner' });
  await fam.collection('members').doc('u2').set({ uid: 'u2', role: 'member' });
  await fam.collection('devices').doc('u3_kicked_dev1').set({ uid: 'u3_kicked', deviceId: 'dev1' });
  await fam.collection('e2eeKeys').doc('u3_kicked_dev1').set({ uid: 'u3_kicked', deviceId: 'dev1' });

  const msg = fam.collection('messages').doc('m_wait');
  await msg.set({ msgVersion: 1, imageUrl: 'families/12345678/messages/m_wait.jpg' });
  await msg.collection('deliveries').doc('u1').set({ deliveredAt: 1 });
  await msg.collection('deliveries').doc('u2').set({ deliveredAt: 2 });

  await fam.collection('receipts').doc('m_wait').set({
    senderUid: 'u1',
    deliveredBy: ['u1', 'u2'],
    readBy: ['u2'],
  });

  await mod.cleanupOnMemberRemoved({
    params: { familyId: '12345678', uid: 'u3_kicked' },
  });

  // Riwayat pesan + foto tetap ada untuk anggota tersisa.
  assert.equal((await msg.get()).exists, true);
  assert.deepEqual(mem.deletedStoragePaths, []);
  // Device/key anggota keluar dibersihkan; receipts persisten.
  assert.equal((await fam.collection('devices').doc('u3_kicked_dev1').get()).exists, false);
  assert.equal((await fam.collection('e2eeKeys').doc('u3_kicked_dev1').get()).exists, false);
  assert.equal((await fam.collection('receipts').doc('m_wait').get()).exists, true);
});

test('createWorkspace creates UUID workspace, owner member, initial device, and invite without collision', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  const res = await mod.createWorkspace({
    auth: { uid: 'owner-1' },
    data: {
      name: 'Keluarga Inti',
      ownerName: 'Budi',
      ownerEmail: 'budi@example.com',
      deviceId: 'dev_pixel_001',
      e2eePubKey: 'pubKeyBase64',
      e2eeKeyVersion: 1,
      inviteTtlHours: 48,
      maxUses: 3,
    },
  });

  assert.match(res.workspaceId, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  assert.match(res.inviteCode, /^[A-Z0-9]{8}$/);
  const fam = await mem.db.collection('families').doc(res.workspaceId).get();
  assert.equal(fam.data().plan, 'free');
  assert.equal(fam.data().activeInviteCode, res.inviteCode);
  const dev = await mem.db.collection('families').doc(res.workspaceId).collection('devices').doc('owner-1_dev_pixel_001').get();
  assert.equal(dev.exists, true);
  assert.equal(dev.data().e2eePubKey, 'pubKeyBase64');
  const inv = await mem.db.collection('invites').doc(res.inviteCode).get();
  assert.equal(inv.data().workspaceId, res.workspaceId);
  assert.equal(inv.data().maxUses, 3);
  assert.equal(inv.data().revoked, false);
});

test('resolveAndRequestJoin hides workspaceId from unapproved requester, supports legacy PIN, and enforces invite expiry/revocation', async () => {
  const { mod, mem, MockTimestamp, MockHttpsError } = loadFunctionsWithMocks();
  const ws = await mod.createWorkspace({
    auth: { uid: 'owner-1' },
    data: { name: 'Rumah' },
  });

  const joinRes = await mod.resolveAndRequestJoin({
    auth: { uid: 'guest-1' },
    data: { inviteCode: ws.inviteCode.toLowerCase(), name: 'Siti', email: 'siti@example.com' },
  });
  assert.deepEqual(joinRes, { ok: true, workspaceName: 'Rumah' });
  assert.equal('workspaceId' in joinRes, false);

  const pendingReq = await mem.db.collection('families').doc(ws.workspaceId).collection('joinRequests').doc('guest-1').get();
  assert.equal(pendingReq.exists, true);
  assert.equal(pendingReq.data().inviteCode, ws.inviteCode);

  await mod.approveJoinAtomic({
    auth: { uid: 'owner-1' },
    data: { familyId: ws.workspaceId, requestUid: 'guest-1' },
  });
  const invAfterApprove = await mem.db.collection('invites').doc(ws.inviteCode).get();
  assert.equal(invAfterApprove.data().uses, 1);

  // Rotate invite revokes old code and activates new code
  const rot = await mod.rotateWorkspaceInvite({
    auth: { uid: 'owner-1' },
    data: { workspaceId: ws.workspaceId, ttlHours: 24 },
  });
  assert.notEqual(rot.inviteCode, ws.inviteCode);
  assert.equal((await mem.db.collection('invites').doc(ws.inviteCode).get()).data().revoked, true);

  // Old revoked code must fail without leaking workspace details
  await mem.db.collection('pinAttempts').doc('guest-2').set({
    uid: 'guest-2',
    count: 1,
    windowStartedAtMillis: Date.now() - 20_000,
    lastAttemptAtMillis: Date.now() - 10_000,
  });
  await assert.rejects(
    () => mod.resolveAndRequestJoin({ auth: { uid: 'guest-2' }, data: { inviteCode: ws.inviteCode } }),
    (err) => err instanceof MockHttpsError && err.code === 'not-found'
  );

  // Expired code check
  await mem.db.collection('invites').doc('EXP12345').set({
    workspaceId: ws.workspaceId,
    revoked: false,
    expiresAt: MockTimestamp.fromDate(new Date(Date.now() - 60_000)),
  });
  await mem.db.collection('pinAttempts').doc('guest-3').set({
    uid: 'guest-3',
    count: 1,
    windowStartedAtMillis: Date.now() - 20_000,
    lastAttemptAtMillis: Date.now() - 10_000,
  });
  await assert.rejects(
    () => mod.resolveAndRequestJoin({ auth: { uid: 'guest-3' }, data: { inviteCode: 'EXP12345' } }),
    (err) => err instanceof MockHttpsError && err.code === 'not-found'
  );
});

test('cleanupDeliveredMessage tetap menyimpan pesan pada multi-device ACK (riwayat persisten)', async () => {
  const { mod, mem, MockTimestamp } = loadFunctionsWithMocks();
  const fam = mem.db.collection('families').doc('ws-multi-dev');
  await fam.collection('members').doc('u1').set({ uid: 'u1' });
  await fam.collection('members').doc('u2').set({ uid: 'u2' });
  const now = Date.now();
  await fam.collection('devices').doc('u1_devA').set({
    uid: 'u1',
    deviceId: 'devA1234',
    lastActiveAt: MockTimestamp.fromDate(new Date(now - 60_000)),
  });
  await fam.collection('devices').doc('u1_devB').set({
    uid: 'u1',
    deviceId: 'devB1234',
    lastActiveAt: MockTimestamp.fromDate(new Date(now - 60_000)),
  });

  const msg = fam.collection('messages').doc('m_dev');
  await msg.set({ msgVersion: 1, timestamp: now, enc: 'cipher' });
  await msg.collection('deliveries').doc('u1_devA').set({ uid: 'u1', deliveredAt: now });
  await msg.collection('deliveries').doc('u1_devB').set({ uid: 'u1', deliveredAt: now });
  await msg.collection('deliveries').doc('u2').set({ deliveredAt: now });

  await mod.cleanupDeliveredMessage({
    params: { familyId: 'ws-multi-dev', cloudId: 'm_dev', uid: 'u1_devB' },
    data: { after: { exists: true } },
  });
  assert.equal((await msg.get()).exists, true);
});

test('cleanupDeletedFamily removes associated invites alongside recursiveDelete and Storage', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  await mem.db.collection('families').doc('uuid-del-1').set({ ownerId: 'u1', activeInviteCode: 'INV88888' });
  await mem.db.collection('invites').doc('INV88888').set({ workspaceId: 'uuid-del-1' });
  await mem.db.collection('invites').doc('OTHER999').set({ workspaceId: 'other-ws' });

  await mod.cleanupDeletedFamily({ params: { familyId: 'uuid-del-1' } });
  assert.equal((await mem.db.collection('invites').doc('INV88888').get()).exists, false);
  assert.equal((await mem.db.collection('invites').doc('OTHER999').get()).exists, true);
});

test('cleanupOnMemberRemoved removes departed member devices and e2eeKeys but keeps history', async () => {
  const { mod, mem } = loadFunctionsWithMocks();
  const fam = mem.db.collection('families').doc('ws-remove');
  await fam.set({ ownerId: 'u1' });
  await fam.collection('members').doc('u1').set({ uid: 'u1', role: 'owner' });
  await fam.collection('devices').doc('u1_d1').set({ uid: 'u1', deviceId: 'd1234567' });
  await fam.collection('devices').doc('u2_d1').set({ uid: 'u2', deviceId: 'd2234567' });
  await fam.collection('e2eeKeys').doc('u2_d1').set({ uid: 'u2', deviceId: 'd2234567', e2eeKeyBytes: 'k', e2eeKeyVersion: 1 });
  await fam.collection('e2eeKeys').doc('u2').set({ e2eeKeyBytes: 'legacy', e2eeKeyVersion: 0 });

  const msg = fam.collection('messages').doc('m_left');
  await msg.set({ msgVersion: 1 });
  await msg.collection('deliveries').doc('u1_d1').set({ uid: 'u1', deliveredAt: 1 });

  await mod.cleanupOnMemberRemoved({
    params: { familyId: 'ws-remove', uid: 'u2' },
  });

  assert.equal((await fam.collection('devices').doc('u2_d1').get()).exists, false);
  assert.equal((await fam.collection('e2eeKeys').doc('u2_d1').get()).exists, false);
  assert.equal((await fam.collection('e2eeKeys').doc('u2').get()).exists, false);
  assert.equal((await msg.get()).exists, true);
});

test('Play Billing helpers: JWT service account valid, entitlement aktif hanya untuk produk & periode berlaku', () => {
  const crypto = require('node:crypto');
  const { mod } = loadFunctionsWithMocks();
  const t = mod.__testables;
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const pem = privateKey.export({ type: 'pkcs8', format: 'pem' }).toString();
  const saRaw = JSON.stringify({
    client_email: 'svc@example.iam.gserviceaccount.com',
    private_key: pem,
  });
  const sa = t.parsePlayServiceAccount(saRaw);
  assert.ok(sa);
  assert.equal(t.parsePlayServiceAccount('bukan-json'), null);
  assert.equal(t.parsePlayServiceAccount(JSON.stringify({ client_email: 'x' })), null);

  const jwt = t.buildPlayJwtAssertion(sa, 1700000000);
  const parts = jwt.split('.');
  assert.equal(parts.length, 3);
  const verifier = crypto.createVerify('RSA-SHA256');
  verifier.update(`${parts[0]}.${parts[1]}`);
  verifier.end();
  const sigBuf = Buffer.from(parts[2].replace(/-/g, '+').replace(/_/g, '/'), 'base64');
  assert.equal(verifier.verify(pem, sigBuf), true);
  const jwtPayload = JSON.parse(Buffer.from(parts[1].replace(/-/g, '+').replace(/_/g, '/'), 'base64').toString());
  assert.equal(jwtPayload.iss, 'svc@example.iam.gserviceaccount.com');
  assert.equal(jwtPayload.scope, 'https://www.googleapis.com/auth/androidpublisher');

  const now = Date.parse('2026-12-01T00:00:00Z');
  const future = '2027-01-01T00:00:00Z';
  const past = '2026-11-01T00:00:00Z';
  const active = t.playSubscriptionEntitlement({
    subscriptionState: 'SUBSCRIPTION_STATE_ACTIVE',
    packageName: 'com.startupmini.nyachat',
    lineItems: [{ productId: 'nyachat_pro_monthly', expiryTime: future }],
  }, 'nyachat_pro_monthly', now, 'com.startupmini.nyachat');
  assert.equal(active.active, true);
  assert.equal(active.expiresAt, Date.parse(future));

  assert.equal(t.playSubscriptionEntitlement({
    subscriptionState: 'SUBSCRIPTION_STATE_ACTIVE',
    lineItems: [{ productId: 'produk_lain', expiryTime: future }],
  }, 'nyachat_pro_monthly', now).active, false);
  assert.equal(t.playSubscriptionEntitlement({
    subscriptionState: 'SUBSCRIPTION_STATE_EXPIRED',
    lineItems: [{ productId: 'nyachat_pro_monthly', expiryTime: future }],
  }, 'nyachat_pro_monthly', now).active, false);
  assert.equal(t.playSubscriptionEntitlement({
    subscriptionState: 'SUBSCRIPTION_STATE_ACTIVE',
    lineItems: [{ productId: 'nyachat_pro_monthly', expiryTime: past }],
  }, 'nyachat_pro_monthly', now).active, false);
  // CANCELED masih aktif sampai expiryTime.
  assert.equal(t.playSubscriptionEntitlement({
    subscriptionState: 'SUBSCRIPTION_STATE_CANCELED',
    lineItems: [{ productId: 'nyachat_pro_monthly', expiryTime: future }],
  }, 'nyachat_pro_monthly', now).active, true);
  // Package name berbeda ditolak.
  assert.equal(t.playSubscriptionEntitlement({
    subscriptionState: 'SUBSCRIPTION_STATE_ACTIVE',
    packageName: 'com.evil.app',
    lineItems: [{ productId: 'nyachat_pro_monthly', expiryTime: future }],
  }, 'nyachat_pro_monthly', now, 'com.startupmini.nyachat').active, false);
});


