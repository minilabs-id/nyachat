import {
  CATEGORIES,
  DEFAULT_SUGGESTIONS,
  EXPENSE_CATEGORIES,
  INCOME_CATEGORIES,
  TRANSACTION_TYPES,
} from '../constants/nyachat';
import type {
  AiChatParseResult,
  AiTransaction,
  ChatMessage,
  FinancialTransaction,
  TransactionType,
} from '../types/models';
import { formatGroupedNumber, formatRupiah } from '../utils/currency';
import {
  computeFinancialInsights,
  describeInsightsForPrompt,
  groupTransactionsByMonth,
  topExpenseCategoryForMonth,
  trendText,
} from './analytics';
import {
  cleanSuggestionDescription,
  countAmounts,
  extractAmountFromText,
  offlineHeuristicParse,
  shouldHeuristicBackup,
} from './offlineParser';

const FREE_OPENROUTER_MODELS = [
  'google/gemma-4-31b-it:free',
  'google/gemma-4-26b-a4b-it:free',
  'openai/gpt-oss-20b:free',
  'nvidia/nemotron-3-ultra-550b-a55b:free',
  'inclusionai/ling-3.0-tiny:free',
  'poolside/laguna-xs-2.1:free',
  'openrouter/free',
];

const GEMINI_MODEL = 'gemini-2.5-flash';
const AI_CALL_TIMEOUT_MS = 60_000;

export const OFFLINE_REPORT_NOTICE =
  'Mode AI sedang offline — laporan ini dihitung dari data lokal.';
export const OFFLINE_REPLY_MARKER = 'mode AI sedang offline';

export function isOfflineFallbackReply(text: string): boolean {
  const lower = text.toLowerCase();
  return (
    lower.includes(OFFLINE_REPLY_MARKER.toLowerCase()) ||
    lower.includes(OFFLINE_REPORT_NOTICE.toLowerCase())
  );
}

export function isAiAvailable(geminiKey: string, openRouterKey: string): boolean {
  return openRouterKey.trim().length > 0 || geminiKey.trim().length > 0;
}

function sanitizeSuggestion(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  const amount = extractAmountFromText(trimmed.toLowerCase());
  const desc = cleanSuggestionDescription(trimmed);
  if (amount !== null && desc) return `${desc} ${formatGroupedNumber(amount)}`;
  if (amount !== null) return formatGroupedNumber(amount);
  return trimmed;
}

export function buildOfflineSuggestions(transactions: FinancialTransaction[]): string[] {
  const expenses = [...transactions]
    .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
    .sort((a, b) => b.timestamp - a.timestamp);
  const seen = new Set<string>();
  const out: string[] = [];
  for (const t of expenses) {
    const desc = cleanSuggestionDescription(t.description);
    const amt = formatGroupedNumber(t.amount);
    const label = desc ? `${desc} ${amt}` : amt;
    if (!seen.has(label)) {
      seen.add(label);
      out.push(label);
    }
    if (out.length >= 4) break;
  }
  return out.length > 0 ? out : DEFAULT_SUGGESTIONS;
}

async function fetchWithTimeout(
  url: string,
  options: RequestInit,
  timeoutMs = 25_000,
  outerSignal?: AbortSignal
): Promise<Response> {
  const controller = new AbortController();
  const onOuterAbort = () => controller.abort();
  if (outerSignal?.aborted) {
    controller.abort();
  } else {
    outerSignal?.addEventListener('abort', onOuterAbort, { once: true });
  }
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...options, signal: controller.signal });
  } finally {
    clearTimeout(timer);
    outerSignal?.removeEventListener('abort', onOuterAbort);
  }
}

function extractOpenRouterText(data: unknown): string | null {
  if (!data || typeof data !== 'object') return null;
  const choices = (data as { choices?: Array<{ message?: { content?: unknown } }> }).choices;
  const content = choices?.[0]?.message?.content;
  if (typeof content === 'string') return content.trim() || null;
  if (Array.isArray(content)) {
    const text = content
      .map((part) => {
        if (typeof part === 'string') return part;
        if (part && typeof part === 'object' && 'text' in part) {
          return String((part as { text?: unknown }).text ?? '');
        }
        return '';
      })
      .join('')
      .trim();
    return text || null;
  }
  return null;
}

