/**
 * Nyachat — Cloud Functions (Firebase Functions v2).
 *
 * onMessageWrite (FASE 3 item 3.7):
 * Setiap pesan baru di families/{familyId}/messages/{cloudId} dikirim sebagai
 * FCM *data message* ke semua anggota workspace (kecuali yang tidak punya
 * token). Kebijakan TAMPIL dijalankan di app (FirebaseMessagingService):
 *   - toggle "Notifikasi chat" di Settings,
 *   - skip pesan dari diri sendiri (payload FCM `senderUid` == uid lokal).
 * Cloud hanya menyalurkan payload — tidak menentukan tampilan/suara.
 */
const { onDocumentWritten, onDocumentDeleted } = require('firebase-functions/v2/firestore');
const { onCall, HttpsError } = require('firebase-functions/v2/https');
const { defineSecret } = require('firebase-functions/params');
// CATATAN: firebase-functions/logger mengekspor objek logger LANGSUNG, BUKAN
// properti bernama `logger` — `const { logger } = require(...)` menghasilkan
// undefined dan membuat logger.warn/error crash di runtime (bug FASE 4
// ditemukan saat live test: TypeError reading 'warn').
const logger = require('firebase-functions/logger');
const admin = require('firebase-admin');
const crypto = require('crypto'); // reservePin: token klaim acak (modul built-in Node, bukan dependency baru)

admin.initializeApp();

/**
 * L5a: jangan pernah meneruskan objek Error mentah ke logger — objek tersebut
 * bisa memuat URL/body/token. Cukup `e.code || e.message` yang dipangkas dan
 * disanitasi (query `?key=` tidak pernah ikut tercatat).
 */
function errDetail(e) {
  const raw = (e && (e.code || e.message)) || 'unknown';
  return String(raw)
    .replace(/[?&]key=[^&\s]*/gi, 'key=REDACTED')
    .slice(0, 200);
}

// ============================================================================
// RELAY AI (server-owned API keys) — FASE 4
// ----------------------------------------------------------------------------
// Latar belakang: app memakai BYOK (Bring Your Own Key) — user mengisi kunci
// Gemini/OpenRouter sendiri di Pengaturan. Kalau user TIDAK mengisi kunci,
// deteksi transaksi jatuh ke mesin heuristik offline yang kaku.
//
// Solusi: Cloud Function `aiComplete` memegang KUNCI MILIK SERVER (disimpan
// sebagai Firebase Functions secrets — TIDAK pernah dikompilasi ke APK). App
// yang sudah login cukup memanggil fungsi ini (auth Firebase diverifikasi
// otomatis oleh protokol callable); server yang memanggil AI (OpenRouter gratis
// → Gemini), lalu mengembalikan teks mentah. App tetap yang membangun prompt &
// mem-parse JSON — satu fungsi generik untuk parse transaksi, saran cepat,
// laporan audit, analisis bulanan, dan tanya AI.
//
// Setup satu kali:
//   firebase functions:secrets:set OPENROUTER_API_KEY
//   firebase functions:secrets:set GEMINI_API_KEY
//   firebase deploy --only functions
//
// Model "opencode zen" yang diminta user tidak ditemukan di katalog OpenRouter
// (per 2026-08-10) — daftar model gratis terverifikasi dipakai sebagai gantinya.
// ============================================================================

const OPENROUTER_SECRET = defineSecret('OPENROUTER_API_KEY');
const GEMINI_SECRET = defineSecret('GEMINI_API_KEY');

/** Model gratis OpenRouter (terverifikasi aktif per 2026). */
const FREE_MODELS = [
  'google/gemma-4-31b-it:free',
  'google/gemma-4-26b-a4b-it:free',
  'openai/gpt-oss-20b:free',
  'nvidia/nemotron-3-ultra-550b-a55b:free',
  'inclusionai/ling-3.0-tiny:free',
  'poolside/laguna-xs-2.1:free',
  'openrouter/free',
];
const GEMINI_MODELS = ['gemini-3.5-flash', 'gemini-2.5-flash'];
const OPENROUTER_TIMEOUT_MS = 10_000;
const GEMINI_TIMEOUT_MS = 15_000;
const AI_TOTAL_BUDGET_MS = 48_000;

/**
 * Baca secret Firebase dengan fallback ke env var dengan nama yang sama
 * (memudahkan dev lokal / CI tanpa Secret Manager — deploy biasa cukup
 * `firebase functions:secrets:set`). defineSecret.value() melempar bila
 * secret belum diset.
 */
function readSecret(secret) {
  let configured = false;
  try {
    const v = secret.value();
    if (typeof v === 'string' && v.length > 0) {
      configured = true;
      return v;
    }
  } catch (e) {
    // L5b: di produksi JANGAN diam-diam jatuh ke env var — secret yang gagal
    // dibaca harus membuat relay GAGAL TUTUP (fail closed), bukan memakai
    // fallback yang bisa jadi kunci usang / tidak sengaja terekspos.
    if (process.env.FUNCTIONS_EMULATOR !== 'true') {
      logger.error('Gagal baca secret ' + secret.name + ' code=' + errDetail(e));
      return null;
    }
    // Emulator/CI lokal: env var masih diizinkan sebagai fallback dev.
    logger.warn('Secret ' + secret.name + ' belum diset (emulator), cek env var');
  }
  // L5b: secret.value() mengembalikan string KOSONG juga harus fail-closed di
  // produksi — jangan jatuh ke env var hanya karena tidak melempar exception.
  if (!configured && process.env.FUNCTIONS_EMULATOR !== 'true') {
    logger.error('Secret ' + secret.name + ' kosong di produksi — relay ditolak');
    return null;
  }
  const env = process.env[secret.name];
  return typeof env === 'string' && env.length > 0 ? env : null;
}

const ALLOWED_RESPONSE_MIME_TYPES = new Set(['application/json', 'text/plain']);
const ALLOWED_TASK_TYPES = new Set(['parse', 'vision', 'report', 'chat']);
const MAX_RESPONSE_SCHEMA_CHARS = 8000;

async function callOpenRouter(apiKey, model, prompt, imageBase64, timeoutMs = OPENROUTER_TIMEOUT_MS) {
  const content = imageBase64
    ? [
        { type: 'text', text: prompt },
        { type: 'image_url', image_url: { url: `data:image/jpeg;base64,${imageBase64}` } },
      ]
    : prompt;
  const resp = await fetch('https://openrouter.ai/api/v1/chat/completions', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${apiKey}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      model,
      messages: [{ role: 'user', content }],
      temperature: 0.2,
    }),
    signal: AbortSignal.timeout(Math.max(1000, timeoutMs)),
  });
  if (!resp.ok) throw new Error(`OpenRouter HTTP ${resp.status}`);
  const json = await resp.json();
  if (json && json.error) {
    throw new Error(`OpenRouter API ${json.error.code || json.error.message || 'error'}`);
  }
  const text = json.choices && json.choices[0] && json.choices[0].message
    ? String(json.choices[0].message.content || '')
    : '';
  return text.trim() || null;
}