async function callOpenRouter(
  apiKey: string,
  prompt: string,
  imageDataUrl?: string,
  outerSignal?: AbortSignal
): Promise<string | null> {
  const key = apiKey.trim();
  if (!key) return null;

  const content = imageDataUrl
    ? [
        { type: 'text', text: prompt },
        { type: 'image_url', image_url: { url: imageDataUrl } },
      ]
    : prompt;

  for (const model of FREE_OPENROUTER_MODELS) {
    if (outerSignal?.aborted) return null;
    try {
      const res = await fetchWithTimeout(
        'https://openrouter.ai/api/v1/chat/completions',
        {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${key}`,
            'Content-Type': 'application/json',
          },
          body: JSON.stringify({
            model,
            messages: [{ role: 'user', content }],
            temperature: 0.2,
          }),
        },
        20_000,
        outerSignal
      );
      if (!res.ok) continue;
      const data: unknown = await res.json();
      const text = extractOpenRouterText(data);
      if (text) return text;
    } catch {
      if (outerSignal?.aborted) return null;
      // rotate to next free model
    }
  }
  return null;
}

function extractBase64FromDataUrl(dataUrl: string): { mimeType: string; data: string } | null {
  const match = dataUrl.match(/^data:([^;]+);base64,(.+)$/);
  if (!match) return null;
  return { mimeType: match[1], data: match[2] };
}

async function callGemini(
  apiKey: string,
  prompt: string,
  imageDataUrl?: string,
  outerSignal?: AbortSignal
): Promise<string | null> {
  const key = apiKey.trim();
  if (!key || outerSignal?.aborted) return null;

  const parts: Array<Record<string, unknown>> = [{ text: prompt }];
  if (imageDataUrl) {
    const parsed = extractBase64FromDataUrl(imageDataUrl);
    if (parsed) {
      parts.push({
        inline_data: {
          mime_type: parsed.mimeType,
          data: parsed.data,
        },
      });
    }
  }

  const res = await fetchWithTimeout(
    `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'x-goog-api-key': key,
      },
      body: JSON.stringify({
        contents: [{ parts }],
        generationConfig: { temperature: 0.2 },
      }),
    },
    25_000,
    outerSignal
  );
  if (!res.ok) throw new Error(`Gemini HTTP ${res.status}`);
  const data = (await res.json()) as {
    candidates?: Array<{ content?: { parts?: Array<{ text?: string }> } }>;
  };
  return data.candidates?.[0]?.content?.parts?.[0]?.text?.trim() || null;
}

async function runAiCascade(
  prompt: string,
  geminiKey: string,
  openRouterKey: string,
  imageDataUrl?: string
): Promise<string | null> {
  if (!isAiAvailable(geminiKey, openRouterKey)) return null;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), AI_CALL_TIMEOUT_MS);
  try {
    if (openRouterKey.trim()) {
      const orText = await callOpenRouter(openRouterKey, prompt, imageDataUrl, controller.signal);
      if (orText) return orText;
    }
    if (geminiKey.trim() && !controller.signal.aborted) {
      try {
        const gemText = await callGemini(geminiKey, prompt, imageDataUrl, controller.signal);
        if (gemText) return gemText;
      } catch {
        // fall through to offline
      }
    }
    return null;
  } finally {
    clearTimeout(timer);
  }
}

function categoryListForPrompt(): string {
  return `PENGELUARAN:\n- ${EXPENSE_CATEGORIES.join('\n- ')}\n\nPEMASUKAN:\n- ${INCOME_CATEGORIES.join('\n- ')}`;
}

function contextBlock(recentContext: ChatMessage[]): string {
  const nonEmpty = recentContext.filter((m) => m.messageText.trim().length > 0).slice(-6);
  if (nonEmpty.length === 0) return '— (riwayat kosong)';
  return nonEmpty.map((m) => `${m.sender}: ${m.messageText.slice(0, 120)}`).join('\n');
}