async function callGemini(apiKey, prompt, imageBase64, timeoutMs = GEMINI_TIMEOUT_MS, options = {}) {
  const parts = [{ text: prompt }];
  if (imageBase64) {
    parts.push({ inline_data: { mime_type: 'image/jpeg', data: imageBase64 } });
  }
  const generationConfig = { temperature: 0.2 };
  if (options.responseMimeType) {
    generationConfig.responseMimeType = options.responseMimeType;
  }
  if (options.responseSchema) {
    generationConfig.responseSchema = options.responseSchema;
  }
  let lastError = null;
  for (const model of GEMINI_MODELS) {
    // L4: kunci API JANGAN masuk URL (query string mudah bocor ke log/proxy) —
    // Gemini menerima kunci lewat header `x-goog-api-key`.
    const url =
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`;
    try {
      const resp = await fetch(url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'x-goog-api-key': apiKey,
        },
        body: JSON.stringify({
          contents: [{ parts }],
          generationConfig,
        }),
        signal: AbortSignal.timeout(Math.max(1000, timeoutMs)),
      });
      if (!resp.ok) {
        lastError = new Error(`Gemini ${model} HTTP ${resp.status}`);
        continue;
      }
      const json = await resp.json();
      const text =
        json.candidates &&
        json.candidates[0] &&
        json.candidates[0].content &&
        json.candidates[0].content.parts
          ? String(json.candidates[0].content.parts[0].text || '')
          : '';
      const trimmed = text.trim();
      if (trimmed) return { text: trimmed, model };
    } catch (e) {
      lastError = e;
    }
  }
  if (lastError) throw lastError;
  return null;
}

// ============================================================================
// BATAS PENGGUNAAN AI (P1#2 — audit 2026-08-14, diperkuat M8)
// ----------------------------------------------------------------------------
// aiComplete hanya butuh auth Google (bukan keanggotaan keluarga mana pun) —
// tanpa batas, siapa pun bisa memanggil berulang kali dan menguras kuota AI
// server (biaya tak terkendali). M8: pembatas WAJIB durable di Firestore,
// bukan Map in-memory per-instance (abuse lintas instance masih mungkin dulu).
// Counter disimpan di `rateLimits/{key}` dengan key = uid + bucket waktu.
// ============================================================================
const MAX_PROMPT_CHARS = 6000;            // ~1.500 token — prompt AI keluarga
const MAX_IMAGE_BASE64_CHARS = 3_000_000; // hard cap ~2,2 MB biner foto nota
const MAX_IMAGE_BASE64_GUARDED_CHARS = 1_500_000; // guard biaya: ~1,1 MB biner
const AI_IMAGE_MODEL_FANOUT = 2;          // M8: gambar → maks 2 model, bukan semua
const RATE_LIMIT_MINUTE_MAX = 30;         // maks 30 panggilan/menit/uid
const RATE_LIMIT_DAY_MAX = 200;           // maks 200 panggilan/hari/uid
const RATE_LIMIT_GLOBAL_MINUTE_MAX = 2000;// maks 2000 panggilan/menit (semua uid)

/**
 * M8: pembatas laju DURABLE. Satu transaksi Firestore membaca + menaikkan tiga
 * counter sekaligus: per-menit/uid, per-hari/uid, dan global per-menit.
 * Doc yang belum ada dianggap count 0. Bila salah satu batas terlampaui,
 * transaksi dibatalkan dan HttpsError('resource-exhausted') dilempar.
 */
async function allowCallDurable(uid, now) {
  const minuteBucket = Math.floor(now / 60_000);
  const dayBucket = Math.floor(now / 86_400_000);
  const db = admin.firestore();
  const specs = [
    { key: `ai_min_${uid}_${minuteBucket}`, max: RATE_LIMIT_MINUTE_MAX, ttlMs: 2 * 3_600_000 },
    { key: `ai_day_${uid}_${dayBucket}`, max: RATE_LIMIT_DAY_MAX, ttlMs: 2 * 86_400_000 },
    { key: `ai_global_${minuteBucket}`, max: RATE_LIMIT_GLOBAL_MINUTE_MAX, ttlMs: 2 * 3_600_000 },
  ];
  const refs = specs.map((s) => db.collection('rateLimits').doc(s.key));

  try {
    await db.runTransaction(async (tx) => {
      // SEMUA baca dulu, baru tulis — aturan wajib Firestore transaction.
      const snaps = await Promise.all(refs.map((ref) => tx.get(ref)));
      const counts = snaps.map((snap) => {
        if (!snap.exists) return 0; // doc belum ada → count 0
        const c = (snap.data() || {}).count;
        return typeof c === 'number' && Number.isFinite(c) && c >= 0 ? c : 0;
      });
      for (let i = 0; i < specs.length; i++) {
        if (counts[i] >= specs[i].max) {
          throw new HttpsError('resource-exhausted', 'Terlalu banyak panggilan AI. Coba lagi sebentar.');
        }
      }
      counts.forEach((c, i) => {
        tx.set(refs[i], {
          count: c + 1,
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
          expireAt: admin.firestore.Timestamp.fromDate(new Date(now + specs[i].ttlMs)),
        }, { merge: true });
      });
    });
  } catch (e) {
    // HttpsError dari batas kita diteruskan apa adanya.
    if (e instanceof HttpsError) throw e;
    // Firestore sendiri bisa melempar resource-exhausted (kuota/kontensi) —
    // fail closed: tolak panggilan, jangan beri akses gratis saat sistem penuh.
    if (e && e.code === 'resource-exhausted') {
      throw new HttpsError('resource-exhausted', 'Terlalu banyak panggilan AI. Coba lagi sebentar.');
    }
    throw e; // error lain → firebase-functions menerjemahkan ke 'internal'
  }
}

/**
 * aiComplete — relay AI generik. Callable = auth Firebase otomatis diverifikasi
 * (request.auth non-null hanya untuk user terautentikasi). Body: { prompt,
 * imageBase64? }. Response: { text } — null saat semua penyedia gagal.
 */
exports.aiComplete = onCall(
  {
    secrets: [OPENROUTER_SECRET, GEMINI_SECRET],
    timeoutSeconds: 55,
  },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError('unauthenticated', 'Harus login untuk memakai AI server.');
    }
    // M8: batas laju DURABLE (per-menit/uid, per-hari/uid, global per-menit).
    await allowCallDurable(request.auth.uid, Date.now());
    const data = request.data || {};
    const prompt = String(data.prompt || '').trim();
    if (!prompt) {
      throw new HttpsError('invalid-argument', 'Prompt tidak boleh kosong.');
    }
    if (prompt.length > MAX_PROMPT_CHARS) {
      throw new HttpsError('invalid-argument', 'Prompt terlalu panjang.');
    }
    const imageBase64 =
      typeof data.imageBase64 === 'string' && data.imageBase64.length > 0
        ? data.imageBase64
        : null;
    if (imageBase64 && imageBase64.length > MAX_IMAGE_BASE64_CHARS) {
      throw new HttpsError('invalid-argument', 'Gambar terlalu besar.');
    }
    // M8: guard biaya tambahan — image request lebih mahal, batasi ukuran &
    // fan-out model (cukup 2 model pertama, bukan seluruh FREE_MODELS).
    if (imageBase64 && imageBase64.length > MAX_IMAGE_BASE64_GUARDED_CHARS) {
      throw new HttpsError('invalid-argument', 'Gambar terlalu besar untuk diproses AI.');
    }
    const taskType =
      typeof data.taskType === 'string' && ALLOWED_TASK_TYPES.has(data.taskType)
        ? data.taskType
        : (imageBase64 ? 'vision' : 'chat');
    const responseMimeType =
      typeof data.responseMimeType === 'string' && data.responseMimeType.length > 0
        ? data.responseMimeType
        : null;
    if (responseMimeType && !ALLOWED_RESPONSE_MIME_TYPES.has(responseMimeType)) {
      throw new HttpsError('invalid-argument', 'responseMimeType tidak didukung.');
    }
    let responseSchema = null;
    if (data.responseSchema !== undefined && data.responseSchema !== null) {
      if (typeof data.responseSchema !== 'object' || Array.isArray(data.responseSchema)) {
        throw new HttpsError('invalid-argument', 'responseSchema harus berupa objek JSON.');
      }
      const serialized = JSON.stringify(data.responseSchema);
      if (serialized.length > MAX_RESPONSE_SCHEMA_CHARS) {
        throw new HttpsError('invalid-argument', 'responseSchema terlalu besar.');
      }
      responseSchema = data.responseSchema;
    }
    const effectiveMimeType = responseSchema ? (responseMimeType || 'application/json') : responseMimeType;
    const modelsToTry = imageBase64 ? FREE_MODELS.slice(0, AI_IMAGE_MODEL_FANOUT) : FREE_MODELS;
    const startedAt = Date.now();
    const deadlineMs = startedAt + AI_TOTAL_BUDGET_MS;
    const gemKey = readSecret(GEMINI_SECRET);
    const orKey = readSecret(OPENROUTER_SECRET);
    const geminiReserveMs = gemKey ? GEMINI_TIMEOUT_MS : 0;

    const tryGemini = async (budgetMs) => {
      if (!gemKey) return null;
      const t0 = Date.now();
      try {
        const res = await callGemini(gemKey, prompt, imageBase64, Math.min(GEMINI_TIMEOUT_MS, budgetMs), {
          responseMimeType: effectiveMimeType,
          responseSchema,
        });
        if (res && res.text) {
          logger.info(
            'Relay OK task=' + taskType +
            ' model=' + res.model +
            ' ms=' + (Date.now() - t0) +
            ' len=' + res.text.length
          );
          return { text: res.text };
        }
      } catch (e) {
        logger.warn('Relay Gemini gagal task=' + taskType + ' ms=' + (Date.now() - t0) + ' code=' + errDetail(e));
      }
      return null;
    };

    const tryOpenRouter = async (reserveMsForGemini) => {
      if (!orKey) return null;
      for (const model of modelsToTry) {
        const remainingForOr = deadlineMs - reserveMsForGemini - Date.now();
        if (remainingForOr < 2000) {
          logger.warn('Relay OpenRouter kehabisan budget waktu task=' + taskType);
          break;
        }
        const perCallTimeout = Math.min(OPENROUTER_TIMEOUT_MS, remainingForOr);
        const t0 = Date.now();
        try {
          const text = await callOpenRouter(orKey, model, prompt, imageBase64, perCallTimeout);
          if (text) {
            // P2#5 (audit 2026-08-14): JANGAN log isi output — output AI rekap
            // berisi data finansial pengguna (privasi). Cukup task + model + ms + panjang.
            logger.info(
              'Relay OK task=' + taskType +
              ' model=' + model +
              ' ms=' + (Date.now() - t0) +
              ' len=' + text.length
            );
            return { text };
          }
        } catch (e) {
          logger.warn(
            'Relay OpenRouter gagal task=' + taskType +
            ' model=' + model +
            ' ms=' + (Date.now() - t0) +
            ' code=' + errDetail(e)
          );
        }
      }
      return null;
    };

    // Bila responseSchema diminta, prioritaskan Gemini (native structured JSON),
    // lalu fallback OpenRouter jika Gemini belum dikonfigurasi/gagal.
    if (responseSchema) {
      const gemResult = await tryGemini(Math.max(3000, deadlineMs - Date.now()));
      if (gemResult) return gemResult;
      const orResult = await tryOpenRouter(0);
      if (orResult) return orResult;
      return { text: null };
    }

    // Default (tanpa schema): OpenRouter gratis dengan rotasi → Gemini fallback.
    const orResult = await tryOpenRouter(geminiReserveMs);
    if (orResult) return orResult;
    const gemResult = await tryGemini(Math.max(3000, deadlineMs - Date.now()));
    if (gemResult) return gemResult;

    // Semua penyedia gagal / tidak ada key server → null (app lanjut heuristik)
    return { text: null };
  }
);

// ============================================================================
// NOTIFIKASI CHAT & KEANGGOTAAN (FASE 3 item 3.7 + r1.6.0)
// ============================================================================

// Batas anggota per plan — HARUS sinkron dengan Constants.Limits di app.
const PLAN_FREE = 'free';
const PLAN_PRO = 'pro';
const LIMIT_FREE = 2;
const LIMIT_PRO = 6;

/** Token FCM anggota, null bila kosong/rusak. */
function tokenOf(memberDoc) {
  const t = memberDoc.data().fcmToken;
  return typeof t === 'string' && t.length > 0 ? t : null;
}

const PERMANENT_FCM_TOKEN_ERRORS = new Set([
  'messaging/registration-token-not-registered',
  'messaging/invalid-registration-token',
  'messaging/mismatched-credential',
]);

/** Konversi Timestamp / Date / millis menjadi epoch ms, atau null jika absen. */
function toMillisOrNull(val) {
  if (!val) return null;
  if (typeof val === 'number' && Number.isFinite(val)) return val;
  if (typeof val.toMillis === 'function') return val.toMillis();
  if (val instanceof Date) return val.getTime();
  return null;
}

/**
 * Kirim data message multicast ke token FCM & bersihkan hanya token yang
 * benar-benar invalid secara permanen (app di-uninstall / token kedaluwarsa),
 * bukan saat error jaringan/server sementara. Mendukung target `members/{uid}`
 * maupun `devices/{uid}_{deviceId}` lewat opsional `rec.docRef`.
 * @param {Array<{uid:string, token:string, docRef?:object}>} tokensByTarget
 */
async function sendMulticastAndCleanup(familyId, tokensByTarget, data, { cleanupInvalidTokens = true } = {}) {
  if (tokensByTarget.length === 0) return;
  const tokens = tokensByTarget.map((r) => r.token);
  let response;
  try {
    response = await admin.messaging().sendEachForMulticast({ tokens: tokens, data: data });
  } catch (err) {
    logger.warn('Gagal kirim notifikasi multicast code=' + errDetail(err));
    return;
  }
  const invalidRefs = [];
  let failedCount = 0;
  response.responses.forEach((r, i) => {
    const rec = tokensByTarget[i];
    if (!rec) return;
    const err = r.error || {};
    if (!r.success) {
      failedCount++;
      const code = String(err.code || '');
      if (cleanupInvalidTokens && PERMANENT_FCM_TOKEN_ERRORS.has(code)) {
        invalidRefs.push(
          rec.docRef ||
            admin.firestore().collection('families').doc(familyId).collection('members').doc(rec.uid)
        );
      }
      logger.warn('FCM gagal uid=' + rec.uid.slice(0, 10) +
        ' code=' + (code || '?'));
    }
  });
  logger.info('Multicast total=' + tokensByTarget.length +
    ' gagal=' + failedCount +
    ' cleanup=' + invalidRefs.length);
  if (invalidRefs.length > 0) {
    // L5d: Firestore batch maks 500 operasi — pecah menjadi chunk + commit
    // terpisah supaya cleanup tidak gagal total saat token invalid banyak.
    const BATCH_CHUNK = 500;
    for (let i = 0; i < invalidRefs.length; i += BATCH_CHUNK) {
      const batch = admin.firestore().batch();
      invalidRefs.slice(i, i + BATCH_CHUNK).forEach((ref) => {
        batch.update(ref, { fcmToken: admin.firestore.FieldValue.delete() });
      });
      await batch.commit()
        .catch((err) => logger.warn('Hapus token FCM invalid gagal code=' + errDetail(err)));
    }
  }
}

// Nama fungsi sengaja BUKAN onMessageWrite — deploy percobaan pertama sempat
// membuat resource dengan trigger HTTPS yang tidak bisa di-update ke trigger
// background ("Changing from an HTTPS function..."). Nama baru = resource baru.
exports.notifyChatMessage = onDocumentWritten(
  'families/{familyId}/messages/{cloudId}',
  async (event) => {
    const before = event.data && event.data.before;
    const after = event.data && event.data.after;
    const familyId = event.params.familyId;
    const cloudId = event.params.cloudId;

    if (!after || !after.exists) {
      // Pesan dihapus (manual/undo oleh user atau ephemeral cleanup): pastikan
      // subkoleksi deliveries & blob Storage (jika ada) ikut bersih agar tidak yatim.
      if (before && before.exists) {
        const msgRef = admin.firestore()
          .collection('families').doc(familyId)
          .collection('messages').doc(cloudId);
        const deliveries = await msgRef.collection('deliveries').get()
          .catch(() => null);
        if (deliveries && !deliveries.empty) {
          const BATCH_CHUNK = 500;
          for (let i = 0; i < deliveries.docs.length; i += BATCH_CHUNK) {
            const batch = admin.firestore().batch();
            deliveries.docs.slice(i, i + BATCH_CHUNK).forEach((d) => batch.delete(d.ref));
            await batch.commit()
              .catch((err) => logger.warn('Cleanup deliveries pesan hapus gagal code=' + errDetail(err)));
          }
        }
        // r1.8: marker receipts ikut dihapus saat pesan dihapus manual.
        await admin.firestore()
          .collection('families').doc(familyId)
          .collection('receipts').doc(cloudId).delete()
          .catch((err) => logger.warn('Cleanup receipt pesan hapus gagal code=' + errDetail(err)));
        const prev = before.data() || {};
        if (typeof prev.imageUrl === 'string' && prev.imageUrl.length > 0) {
          const storagePath = `families/${familyId}/messages/${cloudId}.jpg`;
          await admin.storage().bucket().file(storagePath).delete()
            .catch((err) => {
              if (err && Number(err.code) !== 404) {
                logger.warn('Cleanup foto pesan hapus gagal code=' + errDetail(err));
              }
            });
        }
      }
      return;
    }
    // Sempurnakan 2026-08-14: EDIT pesan (before ada) → JANGAN notifikasi ulang
    // ke semua anggota — sebelumnya tiap edit mengirim notifikasi duplikat.
    if (before && before.exists) return;
    const data = after.data();
    if (!data) return;

    // r1.7.0 (E2EE): konten pesan TIDAK dikirim ke cloud apa adanya lagi —
    // sejak aktivasi E2EE body = ciphertext `enc` yang tidak terbaca server.
    // L3: payload FCM sengaja MINIMAL — `{type, cloudId, familyId, senderUid}`.
    const senderUid = String(data.senderUid || '');

    // Kumpulkan token FCM dari members + devices aktif (dedup per token agar
    // 1 perangkat yang sinkron di dua tempat tidak mendapat notifikasi ganda).
    const famRef = admin.firestore().collection('families').doc(familyId);
    const [membersSnap, devicesSnap] = await Promise.all([
      famRef.collection('members').get(),
      famRef.collection('devices').get(),
    ]);
    const recipients = []; // { uid, token, docRef }
    const seenTokens = new Set();
    membersSnap.forEach((doc) => {
      const t = tokenOf(doc);
      if (!t || (senderUid && doc.id === senderUid) || seenTokens.has(t)) return;
      seenTokens.add(t);
      recipients.push({ uid: doc.id, token: t, docRef: doc.ref });
    });
    devicesSnap.forEach((doc) => {
      const d = doc.data() || {};
      const uid = typeof d.uid === 'string' ? d.uid : '';
      const t = tokenOf(doc);
      if (!uid || !t || (senderUid && uid === senderUid) || seenTokens.has(t)) return;
      seenTokens.add(t);
      recipients.push({ uid, token: t, docRef: doc.ref });
    });
    await sendMulticastAndCleanup(familyId, recipients, {
      type: 'chat',
      cloudId: String(event.params.cloudId),
      familyId: String(familyId),
      senderUid: senderUid,
    });
  }
);

/**
 * DESAIN r1.8 — RIWAYAT CHAT E2EE PERSISTEN.
 *
 * Sebelumnya pesan dihapus dari cloud begitu semua perangkat menulis ACK
 * (`chat ephemeral`). Itu membuat perangkat baru / install ulang kehilangan
 * seluruh riwayat chat dan konteks transaksi. Sejak r1.8 konten terenkripsi
 * disimpan di cloud agar bisa disinkronkan ke perangkat baru (server tetap
 * tidak bisa membacanya). ACK di `deliveries` tetap dipakai untuk centang
 * ✓✓ dan marker `receipts`; penghapusan konten hanya lewat hapus manual user
 * (notifyChatMessage delete event) atau hapus workspace (cleanupDeletedFamily).
 *
 * Fungsi TRIGGER ini sengaja DIPERTAHANKAN sebagai no-op agar deploy menimpa
 * fungsi lama yang masih menghapus pesan setelah ACK.
 */
exports.cleanupDeliveredMessage = onDocumentWritten(
  'families/{familyId}/messages/{cloudId}/deliveries/{uid}',
  async () => {
    // No-op: riwayat chat persisten. Lihat komentar di atas.
    return;
  }
);

/**
 * r1.7.1/r1.8 — TANDA TERIMA/BACA PERSISTEN.
 *
 * Marker `receipts/{cloudId}` hanya berisi array uid (deliveredBy/readBy, tanpa
 * konten). Sejak riwayat chat persisten (r1.8), marker ini TIDAK dihapus
 * otomatis setelah semua membaca — status pelangi & "Info Pesan" harus tetap
 * benar setelah app dibuka ulang / di perangkat baru. Marker dibersihkan saat
 * pesan dihapus manual (notifyChatMessage) atau workspace dihapus
 * (cleanupDeletedFamily).
 *
 * Fungsi TRIGGER ini sengaja DIPERTAHANKAN sebagai no-op agar deploy menimpa
 * fungsi lama yang masih menghapus marker.
 */
exports.cleanupReceipt = onDocumentWritten(
  'families/{familyId}/receipts/{cloudId}',
  async () => {
    // No-op: marker receipts persisten. Lihat komentar di atas.
    return;
  }
);

/**
 * Notifikasi keanggotaan (r1.6.0) — trigger pada join request:
 * - CREATE: permintaan bergabung masuk → notifikasi PEMILIK (jika workspace
 *   masih muat). Body memakai nama custom workspace bila ada.
 * - DELETE: keputusan owner (approved/rejected) → notifikasi PEMOHON via token
 *   yang disimpan di doc request saat requestJoin. Request yang dicabut sendiri
 *   (tanpa status) tidak menghasilkan notifikasi.
 * Payload berisi `type` sehingga app bisa membedakan dari notifikasi chat.
 */
exports.handleJoinRequest = onDocumentWritten(
  'families/{familyId}/joinRequests/{uid}',
  async (event) => {
    const before = event.data && event.data.before;
    const after = event.data && event.data.after;
    const familyId = event.params.familyId;
    const uid = event.params.uid;
    const famRef = admin.firestore()
      .collection('families').doc(familyId);

    // EVENT DELETE — keputusan owner.
    if (after && !after.exists && before && before.exists) {
      const req = before.data() || {};
      const token = typeof req.fcmToken === 'string' && req.fcmToken.length > 0
        ? req.fcmToken
        : null;
      if (!token) return;
      // Approve → member doc ada (ditulis atomik bersama delete request).
      // Reject → ditandai `status='rejected'` sebelum delete.
      // Selain itu (dicabut sendiri) → tanpa notifikasi.
      let approved = false;
      try {
        const memberSnap = await famRef.collection('members').doc(uid).get();
        approved = memberSnap.exists;
      } catch (err) {
        logger.warn('handleJoinRequest: cek member gagal code=' + errDetail(err));
        return;
      }
      if (!approved && req.status !== 'rejected') return;
      let familyName = '';
      try {
        const fam = await famRef.get();
        if (fam.exists) familyName = String(fam.data().name || '');
      } catch (err) {
        logger.warn('handleJoinRequest: baca keluarga gagal code=' + errDetail(err));
      }
      await sendMulticastAndCleanup(
        familyId,
        [{ uid, token }],
        {
          type: 'join_decision',
          approved: approved ? '1' : '0',
          requesterUid: uid,
          familyName: familyName
        },
        { cleanupInvalidTokens: approved }
      );
      return;
    }

    // Bukan CREATE (hanya update status oleh owner) → tanpa notifikasi.
    if (!after || !after.exists) return;
    if (before && before.exists) return;

    // CREATE — permintaan masuk. Cek kapasitas dulu: workspace penuh → tanpa
    // notifikasi (owner hanya akan melihat permintaan yang tak bisa disetujui).
    try {
      const fam = await famRef.get();
      if (!fam.exists) return;
      const famData = fam.data() || {};
      const limit = famData.plan === PLAN_PRO ? LIMIT_PRO : LIMIT_FREE;
      const membersSnap = await famRef.collection('members').get();
      if (membersSnap.size >= limit) return;

      const ownerTokens = [];
      membersSnap.forEach((doc) => {
        if (doc.data().role === 'owner') {
          const t = tokenOf(doc);
          if (t) ownerTokens.push({ uid: doc.id, token: t });
        }
      });
      if (ownerTokens.length === 0) return;
      // L3: payload minimal — requesterUid dipertahankan (dipakai klien sbg
      // ID notifikasi), familyName dipertahankan. Nama & email pemohon TIDAK
      // dikirim: klien yang resolve nama lokal dari doc member.
      await sendMulticastAndCleanup(familyId, ownerTokens, {
        type: 'join_request',
        requesterUid: uid,
        // Audit L3: familyId (PIN) dipakai klien untuk resolve nama pemohon dari
        // joinRequests doc — nama/email TIDAK dikirim lewat FCM.
        familyId: familyId,
        familyName: String(famData.name || '')
      });
    } catch (err) {
      logger.warn('handleJoinRequest gagal code=' + errDetail(err));
    }
  }
);

// ============================================================================
// CALLABLE BARU — PIN, KUOTA & ATOMISITAS KEANGGOTAAN (M8 / L5)
// ----------------------------------------------------------------------------
// Semua endpoint di bawah WAJIB auth (fail closed). Penulisan ke doc yang
// dijaga Firestore Rules dilakukan lewat Admin SDK — klien tidak bisa langsung
// menulis field sensitif (plan, member, request, klaim PIN).
// ============================================================================

const PIN_LENGTH = 8;
const MAX_ACTIVE_PIN_CLAIMS = 5;
const PIN_CLAIM_TTL_MS = 300_000;            // 5 menit
const PIN_ATTEMPT_GRACE_COUNT = 3;           // 3 percobaan awal toleransi typo
const PIN_ATTEMPT_SHORT_COOLDOWN_MS = 5_000; // jeda anti-spam 5 detik untuk 3 percobaan awal
const PIN_ATTEMPT_COOLDOWN_MS = 300_000;     // 5 menit antar percobaan setelah masa toleransi
const PIN_ATTEMPT_WINDOW_MS = 3_600_000;     // jendela 1 jam
const PIN_ATTEMPT_MAX = 8;

// FASE 2.1: kode undangan alfanumerik bebas karakter ambigu (0/O/1/I)
const INVITE_CODE_CHARS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const INVITE_CODE_LENGTH = 8;
const INVITE_DEFAULT_TTL_HOURS = 168; // 7 hari
const INVITE_MIN_TTL_HOURS = 1;
const INVITE_MAX_TTL_HOURS = 720; // 30 hari
const UUID_V4_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const INVITE_CODE_RE = /^[A-Z0-9]{6,12}$/;
const DEVICE_ID_RE = /^[A-Za-z0-9_-]{8,64}$/;

/** PIN workspace BARU = tepat 8 digit (sinkron Constants.PIN_LENGTH). */
function isValidPin(value) {
  return typeof value === 'string' &&
    value.length === PIN_LENGTH &&
    /^\d{8}$/.test(value);
}

/** PIN lama (legacy) boleh 6 digit saat mencoba GABUNG — workspace lama
 *  harus tetap bisa diakses. Rate-limit server (registerPinAttempt) tetap
 *  berlaku penuh, jadi penerimaan legacy tidak membuka brute force. */
function isValidPinForAttempt(value) {
  return typeof value === 'string' &&
    (value.length === PIN_LENGTH || value.length === 6) &&
    /^\d{6,8}$/.test(value);
}

function generateRandomInviteCode(length = INVITE_CODE_LENGTH) {
  let out = '';
  for (let i = 0; i < length; i++) {
    out += INVITE_CODE_CHARS[crypto.randomInt(INVITE_CODE_CHARS.length)];
  }
  return out;
}

/**
 * Helper transaksi rate-limit percobaan PIN / kode undangan per uid.
 * Dipakai bersama oleh `registerPinAttempt` (legacy) dan `resolveAndRequestJoin` (Fase 2.1).
 */
async function recordPinAttempt(db, uid, targetCode, now = Date.now()) {
  const ref = db.collection('pinAttempts').doc(uid);
  const expireAt = admin.firestore.Timestamp.fromDate(new Date(now + 2 * PIN_ATTEMPT_WINDOW_MS));
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const cur = snap.exists ? (snap.data() || {}) : {};
    const last = Number(cur.lastAttemptAtMillis || 0);
    let windowStart = Number(cur.windowStartedAtMillis || 0);
    let count = Number(cur.count || 0);
    if (windowStart <= 0 || now - windowStart >= PIN_ATTEMPT_WINDOW_MS) {
      windowStart = now;
      count = 0;
    }
    const requiredCooldownMs = count >= PIN_ATTEMPT_GRACE_COUNT
      ? PIN_ATTEMPT_COOLDOWN_MS
      : PIN_ATTEMPT_SHORT_COOLDOWN_MS;
    if (last > 0 && now - last < requiredCooldownMs) {
      throw new HttpsError('resource-exhausted', 'Coba lagi beberapa saat.');
    }
    if (count >= PIN_ATTEMPT_MAX) {
      throw new HttpsError('resource-exhausted', 'Terlalu banyak percobaan PIN. Coba lagi nanti.');
    }
    tx.set(ref, {
      uid: uid,
      familyId: targetCode,
      count: count + 1,
      windowStartedAt: admin.firestore.Timestamp.fromDate(new Date(windowStart)),
      windowStartedAtMillis: windowStart,
      lastAttemptAt: admin.firestore.Timestamp.fromDate(new Date(now)),
      lastAttemptAtMillis: now,
      expireAt: expireAt,
      updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    });
  });
}

/**
 * reservePin — pesan claim PIN sementara sebelum user membuat workspace.
 * Menggunakan read+check dalam satu transaksi agar:
 *  - PIN yang sudah dipakai workspace aktif ditolak (`already-exists`),
 *  - klaim aktif (`expiresAt > now`) tidak bisa ditimpa pihak lain,
 *  - klaim yang sudah kedaluwarsa (`expiresAt <= now`) bisa diambil ulang
 *    (mencegah deadlock PIN permanen akibat klaim lama yang batal).
 */
exports.reservePin = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk memesan PIN.');
  }
  const data = request.data || {};
  const familyId = String(data.familyId || '');
  if (!isValidPin(familyId)) {
    throw new HttpsError('invalid-argument', 'PIN harus 8 digit angka.');
  }
  const uid = request.auth.uid;
  const db = admin.firestore();
  const now = Date.now();
  const expiresAtDate = new Date(now + PIN_CLAIM_TTL_MS);
  const expiresAt = admin.firestore.Timestamp.fromDate(expiresAtDate);

  const token = crypto.randomUUID();
  const claimRef = db.collection('pinClaims').doc(familyId);
  const familyRef = db.collection('families').doc(familyId);
  try {
    await db.runTransaction(async (tx) => {
      const [owned, existingClaim, existingFamily] = await Promise.all([
        tx.get(db.collection('pinClaims').where('uid', '==', uid)),
        tx.get(claimRef),
        tx.get(familyRef),
      ]);
      if (existingFamily.exists) {
        throw new HttpsError('already-exists', 'PIN sudah digunakan workspace lain.');
      }
      if (existingClaim.exists) {
        const exp = (existingClaim.data() || {}).expiresAt;
        const expMs = exp && typeof exp.toMillis === 'function' ? exp.toMillis() : 0;
        if (expMs > now && (existingClaim.data() || {}).uid !== uid) {
          throw new HttpsError('already-exists', 'PIN sedang dipesan pengguna lain.');
        }
      }
      const activeCount = owned.docs.filter((doc) => {
        if (doc.id === familyId) return false;
        const v = (doc.data() || {}).expiresAt;
        return v && typeof v.toMillis === 'function' && v.toMillis() > now;
      }).length;
      if (activeCount >= MAX_ACTIVE_PIN_CLAIMS) {
        throw new HttpsError('resource-exhausted', 'Terlalu banyak klaim PIN aktif. Coba lagi sebentar.');
      }
      // Bersihkan klaim lama milik uid yang sudah kedaluwarsa agar koleksi tetap ramping.
      owned.docs.forEach((doc) => {
        if (doc.id === familyId) return;
        const v = (doc.data() || {}).expiresAt;
        if (!v || typeof v.toMillis !== 'function' || v.toMillis() <= now) {
          tx.delete(doc.ref);
        }
      });
      tx.set(claimRef, {
        uid: uid,
        token: token,
        expiresAt: expiresAt,
        expireAt: expiresAt,
        createdAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    });
  } catch (e) {
    if (e instanceof HttpsError) throw e;
    if (e && (e.code === 6 || e.code === 'already-exists')) {
      throw new HttpsError('already-exists', 'PIN sedang dipesan pengguna lain.');
    }
    throw e;
  }
  return { token: token, expiresAt: expiresAtDate.getTime() };
});

/**
 * registerPinAttempt — mencatat percobaan PIN per uid. Doc ini yang dibaca
 * Firestore Rules sebagai gate. Toleransi 3 percobaan awal (jeda 5 detik) agar
 * typo manusiawi tidak langsung memicu kunci 5 menit; setelah itu cooldown
 * 5 menit & maksimal total 8 percobaan per jam.
 */
exports.registerPinAttempt = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk mencoba PIN.');
  }
  const data = request.data || {};
  const familyId = String(data.familyId || '');
  if (!isValidPinForAttempt(familyId)) {
    throw new HttpsError('invalid-argument', 'PIN harus 6 atau 8 digit angka.');
  }
  await recordPinAttempt(admin.firestore(), request.auth.uid, familyId, Date.now());
  return { ok: true };
});

/**
 * FASE 2.1: createWorkspace — membuat workspace baru dengan `workspaceId`
 * UUID v4 permanen yang terpisah dari kode undangan (`invites/{inviteCode}`).
 * Membuat dokumen keluarga, member pemilik, perangkat awal (opsional), dan
 * dokumen undangan secara atomik.
 */
exports.createWorkspace = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk membuat workspace.');
  }
  const data = request.data || {};
  const uid = request.auth.uid;
  const db = admin.firestore();

  const rawWorkspaceId = typeof data.workspaceId === 'string'
    ? data.workspaceId.trim().toLowerCase()
    : '';
  const workspaceId = rawWorkspaceId || crypto.randomUUID().toLowerCase();
  if (!UUID_V4_RE.test(workspaceId)) {
    throw new HttpsError('invalid-argument', 'workspaceId harus UUID v4 yang valid.');
  }
  const name = typeof data.name === 'string' ? data.name.trim().slice(0, 100) : '';
  const ttlHoursRaw = Number(data.inviteTtlHours);
  const ttlHours = Number.isFinite(ttlHoursRaw)
    ? Math.min(INVITE_MAX_TTL_HOURS, Math.max(INVITE_MIN_TTL_HOURS, Math.round(ttlHoursRaw)))
    : INVITE_DEFAULT_TTL_HOURS;
  const maxUsesRaw = Number(data.maxUses);
  const maxUses = Number.isInteger(maxUsesRaw) && maxUsesRaw >= 0 && maxUsesRaw <= 100
    ? maxUsesRaw
    : 0;
  const ownerName = typeof data.ownerName === 'string' ? data.ownerName.trim().slice(0, 80) : '';
  const ownerEmail = typeof data.ownerEmail === 'string' ? data.ownerEmail.trim().slice(0, 160) : '';
  const ownerPhotoUrl = typeof data.ownerPhotoUrl === 'string' ? data.ownerPhotoUrl.trim().slice(0, 512) : '';
  const fcmToken = typeof data.fcmToken === 'string' ? data.fcmToken.trim().slice(0, 512) : '';
  const deviceId = typeof data.deviceId === 'string' ? data.deviceId.trim() : '';
  const e2eePubKey = typeof data.e2eePubKey === 'string' ? data.e2eePubKey.trim() : '';
  const e2eeKeyVersion = Number.isInteger(data.e2eeKeyVersion) && data.e2eeKeyVersion >= 0
    ? data.e2eeKeyVersion
    : 0;

  if (deviceId && !DEVICE_ID_RE.test(deviceId)) {
    throw new HttpsError('invalid-argument', 'deviceId tidak valid.');
  }
  if (e2eePubKey.length > 2048) {
    throw new HttpsError('invalid-argument', 'e2eePubKey terlalu panjang.');
  }

  const now = Date.now();
  const expiresAtDate = new Date(now + ttlHours * 3_600_000);
  const expiresAt = admin.firestore.Timestamp.fromDate(expiresAtDate);
  const familyRef = db.collection('families').doc(workspaceId);

  let chosenInviteCode = '';
  await db.runTransaction(async (tx) => {
    const famSnap = await tx.get(familyRef);
    if (famSnap.exists) {
      throw new HttpsError('already-exists', 'Workspace sudah terdaftar.');
    }
    let candidate = '';
    for (let attempt = 0; attempt < 5; attempt++) {
      const code = generateRandomInviteCode();
      const invSnap = await tx.get(db.collection('invites').doc(code));
      if (!invSnap.exists) {
        candidate = code;
        break;
      }
    }
    if (!candidate) {
      throw new HttpsError('aborted', 'Gagal menghasilkan kode undangan unik. Coba lagi.');
    }
    chosenInviteCode = candidate;

    const memberDoc = {
      uid: uid,
      name: ownerName,
      email: ownerEmail,
      label: ownerName,
      role: 'owner',
      addedAt: admin.firestore.FieldValue.serverTimestamp(),
      joinedAt: admin.firestore.FieldValue.serverTimestamp(),
      lastActiveAt: admin.firestore.FieldValue.serverTimestamp(),
    };
    if (ownerPhotoUrl) memberDoc.photoUrl = ownerPhotoUrl;
    if (fcmToken) memberDoc.fcmToken = fcmToken;
    if (e2eePubKey) {
      memberDoc.e2eePubKey = e2eePubKey;
      memberDoc.e2eeKeyVersion = e2eeKeyVersion;
    }

    tx.set(familyRef, {
      ownerId: uid,
      name: name,
      plan: PLAN_FREE,
      workspaceType: 'uuid',
      activeInviteCode: chosenInviteCode,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });
    tx.set(familyRef.collection('members').doc(uid), memberDoc);
    if (deviceId && e2eePubKey) {
      const deviceDoc = {
        uid: uid,
        deviceId: deviceId,
        e2eePubKey: e2eePubKey,
        e2eeKeyVersion: e2eeKeyVersion,
        lastActiveAt: admin.firestore.FieldValue.serverTimestamp(),
      };
      if (fcmToken) deviceDoc.fcmToken = fcmToken;
      tx.set(familyRef.collection('devices').doc(`${uid}_${deviceId}`), deviceDoc);
    }
    tx.set(db.collection('invites').doc(chosenInviteCode), {
      workspaceId: workspaceId,
      createdBy: uid,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
      expiresAt: expiresAt,
      expireAt: expiresAt,
      maxUses: maxUses,
      uses: 0,
      revoked: false,
    });
  });

  return {
    workspaceId: workspaceId,
    inviteCode: chosenInviteCode,
    expiresAt: expiresAtDate.getTime(),
  };
});

/**
 * FASE 2.1: resolveAndRequestJoin — pemohon mengirim kode undangan (atau PIN
 * legacy 6/8 digit). Server menegakkan rate-limit `pinAttempts/{uid}`, memverifikasi
 * `invites/{inviteCode}` (!revoked, belum kedaluwarsa, kuota pemakaian & kapasitas
 * workspace belum penuh), lalu menulis `families/{workspaceId}/joinRequests/{uid}`
 * secara atomik TANPA pernah membocorkan `workspaceId` atau `ownerId` sebelum disetujui.
 */
exports.resolveAndRequestJoin = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk bergabung ke workspace.');
  }
  const data = request.data || {};
  const uid = request.auth.uid;
  const inviteCode = String(data.inviteCode || '').trim().toUpperCase();
  if (!INVITE_CODE_RE.test(inviteCode)) {
    throw new HttpsError('invalid-argument', 'Format kode undangan tidak valid.');
  }

  const db = admin.firestore();
  const now = Date.now();
  // Catat percobaan lebih dulu sebelum lookup agar probe kode invalid tetap di-throttle.
  await recordPinAttempt(db, uid, inviteCode, now);

  const reqName = typeof data.name === 'string' ? data.name.trim().slice(0, 80) : '';
  const reqEmail = typeof data.email === 'string' ? data.email.trim().slice(0, 160) : '';
  const reqPhotoUrl = typeof data.photoUrl === 'string' ? data.photoUrl.trim().slice(0, 512) : '';
  const reqFcmToken = typeof data.fcmToken === 'string' ? data.fcmToken.trim().slice(0, 512) : '';

  let workspaceName = '';
  const inviteRef = db.collection('invites').doc(inviteCode);

  await db.runTransaction(async (tx) => {
    const inviteSnap = await tx.get(inviteRef);
    let targetWorkspaceId = '';
    let resolvedViaInvite = false;

    if (inviteSnap.exists) {
      resolvedViaInvite = true;
      const inv = inviteSnap.data() || {};
      const expMs = toMillisOrNull(inv.expiresAt);
      const maxUses = Number(inv.maxUses || 0);
      const uses = Number(inv.uses || 0);
      if (inv.revoked === true || (expMs !== null && expMs <= now)) {
        throw new HttpsError('not-found', 'Kode undangan tidak valid atau sudah kedaluwarsa.');
      }
      if (maxUses > 0 && uses >= maxUses) {
        throw new HttpsError('resource-exhausted', 'Batas pemakaian kode undangan sudah tercapai.');
      }
      targetWorkspaceId = typeof inv.workspaceId === 'string' ? inv.workspaceId : '';
    } else if (isValidPinForAttempt(inviteCode)) {
      // Kompatibilitas mundur: workspace legacy memakai ID PIN 6/8 digit langsung.
      targetWorkspaceId = inviteCode;
    }

    if (!targetWorkspaceId) {
      throw new HttpsError('not-found', 'Kode undangan tidak valid atau sudah kedaluwarsa.');
    }

    const familyRef = db.collection('families').doc(targetWorkspaceId);
    const membersRef = familyRef.collection('members');
    const reqRef = familyRef.collection('joinRequests').doc(uid);

    const [famSnap, membersSnap, existingReqSnap] = await Promise.all([
      tx.get(familyRef),
      tx.get(membersRef),
      tx.get(reqRef),
    ]);

    if (!famSnap.exists) {
      throw new HttpsError('not-found', 'Kode undangan tidak valid atau sudah kedaluwarsa.');
    }
    if (membersSnap.docs.some((d) => d.id === uid)) {
      throw new HttpsError('failed-precondition', 'Anda sudah menjadi anggota workspace ini.');
    }
    if (existingReqSnap.exists) {
      throw new HttpsError('already-exists', 'Permintaan bergabung masih menunggu persetujuan.');
    }

    const famData = famSnap.data() || {};
    const plan = famData.plan === PLAN_PRO ? PLAN_PRO : PLAN_FREE;
    const limit = plan === PLAN_PRO ? LIMIT_PRO : LIMIT_FREE;
    if (membersSnap.size >= limit) {
      throw new HttpsError('resource-exhausted', 'Workspace sudah penuh.');
    }
    workspaceName = String(famData.name || '');

    const joinReqDoc = {
      uid: uid,
      name: reqName,
      email: reqEmail,
      requestedAt: now,
    };
    if (reqPhotoUrl) joinReqDoc.photoUrl = reqPhotoUrl;
    if (reqFcmToken) joinReqDoc.fcmToken = reqFcmToken;
    if (resolvedViaInvite) joinReqDoc.inviteCode = inviteCode;

    tx.set(reqRef, joinReqDoc);
  });

  return { ok: true, workspaceName: workspaceName };
});

/**
 * FASE 2.1: rotateWorkspaceInvite — owner mencabut kode undangan aktif lama
 * (`revoked: true`) dan menerbitkan kode undangan baru dengan TTL baru.
 */
exports.rotateWorkspaceInvite = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk merotasi kode undangan.');
  }
  const data = request.data || {};
  const workspaceId = String(data.workspaceId || '').trim();
  if (!workspaceId) {
    throw new HttpsError('invalid-argument', 'workspaceId wajib diisi.');
  }
  const ttlHoursRaw = Number(data.ttlHours);
  const ttlHours = Number.isFinite(ttlHoursRaw)
    ? Math.min(INVITE_MAX_TTL_HOURS, Math.max(INVITE_MIN_TTL_HOURS, Math.round(ttlHoursRaw)))
    : INVITE_DEFAULT_TTL_HOURS;
  const maxUsesRaw = Number(data.maxUses);
  const maxUses = Number.isInteger(maxUsesRaw) && maxUsesRaw >= 0 && maxUsesRaw <= 100
    ? maxUsesRaw
    : 0;

  const uid = request.auth.uid;
  const db = admin.firestore();
  const familyRef = db.collection('families').doc(workspaceId);
  const now = Date.now();
  const expiresAtDate = new Date(now + ttlHours * 3_600_000);
  const expiresAt = admin.firestore.Timestamp.fromDate(expiresAtDate);

  let nextCode = '';
  await db.runTransaction(async (tx) => {
    const [famSnap, myMemberSnap] = await Promise.all([
      tx.get(familyRef),
      tx.get(familyRef.collection('members').doc(uid)),
    ]);
    if (!famSnap.exists) {
      throw new HttpsError('failed-precondition', 'Workspace tidak ditemukan.');
    }
    if (!myMemberSnap.exists || (myMemberSnap.data() || {}).role !== 'owner') {
      throw new HttpsError('permission-denied', 'Hanya pemilik workspace yang bisa merotasi kode undangan.');
    }

    const oldCode = typeof (famSnap.data() || {}).activeInviteCode === 'string'
      ? (famSnap.data() || {}).activeInviteCode.trim().toUpperCase()
      : '';
    const oldInviteRef = oldCode ? db.collection('invites').doc(oldCode) : null;
    const oldInviteSnap = oldInviteRef ? await tx.get(oldInviteRef) : null;

    let candidate = '';
    for (let attempt = 0; attempt < 5; attempt++) {
      const code = generateRandomInviteCode();
      if (code === oldCode) continue;
      const invSnap = await tx.get(db.collection('invites').doc(code));
      if (!invSnap.exists) {
        candidate = code;
        break;
      }
    }
    if (!candidate) {
      throw new HttpsError('aborted', 'Gagal menghasilkan kode undangan baru. Coba lagi.');
    }
    nextCode = candidate;

    if (oldInviteRef && oldInviteSnap && oldInviteSnap.exists) {
      tx.set(oldInviteRef, {
        revoked: true,
        revokedAt: admin.firestore.FieldValue.serverTimestamp(),
      }, { merge: true });
    }
    tx.set(db.collection('invites').doc(nextCode), {
      workspaceId: workspaceId,
      createdBy: uid,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
      expiresAt: expiresAt,
      expireAt: expiresAt,
      maxUses: maxUses,
      uses: 0,
      revoked: false,
    });
    tx.update(familyRef, { activeInviteCode: nextCode });
  });

  return {
    inviteCode: nextCode,
    expiresAt: expiresAtDate.getTime(),
  };
});

// ============================================================================
// FASE 2.3 / PRODUKSI — VERIFIKASI PLAY BILLING (server-authoritative)
// ============================================================================
// Konfigurasi via environment variable Functions (TIDAK dikompilasi ke APK):
//   GOOGLE_PLAY_SERVICE_ACCOUNT_JSON = JSON service account Play Console
//     (perlu izin Android Publisher API / financial reports view)
//   PLAY_PACKAGE_NAME = default 'com.startupmini.nyachat'
//   PLAY_PRO_PRODUCT_ID = default 'nyachat_pro_monthly' (HARUS sama dengan
//     BuildConfig.PLAY_PRO_PRODUCT_ID di app)
// Tanpa konfigurasi lengkap, callable FAIL CLOSED (failed-precondition).

const PLAY_ACTIVE_STATES = new Set([
  'SUBSCRIPTION_STATE_ACTIVE',
  'SUBSCRIPTION_STATE_IN_GRACE_PERIOD',
  'SUBSCRIPTION_STATE_CANCELED',
]);

function playConfig() {
  return {
    packageName: String(process.env.PLAY_PACKAGE_NAME || 'com.startupmini.nyachat').trim(),
    proProductId: String(process.env.PLAY_PRO_PRODUCT_ID || 'nyachat_pro_monthly').trim(),
  };
}

function parsePlayServiceAccount(raw) {
  if (typeof raw !== 'string' || !raw.trim()) return null;
  try {
    const o = JSON.parse(raw);
    if (typeof o.client_email !== 'string' || !o.client_email.includes('@')) return null;
    if (typeof o.private_key !== 'string' || !o.private_key.includes('PRIVATE KEY')) return null;
    return { clientEmail: o.client_email, privateKey: o.private_key };
  } catch (e) {
    return null;
  }
}

function base64UrlEncode(input) {
  return Buffer.from(input).toString('base64')
    .replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_');
}

/** Bentuk JWT assertion service account untuk OAuth2 token Google (murni, teruji). */
function buildPlayJwtAssertion(serviceAccount, nowSec = Math.floor(Date.now() / 1000)) {
  const header = base64UrlEncode(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const payload = base64UrlEncode(JSON.stringify({
    iss: serviceAccount.clientEmail,
    scope: 'https://www.googleapis.com/auth/androidpublisher',
    aud: 'https://oauth2.googleapis.com/token',
    iat: nowSec,
    exp: nowSec + 3600,
  }));
  const signingInput = `${header}.${payload}`;
  const signer = crypto.createSign('RSA-SHA256');
  signer.update(signingInput);
  signer.end();
  const signature = signer.sign(serviceAccount.privateKey).toString('base64')
    .replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_');
  return `${signingInput}.${signature}`;
}

async function getPlayAccessToken(serviceAccount) {
  const assertion = buildPlayJwtAssertion(serviceAccount);
  const resp = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: `grant_type=${encodeURIComponent('urn:ietf:params:oauth:grant-type:jwt-bearer')}&assertion=${encodeURIComponent(assertion)}`,
  });
  if (!resp.ok) throw new Error(`oauth ${resp.status}`);
  const body = await resp.json();
  if (!body || typeof body.access_token !== 'string' || !body.access_token) {
    throw new Error('oauth tanpa access_token');
  }
  return body.access_token;
}

/**
 * Evaluasi entitlement dari respons Purchases.Subscriptionsv2 (murni, teruji).
 * Aktif bila status aktif (ACTIVE/IN_GRACE_PERIOD/CANCELED masih berjalan)
 * DAN ada lineItem untuk produk yang diminta dengan expiryTime > nowMs.
 */
function playSubscriptionEntitlement(purchase, expectedProductId, nowMs = Date.now(), expectedPackageName = '') {
  if (!purchase || typeof purchase !== 'object') return { active: false, expiresAt: null };
  if (expectedPackageName && typeof purchase.packageName === 'string' &&
      purchase.packageName && purchase.packageName !== expectedPackageName) {
    return { active: false, expiresAt: null };
  }
  const state = String(purchase.subscriptionState || '');
  if (state && !PLAY_ACTIVE_STATES.has(state)) return { active: false, expiresAt: null };
  const items = Array.isArray(purchase.lineItems) ? purchase.lineItems : [];
  let expiresAt = null;
  for (const item of items) {
    if (!item || String(item.productId || '') !== expectedProductId) continue;
    const exp = Date.parse(item.expiryTime || '');
    if (!Number.isFinite(exp) || exp <= nowMs) continue;
    if (expiresAt === null || exp > expiresAt) expiresAt = exp;
  }
  return expiresAt !== null ? { active: true, expiresAt } : { active: false, expiresAt: null };
}

/**
 * FASE BILLING: verifikasi pembelian langganan Pro dari Google Play, tulis
 * `purchases/{sha256(token)}` (anti-replay lintas akun) + `entitlements/{uid}`.
 * Klien lalu memanggil `setWorkspacePlan` (owner) untuk mengaktifkan plan.
 */
exports.verifyPlayPurchase = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk memverifikasi pembelian.');
  }
  const data = request.data || {};
  const cfg = playConfig();
  const productId = String(data.productId || '').trim();
  const purchaseToken = String(data.purchaseToken || '').trim();
  if (!productId || !purchaseToken) {
    throw new HttpsError('invalid-argument', 'Data pembelian tidak lengkap.');
  }
  if (productId !== cfg.proProductId) {
    throw new HttpsError('invalid-argument', 'Produk tidak valid.');
  }
  if (purchaseToken.length > 4096) {
    throw new HttpsError('invalid-argument', 'Token pembelian tidak valid.');
  }
  const sa = parsePlayServiceAccount(process.env.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON || '');
  if (!sa) {
    logger.warn('verifyPlayPurchase: GOOGLE_PLAY_SERVICE_ACCOUNT_JSON belum dikonfigurasi');
    throw new HttpsError('failed-precondition', 'Verifikasi Play Billing belum dikonfigurasi.');
  }
  const uid = request.auth.uid;
  const db = admin.firestore();
  const tokenHash = crypto.createHash('sha256').update(purchaseToken).digest('hex');
  const purchaseRef = db.collection('purchases').doc(tokenHash);
  const existing = await purchaseRef.get().catch(() => null);
  if (existing && existing.exists && (existing.data() || {}).uid !== uid) {
    throw new HttpsError('permission-denied', 'Pembelian sudah terikat ke akun lain.');
  }
  let accessToken;
  try {
    accessToken = await getPlayAccessToken(sa);
  } catch (e) {
    logger.warn('verifyPlayPurchase oauth gagal code=' + errDetail(e));
    throw new HttpsError('failed-precondition', 'Gagal memverifikasi pembelian.');
  }
  const url = 'https://androidpublisher.googleapis.com/androidpublisher/v3/applications/' +
    encodeURIComponent(cfg.packageName) + '/purchases/subscriptionsv2/tokens/' +
    encodeURIComponent(purchaseToken);
  let resp;
  try {
    resp = await fetch(url, { headers: { Authorization: `Bearer ${accessToken}` } });
  } catch (e) {
    logger.warn('verifyPlayPurchase fetch gagal code=' + errDetail(e));
    throw new HttpsError('failed-precondition', 'Gagal memverifikasi pembelian.');
  }
  if (!resp.ok) {
    logger.warn('verifyPlayPurchase api status=' + resp.status);
    throw new HttpsError('failed-precondition', 'Pembelian tidak valid.');
  }
  const body = await resp.json().catch(() => null);
  const now = Date.now();
  const ent = playSubscriptionEntitlement(body, productId, now, cfg.packageName);
  if (!ent.active) {
    throw new HttpsError('failed-precondition', 'Langganan tidak aktif.');
  }
  const purchaseData = { uid, productId, tokenHash, verifiedAt: now, expiresAt: ent.expiresAt };
  const entitlementData = {
    active: true,
    plan: PLAN_PRO,
    productId,
    expiresAt: ent.expiresAt,
    updatedAt: now,
    source: 'play',
  };
  try {
    await db.runTransaction(async (tx) => {
      const snap = await tx.get(purchaseRef);
      if (snap.exists && (snap.data() || {}).uid !== uid) {
        throw new HttpsError('permission-denied', 'Pembelian sudah terikat ke akun lain.');
      }
      tx.set(purchaseRef, purchaseData, { merge: true });
      tx.set(db.collection('entitlements').doc(uid), entitlementData, { merge: true });
    });
  } catch (e) {
    if (e instanceof HttpsError) throw e;
    logger.warn('verifyPlayPurchase simpan gagal code=' + errDetail(e));
    throw new HttpsError('failed-precondition', 'Gagal menyimpan entitlement.');
  }
  return { ok: true, plan: PLAN_PRO, expiresAt: ent.expiresAt };
});

/**
 * setWorkspacePlan — satu-satunya jalan mengubah plan workspace. Klien TIDAK
 * boleh menulis field `plan` sendiri (rules ditutup).
 *
 * CATATAN PENTING: entitlement `entitlements/{uid}` (field `active: true` &
 * `plan`) HANYA diberikan oleh backend Play Billing / admin — mekanisme
 * verifikasi pembelian BELUM diimplementasikan di sini. Endpoint ini sengaja
 * FAIL CLOSED: tanpa entitlement yang cocok, permintaan ditolak dengan
 * pesan generik (tidak membocorkan detail akun/plan).
 */
exports.setWorkspacePlan = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk mengubah paket.');
  }
  const data = request.data || {};
  const familyId = String(data.familyId || '');
  const plan = String(data.plan || '');
  if (!familyId) {
    throw new HttpsError('invalid-argument', 'familyId wajib diisi.');
  }
  if (plan !== PLAN_FREE && plan !== PLAN_PRO) {
    throw new HttpsError('invalid-argument', 'Paket tidak valid.');
  }
  const uid = request.auth.uid;
  const db = admin.firestore();
  const familyRef = db.collection('families').doc(familyId);

  // Cek owner lebih dulu, sebelum entitlement (fail closed, hemat baca).
  const memberSnap = await familyRef.collection('members').doc(uid).get();
  if (!memberSnap.exists || (memberSnap.data() || {}).role !== 'owner') {
    throw new HttpsError('permission-denied', 'Hanya pemilik workspace yang bisa mengubah paket.');
  }

  // Turun ke FREE selalu diizinkan (tidak ada risiko monetisasi & mencegah
  // user terjebak di plan yang tidak bisa diubah). Hanya naik ke PRO yang
  // membutuhkan entitlement terverifikasi.
  if (plan === PLAN_PRO) {
    const entSnap = await db.collection('entitlements').doc(uid).get();
    const ent = entSnap.exists ? (entSnap.data() || {}) : {};
    if (ent.active !== true || ent.plan !== PLAN_PRO) {
      throw new HttpsError('permission-denied', 'Paket tidak tersedia untuk akun ini.');
    }
  }

  try {
    await familyRef.update({ plan: plan });
  } catch (e) {
    logger.warn('setWorkspacePlan gagal update code=' + errDetail(e));
    throw new HttpsError('failed-precondition', 'Workspace tidak ditemukan.');
  }
  return { ok: true };
});

/**
 * approveJoinAtomic — terima anggota dalam SATU transaksi: cek owner, cek
 * kapasitas plan, tulis doc member, hapus join request. Mencegah race yang
 * dulu bisa membuat workspace melebihi kuota (free=2 / pro=6).
 */
exports.approveJoinAtomic = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk menyetujui anggota.');
  }
  const data = request.data || {};
  const familyId = String(data.familyId || '');
  const requestUid = String(data.requestUid || '');
  if (!familyId || !requestUid) {
    throw new HttpsError('invalid-argument', 'Data tidak lengkap.');
  }
  const uid = request.auth.uid;
  const db = admin.firestore();
  const familyRef = db.collection('families').doc(familyId);
  const membersRef = familyRef.collection('members');
  const requestRef = familyRef.collection('joinRequests').doc(requestUid);

  await db.runTransaction(async (tx) => {
    const mySnap = await tx.get(membersRef.doc(uid));
    if (!mySnap.exists || (mySnap.data() || {}).role !== 'owner') {
      throw new HttpsError('permission-denied', 'Hanya pemilik workspace yang bisa menyetujui.');
    }
    // AggregateQuery (.count()) tidak didukung di Transaction.get() pada Admin
    // SDK — pakai tx.get(collection).size (anggota maks 6, biaya terukur).
    const [famSnap, membersSnap, reqSnap] = await Promise.all([
      tx.get(familyRef),
      tx.get(membersRef),
      tx.get(requestRef),
    ]);
    if (!famSnap.exists) {
      throw new HttpsError('failed-precondition', 'Workspace tidak ditemukan.');
    }
    if (!reqSnap.exists) {
      throw new HttpsError('failed-precondition', 'Permintaan tidak ditemukan.');
    }
    const req = reqSnap.data() || {};
    const reqInviteCode = typeof req.inviteCode === 'string' ? req.inviteCode.trim().toUpperCase() : '';
    const inviteRef = reqInviteCode ? db.collection('invites').doc(reqInviteCode) : null;
    const inviteSnap = inviteRef ? await tx.get(inviteRef) : null;

    if (membersSnap.docs.some((d) => d.id === requestUid)) {
      throw new HttpsError('failed-precondition', 'Pengguna sudah menjadi anggota.');
    }
    const plan = (famSnap.data() || {}).plan === PLAN_PRO ? PLAN_PRO : PLAN_FREE;
    const limit = plan === PLAN_PRO ? LIMIT_PRO : LIMIT_FREE;
    if (membersSnap.size >= limit) {
      throw new HttpsError('resource-exhausted', 'Workspace sudah penuh.');
    }
    const member = {
      uid: requestUid,
      name: String(req.name || ''),
      email: String(req.email || ''),
      // Audit: samakan kontrak member doc dengan jalur approve lama — UI
      // membaca label/addedAt/photoUrl.
      label: String(req.name || ''),
      addedAt: admin.firestore.FieldValue.serverTimestamp(),
      role: 'member',
      joinedAt: admin.firestore.FieldValue.serverTimestamp(),
    };
    if (typeof req.photoUrl === 'string' && req.photoUrl.length > 0) {
      member.photoUrl = req.photoUrl;
    }
    if (typeof req.fcmToken === 'string' && req.fcmToken.length > 0) {
      member.fcmToken = req.fcmToken;
    }
    tx.set(membersRef.doc(requestUid), member);
    tx.delete(requestRef);
    if (inviteSnap && inviteSnap.exists) {
      const currentUses = Number((inviteSnap.data() || {}).uses || 0);
      tx.set(inviteRef, { uses: currentUses + 1 }, { merge: true });
    }
  });
  return { ok: true };
});

/**
 * leaveWorkspaceAtomic — keluar workspace secara atomik. Owner terakhir tidak
 * boleh keluar (harus ada minimal 1 owner lain) supaya workspace tak yatim.
 */
exports.leaveWorkspaceAtomic = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError('unauthenticated', 'Harus login untuk keluar workspace.');
  }
  const data = request.data || {};
  const familyId = String(data.familyId || '');
  if (!familyId) {
    throw new HttpsError('invalid-argument', 'familyId wajib diisi.');
  }
  const uid = request.auth.uid;
  const db = admin.firestore();
  const membersRef = db.collection('families').doc(familyId).collection('members');

  await db.runTransaction(async (tx) => {
    const mySnap = await tx.get(membersRef.doc(uid));
    if (!mySnap.exists) {
      throw new HttpsError('failed-precondition', 'Anda bukan anggota workspace ini.');
    }
    if ((mySnap.data() || {}).role === 'owner') {
      const ownersSnap = await tx.get(membersRef.where('role', '==', 'owner'));
      const otherOwners = ownersSnap.docs.filter((d) => d.id !== uid).length;
      if (otherOwners < 1) {
        throw new HttpsError('failed-precondition', 'Tidak bisa keluar: Anda satu-satunya pemilik workspace.');
      }
    }
    tx.delete(membersRef.doc(uid));
  });
  return { ok: true };
});

/**
 * cleanupDeletedFamily — pembersihan rekursif sisi server ketika dokumen
 * workspace (`families/{familyId}`) dihapus (mis. "Keluar & Hapus Data").
 * Menjamin subkoleksi (`messages`, `deliveries`, `receipts` yg read-only/append-only
 * bagi klien, `transactions`, `members`, `joinRequests`, `e2ee`, `e2eeKeys`),
 * file terenkripsi di Storage, dan `pinClaims/{familyId}` ikut bersih tuntas
 * tanpa tergantung urutan hapus di klien atau batas 500 batch.
 */
exports.cleanupDeletedFamily = onDocumentDeleted(
  'families/{familyId}',
  async (event) => {
    const familyId = event.params.familyId;
    const db = admin.firestore();
    const familyRef = db.collection('families').doc(familyId);

    await db.recursiveDelete(familyRef)
      .catch((err) => logger.warn('cleanupDeletedFamily recursiveDelete gagal code=' + errDetail(err)));

    await db.collection('pinClaims').doc(familyId).delete()
      .catch((err) => logger.warn('cleanupDeletedFamily hapus pinClaim gagal code=' + errDetail(err)));

    const invitesSnap = await db.collection('invites').where('workspaceId', '==', familyId).get()
      .catch(() => null);
    if (invitesSnap && !invitesSnap.empty) {
      for (let i = 0; i < invitesSnap.docs.length; i += 500) {
        const batch = db.batch();
        invitesSnap.docs.slice(i, i + 500).forEach((d) => batch.delete(d.ref));
        await batch.commit()
          .catch((err) => logger.warn('cleanupDeletedFamily hapus invites gagal code=' + errDetail(err)));
      }
    }

    await admin.storage().bucket().deleteFiles({
      prefix: `families/${familyId}/`,
      force: true,
    }).catch((err) => {
      if (err && Number(err.code) !== 404) {
        logger.warn('cleanupDeletedFamily hapus Storage gagal code=' + errDetail(err));
      }
    });
  }
);

/**
 * cleanupOnMemberRemoved — saat anggota dikeluarkan atau keluar workspace:
 *  1) Hapus dokumen `devices` dan `e2eeKeys` milik uid tersebut agar perangkatnya
 *     tidak lagi menerima wrap/pesan berikutnya dan tidak menyimpan wrap usang.
 *  2) Evaluasi ulang `receipts` yang mungkin sudah dibaca semua anggota aktif
 *     tersisa. Riwayat pesan E2EE TIDAK dihapus (persisten untuk anggota yang
 *     tersisa; uid yang keluar sudah kehilangan akses via rules).
 */
exports.cleanupOnMemberRemoved = onDocumentDeleted(
  'families/{familyId}/members/{uid}',
  async (event) => {
    const familyId = event.params.familyId;
    const removedUid = event.params.uid;
    const db = admin.firestore();
    const familyRef = db.collection('families').doc(familyId);

    const [familySnap, removedDevicesSnap, removedKeysSnap] = await Promise.all([
      familyRef.get(),
      familyRef.collection('devices').where('uid', '==', removedUid).get(),
      familyRef.collection('e2eeKeys').where('uid', '==', removedUid).get(),
    ]);

    if (familySnap.exists) {
      const cleanupRefs = [
        ...removedDevicesSnap.docs.map((d) => d.ref),
        ...removedKeysSnap.docs.map((d) => d.ref),
      ];
      const legacyKeyRef = familyRef.collection('e2eeKeys').doc(removedUid);
      if (!removedKeysSnap.docs.some((d) => d.id === removedUid)) {
        const legacyKeySnap = await legacyKeyRef.get().catch(() => null);
        if (legacyKeySnap && legacyKeySnap.exists) {
          cleanupRefs.push(legacyKeyRef);
        }
      }
      for (let i = 0; i < cleanupRefs.length; i += 500) {
        const batch = db.batch();
        cleanupRefs.slice(i, i + 500).forEach((r) => batch.delete(r));
        await batch.commit()
          .catch((err) => logger.warn('cleanupOnMemberRemoved hapus device/key gagal code=' + errDetail(err)));
      }
    }

    // Riwayat pesan + marker receipts dibiarkan persisten (r1.8): anggota yang
    // tersisa masih membutuhkannya, dan uid yang keluar tidak lagi lolos
    // firestore.rules.
  }
);

// Non-enumerable test hook: tidak muncul di Object.keys(exports) saat Firebase
// deploy, tetapi bisa dipakai oleh node:test unit suite.
Object.defineProperty(exports, '__testables', {
  enumerable: false,
  value: {
    errDetail,
    readSecret,
    callOpenRouter,
    callGemini,
    allowCallDurable,
    tokenOf,
    toMillisOrNull,
    sendMulticastAndCleanup,
    isValidPin,
    isValidPinForAttempt,
    generateRandomInviteCode,
    recordPinAttempt,
    PERMANENT_FCM_TOKEN_ERRORS,
    GEMINI_MODELS,
    FREE_MODELS,
    PIN_ATTEMPT_GRACE_COUNT,
    PIN_ATTEMPT_SHORT_COOLDOWN_MS,
    PIN_ATTEMPT_COOLDOWN_MS,
    PIN_ATTEMPT_MAX,
    parsePlayServiceAccount,
    buildPlayJwtAssertion,
    playSubscriptionEntitlement,
    playConfig,
  },
});