function normalizeCategory(type: TransactionType, raw: string): string {
  const valid = type === TRANSACTION_TYPES.INCOME ? INCOME_CATEGORIES : EXPENSE_CATEGORIES;
  const fallback = type === TRANSACTION_TYPES.INCOME ? CATEGORIES.SALARY : CATEGORIES.MISC;
  if (!raw.trim()) return fallback;
  return (
    valid.find((c) => c === raw) ??
    valid.find((c) => c.toLowerCase() === raw.trim().toLowerCase()) ??
    fallback
  );
}

function parseAiAmount(value: unknown): number | null {
  if (typeof value === 'number') return Number.isFinite(value) && value > 0 ? value : null;
  if (typeof value === 'string') {
    const cleaned = value.replace(/rp\.?\s*/gi, '').trim();
    if (!cleaned) return null;
    const amt = extractAmountFromText(`x ${cleaned}`.toLowerCase());
    return amt && amt > 0 ? amt : null;
  }
  return null;
}

function parseDateString(dateStr: string): number | null {
  if (!dateStr.trim()) return null;
  const m = dateStr.trim().match(/^(\d{4})-(\d{2})-(\d{2})$/);
  if (!m) return null;
  const d = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]), 12, 0, 0);
  return Number.isNaN(d.getTime()) ? null : d.getTime();
}

function extractJsonSubstring(rawText: string, opener: '{' | '['): string {
  const withoutThink = rawText.replace(/<think>[\s\S]*?<\/think>/gi, '');
  const cleaned = withoutThink.replace(/```json/gi, '').replace(/```/g, '').trim();
  const closer = opener === '{' ? '}' : ']';
  const start = cleaned.indexOf(opener);
  const end = cleaned.lastIndexOf(closer);
  if (start !== -1 && end > start) {
    return cleaned.slice(start, end + 1);
  }
  return cleaned;
}

function parseJsonResponse(rawText: string, originalText: string): AiChatParseResult | null {
  try {
    const json = JSON.parse(extractJsonSubstring(rawText, '{')) as Record<string, unknown>;
    if (!json.containsTransaction) {
      return {
        containsTransaction: false,
        aiReply: String(json.aiReply || 'Pesan tercatat dalam obrolan.'),
        transactions: [],
      };
    }

    const txList: AiTransaction[] = [];
    if (Array.isArray(json.transactions)) {
      for (const item of json.transactions) {
        if (!item || typeof item !== 'object') continue;
        const o = item as Record<string, unknown>;
        const amount = parseAiAmount(o.amount);
        if (!amount || amount <= 0) continue;
        const type: TransactionType =
          o.type === TRANSACTION_TYPES.INCOME
            ? TRANSACTION_TYPES.INCOME
            : TRANSACTION_TYPES.EXPENSE;
        txList.push({
          type,
          category: normalizeCategory(type, String(o.category || '')),
          amount,
          description: String(o.description || originalText),
          timestamp: parseDateString(String(o.date || '')),
        });
      }
    }

    if (txList.length > 0) {
      const total = txList.reduce((s, t) => s + t.amount, 0);
      return {
        containsTransaction: true,
        type: txList[0].type,
        category: txList[0].category,
        amount: total,
        description: txList[0].description,
        aiReply:
          String(json.aiReply || '').trim() ||
          `${txList.length} transaksi dicatat: ${txList
            .slice(0, 3)
            .map((t) => `Rp ${formatGroupedNumber(t.amount)} (${t.category})`)
            .join(' + ')}.`,
        detectedBy: 'AI',
        transactions: txList,
      };
    }

    const singleAmt = parseAiAmount(json.amount);
    if (!singleAmt || singleAmt <= 0) {
      return {
        containsTransaction: false,
        aiReply: String(json.aiReply || 'Tidak ada transaksi dicatat.'),
        transactions: [],
      };
    }

    const type: TransactionType =
      json.type === TRANSACTION_TYPES.INCOME
        ? TRANSACTION_TYPES.INCOME
        : TRANSACTION_TYPES.EXPENSE;
    return {
      containsTransaction: true,
      type,
      category: normalizeCategory(type, String(json.category || '')),
      amount: singleAmt,
      description: String(json.description || originalText),
      aiReply: String(json.aiReply || 'Pesan telah dicatat sebagai transaksi.'),
      detectedBy: 'AI',
      transactions: [
        {
          type,
          category: normalizeCategory(type, String(json.category || '')),
          amount: singleAmt,
          description: String(json.description || originalText),
          timestamp: null,
        },
      ],
    };
  } catch {
    return null;
  }
}

function mergeAiWithHeuristic(
  ai: AiChatParseResult,
  heuristic: AiChatParseResult
): AiChatParseResult {
  if (!ai.containsTransaction || heuristic.transactions.length === 0) return ai;
  const existing = ai.transactions;
  const additions = heuristic.transactions.filter(
    (h) => !existing.some((e) => e.type === h.type && Math.abs(e.amount - h.amount) < 0.5)
  );
  if (additions.length === 0) return ai;
  const merged = [...existing, ...additions];
  return {
    ...ai,
    transactions: merged,
    amount: merged.reduce((s, t) => s + t.amount, 0),
  };
}

export async function parseChatMessageWithAi(
  messageText: string,
  sender: string,
  recentContext: ChatMessage[],
  geminiKey: string,
  openRouterKey: string,
  imageDataUrl?: string,
  referenceTime = Date.now()
): Promise<AiChatParseResult> {
  const ctx = contextBlock(recentContext);
  const prompt = imageDataUrl
    ? `Kamu adalah 'Asisten Nyachat' yang bertugas membaca FOTO NOTA / BUKTI BELANJA / STRUK dari ${sender}.

Konteks obrolan terbaru:
${ctx}

Foto yang kamu terima adalah nota belanja. Analisis foto tersebut dan catat TOTAL pengeluarannya.
Keterangan tambahan dari pengirim: "${messageText}"

KATEGORI VALID:
${categoryListForPrompt()}

Nominal dalam RUPIAH PENUH tanpa desimal.
Keluarkan jawaban HANYA berupa JSON valid:
{
  "containsTransaction": true,
  "transactions": [
    { "type": "PENGELUARAN", "category": "Groceries & Sembako", "amount": 150000, "description": "Nota belanja", "date": "" }
  ],
  "aiReply": "Nota belanja dicatat: Rp 150.000 (Groceries & Sembako)."
}`
    : `Kamu adalah 'Asisten Nyachat' yang bertugas memantau obrolan transaksi finansial pada grup, lembaga, atau rumah tangga.

Konteks obrolan terbaru:
${ctx}

Pesan masuk dari ${sender}: "${messageText}"

ATURAN:
1. Deteksi semua transaksi keuangan dalam array "transactions" (jangan gabungkan atau netting pemasukan dan pengeluaran).
2. Jika koreksi/pembatalan/pertanyaan/pengingat, kembalikan "containsTransaction": false.
3. Nominal dalam RUPIAH PENUH tanpa desimal.
4. Gunakan HANYA kategori valid di bawah dan sesuai tipe.
5. Jika menyebut waktu ("kemarin", "tanggal 12"), isi "date": "YYYY-MM-DD", else "".

KATEGORI VALID:
${categoryListForPrompt()}

Keluarkan jawaban HANYA berupa JSON valid.`;

  const aiText = await runAiCascade(prompt, geminiKey, openRouterKey, imageDataUrl);
  const aiParsed = aiText ? parseJsonResponse(aiText, messageText) : null;

  if (aiParsed && aiParsed.containsTransaction) {
    if (aiParsed.transactions.length < countAmounts(messageText) && shouldHeuristicBackup(messageText)) {
      return mergeAiWithHeuristic(
        aiParsed,
        offlineHeuristicParse(messageText, sender, referenceTime)
      );
    }
    return aiParsed;
  }

  if (aiParsed && !aiParsed.containsTransaction && shouldHeuristicBackup(messageText)) {
    return offlineHeuristicParse(messageText, sender, referenceTime);
  }

  if (aiParsed) return aiParsed;

  const heuristic = offlineHeuristicParse(messageText, sender, referenceTime);
  if (imageDataUrl && !heuristic.containsTransaction) {
    return {
      containsTransaction: false,
      aiReply:
        'Foto tersimpan, tapi AI offline sehingga nota tidak dapat dibaca otomatis. Tambahkan kunci Gemini/OpenRouter di Pengaturan atau catat nominalnya di keterangan.',
      transactions: [],
    };
  }
  return heuristic;
}

export async function generateFrequentTransactionSuggestions(
  transactions: FinancialTransaction[],
  geminiKey: string,
  openRouterKey: string
): Promise<string[]> {
  if (transactions.length === 0) return DEFAULT_SUGGESTIONS;
  if (!isAiAvailable(geminiKey, openRouterKey)) {
    return buildOfflineSuggestions(transactions);
  }
  const expense = [...transactions]
    .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
    .sort((a, b) => b.timestamp - a.timestamp);
  if (expense.length === 0) return DEFAULT_SUGGESTIONS;

  const summary = expense
    .slice(0, 30)
    .map((t) => `- [${t.type}] ${t.description} (Rp ${Math.trunc(t.amount)})`)
    .join('\n');

  const prompt = `Kamu adalah analis asisten untuk aplikasi pencatat keuangan chat.
Daftar transaksi terakhir pengguna:
${summary}

Hasilkan 4 teks prompt singkat (rekomendasi chat quick-add) Bahasa Indonesia dengan nominal titik ribuan di akhir (contoh: "Makan siang 20.000").
KEMBALIKAN OUTPUT HANYA JSON ARRAY STRING.`;

  const text = await runAiCascade(prompt, geminiKey, openRouterKey);
  if (text) {
    try {
      const arr = JSON.parse(extractJsonSubstring(text, '[')) as unknown[];
      if (Array.isArray(arr)) {
        const cleaned = arr.map((x) => sanitizeSuggestion(String(x))).filter(Boolean);
        if (cleaned.length > 0) return cleaned.slice(0, 5);
      }
    } catch {
      // fall through
    }
  }
  return buildOfflineSuggestions(transactions);
}

export async function generateFinancialAuditReport(
  transactions: FinancialTransaction[],
  totalIncome: number,
  totalExpense: number,
  geminiKey: string,
  openRouterKey: string
): Promise<string> {
  const sorted = [...transactions].sort((a, b) => b.timestamp - a.timestamp);
  const balance = totalIncome - totalExpense;
  const ins = computeFinancialInsights(sorted);
  const insightLines = describeInsightsForPrompt(ins);
  const transSummary = sorted
    .slice(0, 20)
    .map(
      (t) =>
        `- [${t.type}] ${t.category}: Rp ${Math.trunc(t.amount)} (${t.description}) oleh ${t.loggedBy}`
    )
    .join('\n');

  const prompt = `Kamu adalah konsultan dan analis keuangan profesional untuk Nyachat.
Total Pemasukan: Rp ${Math.trunc(totalIncome)}
Total Pengeluaran: Rp ${Math.trunc(totalExpense)}
Sisa Saldo: Rp ${Math.trunc(balance)}

Insight data nyata:
${insightLines}

Daftar Transaksi Terakhir:
${transSummary}

Berikan evaluasi kesehatan keuangan ini dalam Bahasa Indonesia yang profesional, obyektif, dan solutif.
Format:
📌 **Evaluasi & Analisis Arus Kas**
💡 **Rekomendasi Strategis**`;

  const aiReport = await runAiCascade(prompt, geminiKey, openRouterKey);
  if (aiReport) return aiReport;

  const lines: string[] = [
    `⚠️ ${OFFLINE_REPORT_NOTICE}`,
    '',
    '📌 **Evaluasi & Analisis Arus Kas**',
    `• **Arus Kas**: Pemasukan ${formatRupiah(ins.totalIncome)} vs Pengeluaran ${formatRupiah(ins.totalExpense)} (Saldo: ${formatRupiah(balance)}).`,
  ];

  if (ins.totalExpense > ins.totalIncome && ins.totalIncome > 0) {
    lines.push(
      `• **Tinjauan**: Pengeluaran melampaui pemasukan (rasio ${Math.trunc(ins.expenseRate * 100)}%). Perlu pengetatan. 🚨`
    );
  } else if (ins.savingsRate > 0.2) {
    lines.push(
      `• **Tinjauan**: Rasio sehat; menabung ${Math.trunc(ins.savingsRate * 100)}% dari pemasukan. Pertahankan!`
    );
  } else {
    lines.push(
      `• **Tinjauan**: Arus kas cukup pas (tabungan ~${Math.trunc(ins.savingsRate * 100)}%). Waspada perubahan tak terduga.`
    );
  }

  if (ins.topExpenseCategory) {
    lines.push(
      `• **Pos terbesar**: ${ins.topExpenseCategory} (${formatRupiah(ins.topExpenseAmount)}, ${Math.trunc(ins.topExpensePct * 100)}% pengeluaran).`
    );
  }
  if (ins.biggestSingleDesc) {
    lines.push(
      `• **Transaksi tunggal terbesar**: "${ins.biggestSingleDesc}" (${formatRupiah(ins.biggestSingleAmount)}).`
    );
  }
  lines.push(`• **Tren**: Pengeluaran ${trendText(ins.expenseChangePct)} dalam 30 hari.`);
  if (ins.topSpender) {
    lines.push(`• **Pengeluaran terbesar**: ${ins.topSpender} (${formatRupiah(ins.topSpenderAmount)}).`);
  }
  lines.push('');
  lines.push('💡 **Rekomendasi Strategis**');
  lines.push(
    `1. **Kendalikan pos terbesar (${ins.topExpenseCategory ?? 'operasional'})**: pasang plafon mingguan ±${formatRupiah((ins.topExpenseAmount * 0.9) / 4)} agar pengeluaran turun.`
  );
  const savingsTarget =
    ins.savingsRate > 0 ? Math.min(30, Math.trunc((ins.savingsRate + 0.05) * 100)) : 10;
  lines.push(
    `2. **Dana cadangan**: sisihkan ±${savingsTarget}% dari pemasukan tiap bulan ke kas cadangan.`
  );
  return lines.join('\n');
}

export async function generateMonthlyAnalysisReport(
  transactions: FinancialTransaction[],
  geminiKey: string,
  openRouterKey: string
): Promise<string> {
  const monthly = groupTransactionsByMonth(transactions);
  if (monthly.length === 0) {
    return 'Belum ada transaksi untuk dianalisis. Catat transaksi dulu lewat obrolan!';
  }

  const monthLines = monthly
    .map((m) => {
      const top = topExpenseCategoryForMonth(m, transactions);
      return `- ${m.label}: Pemasukan ${formatRupiah(m.income)}, Pengeluaran ${formatRupiah(m.expense)}, Saldo ${formatRupiah(m.balance)}${top ? ` (pos terbesar: ${top})` : ''}`;
    })
    .join('\n');

  const prompt = `Kamu adalah konsultan keuangan profesional untuk Nyachat (keluarga/grup di Indonesia).
Berikut rekap KEUANGAN PER BULAN (dari yang terbaru):
${monthLines}

Buat analisis bulanan dalam Bahasa Indonesia yang jelas dan praktis:
1. **Ringkasan Bulanan**
2. **Rekomendasi Penghematan**`;

  const aiReport = await runAiCascade(prompt, geminiKey, openRouterKey);
  if (aiReport) return aiReport;

  const lines: string[] = [`⚠️ ${OFFLINE_REPORT_NOTICE}`, '', '📅 **Rekap Keuangan Bulanan**'];
  monthly.forEach((m, i) => {
    const top = topExpenseCategoryForMonth(m, transactions);
    const prev = monthly[i + 1];
    let trend = '';
    if (prev) {
      if (m.expense < prev.expense) trend = ' (pengeluaran ↓ lebih hemat dari bulan sebelumnya)';
      else if (m.expense > prev.expense) trend = ' (pengeluaran ↑ naik dari bulan sebelumnya)';
    }
    lines.push(
      `- **${m.label}**: Pemasukan **${formatRupiah(m.income)}**, Pengeluaran **${formatRupiah(m.expense)}**, Saldo **${formatRupiah(m.balance)}**${trend}`
    );
    if (top) lines.push(`  - Pos terbesar: ${top}`);
  });

  const newest = monthly[0];
  lines.push('');
  lines.push('💡 **Rekomendasi**');
  if (newest.expense > newest.income && newest.income > 0) {
    lines.push(
      '1. Pengeluaran bulan terakhir melebihi pemasukan — fokus tekan pos terbesar di atas, mis. kurangi frekuensi belanja mingguan.'
    );
    lines.push('2. Buat plafon per pos (amplop digital) supaya kas tetap positif.');
  } else {
    lines.push(
      '1. Arus kas bulan terakhir sehat. Pertahankan dengan tetap mencatat rutin lewat obrolan.'
    );
    lines.push('2. Sisihkan minimal 10–15% pemasukan ke dana cadangan setiap bulan.');
  }
  return lines.join('\n');
}

export async function askAiChat(
  prompt: string,
  geminiKey: string,
  openRouterKey: string,
  transactions: FinancialTransaction[] = []
): Promise<string> {
  const ins = computeFinancialInsights(transactions);
  const recentSorted = [...transactions].sort((a, b) => b.timestamp - a.timestamp).slice(0, 10);
  const dataSummary =
    transactions.length === 0
      ? 'Belum ada transaksi tercatat di workspace ini.'
      : `Ringkasan data workspace saat ini:
- Total Pemasukan: ${formatRupiah(ins.totalIncome)}
- Total Pengeluaran: ${formatRupiah(ins.totalExpense)}
- Saldo: ${formatRupiah(ins.totalIncome - ins.totalExpense)}
- Pos pengeluaran terbesar: ${ins.topExpenseCategory ?? '-'} (${formatRupiah(ins.topExpenseAmount)})
- Transaksi terbaru:
${recentSorted.map((t) => `  • [${t.type}] ${t.description} (${t.category}) ${formatRupiah(t.amount)}`).join('\n')}`;

  const chatPrompt = `Kamu adalah asisten keuangan pribadi 'Nyachat' untuk pasangan/keluarga di Indonesia.
Jawab pertanyaan berikut dengan bahasa Indonesia yang ramah, jelas, dan praktis berdasarkan data nyata workspace di bawah jika relevan.

${dataSummary}

Pertanyaan: ${prompt}`;

  const aiReply = await runAiCascade(chatPrompt, geminiKey, openRouterKey);
  if (aiReply) return aiReply;

  const lower = prompt.toLowerCase();
  if (lower.includes('hemat') || lower.includes('nabung') || lower.includes('tabung')) {
    return 'Tips hemat: (1) catat dulu semua pengeluaran kecil, (2) tetapkan plafon mingguan untuk makan & transportasi, (3) sisihkan 10–15% pemasukan ke dana cadangan di awal bulan, (4) pisahkan uang rutin per pos (amplop digital). Mau kubantu susun anggaran mingguanmu? 😊';
  }
  if (lower.includes('gaji') || lower.includes('pemasukan')) {
    return 'Untuk mengatur gaji: alokasikan ±50% untuk kebutuhan pokok, 30% tabungan/cadangan, dan 20% keinginan. Mulai dengan mencatat semua transaksi lewat obrolan ini — nanti aku rekap & evaluasi otomatis. 💰';
  }
  if (lower.includes('hutang') || lower.includes('utang')) {
    return 'Untuk melunasi utang: pilih metode snowball (lunasi yang terkecil dulu biar semangat) atau avalanche (lunasi yang bunganya terbesar dulu biar lebih hemat). Sisihkan minimal 20% pemasukan untuk cicilan. 💪';
  }
  return `Aku adalah asisten keuangan Nyachat. Aku bisa mencatat transaksi dari obrolan, memberi rekap & analisis pengeluaran, serta tips keuangan. Saat ini ${OFFLINE_REPLY_MARKER} — sambungkan kunci OpenRouter/Gemini di menu Pengaturan agar aku bisa menjawab lebih pintar! 😊`;
}
