import { CATEGORIES, TRANSACTION_TYPES } from '../constants/nyachat';
import type { AiChatParseResult, AiTransaction, TransactionType } from '../types/models';
import { formatGroupedNumber } from '../utils/currency';

const NUMBER_UNIT_REGEX_SRC = '(\\d+(?:[.,]\\d+)*)\\s*(?:(rb|ribu|k|jt|juta)(?![a-z]))?';

export function makeNumberUnitRegex(): RegExp {
  return new RegExp(NUMBER_UNIT_REGEX_SRC, 'g');
}

const QUANTITY_UNITS = [
  'buku', 'buah', 'pcs', 'kg', 'kilo', 'liter', 'orang', 'ekor',
  'lembar', 'pasang', 'unit', 'potong', 'gelas', 'botol', 'kantong',
  'butir', 'batang', 'helai', 'kotak', 'dus', 'kardus', 'rim', 'lusin',
  'kali', 'item', 'produk', 'bungkus', 'kaleng', 'tabung', 'meter',
  'jam', 'hari', 'minggu', 'bulan', 'tahun', 'porsi', 'piring',
];

export function cleanSuggestionDescription(raw: string): string {
  const cleaned = raw
    .replace(makeNumberUnitRegex(), ' ')
    .replace(/\s+/g, ' ')
    .trim();
  if (!cleaned) return '';
  return cleaned.charAt(0).toUpperCase() + cleaned.slice(1);
}

export function isClockTime(numStr: string): boolean {
  if (!numStr.includes('.')) return false;
  const parts = numStr.split('.');
  if (parts.length !== 2) return false;
  const [hStr, mStr] = parts;
  if (hStr.length < 1 || hStr.length > 2 || mStr.length !== 2) return false;
  const h = Number(hStr);
  const m = Number(mStr);
  return Number.isInteger(h) && Number.isInteger(m) && h >= 0 && h <= 23 && m >= 0 && m <= 59;
}

export function countDigits(str: string): number {
  let c = 0;
  for (let i = 0; i < str.length; i++) {
    if (str[i] >= '0' && str[i] <= '9') c++;
  }
  return c;
}

export function isImplausiblePlainNumber(numStr: string): boolean {
  return countDigits(numStr) >= 10;
}

export function isYearNumber(numStr: string): boolean {
  return numStr.length === 4 && /^(?:19|20)\d{2}$/.test(numStr);
}

function hasUnitNumberElsewhere(textLower: string, numStart: number, numEnd: number): boolean {
  const re = makeNumberUnitRegex();
  let m: RegExpExecArray | null;
  while ((m = re.exec(textLower)) !== null) {
    if (m.index === numStart && re.lastIndex === numEnd) continue;
    if (m[2]) return true;
  }
  return false;
}

export function isNonMonetaryNumber(
  textLower: string,
  numStr: string,
  numStart: number,
  numEnd: number
): boolean {
  if (isClockTime(numStr)) return true;
  if (isImplausiblePlainNumber(numStr)) return true;

  if (isYearNumber(numStr)) {
    const before = textLower.slice(0, numStart).trimEnd();
    const after = textLower.slice(numEnd).trimStart();
    const ctxBefore = ['spp', 'tahun', 'angkatan', 'gelombang', 'semester'].some((k) =>
      before.endsWith(k)
    );
    const ctxAfter = ['tahun', 'gelombang', 'angkatan', 'semester'].some((k) =>
      after.startsWith(k)
    );
    if (ctxBefore || ctxAfter || hasUnitNumberElsewhere(textLower, numStart, numEnd)) {
      return true;
    }
  }

  if (countDigits(numStr) >= 2) {
    const after = textLower.slice(numEnd).trimStart();
    for (const u of QUANTITY_UNITS) {
      if (after.startsWith(u)) {
        const nextChar = after[u.length];
        if (!nextChar || !/[a-z]/i.test(nextChar)) {
          return true;
        }
      }
    }
  }

  return false;
}

function toRupiah(numStr: string, unit?: string): number | null {
  const dotCount = (numStr.match(/\./g) || []).length;
  const commaCount = (numStr.match(/,/g) || []).length;
  const afterDot = numStr.includes('.') ? numStr.split('.').pop() || '' : '';
  const beforeDot = numStr.includes('.') ? numStr.slice(0, numStr.indexOf('.')) : '';
  const afterComma = numStr.includes(',') ? numStr.split(',').pop() || '' : '';

  const isDecimalDot =
    Boolean(unit) &&
    dotCount === 1 &&
    commaCount === 0 &&
    afterDot.length >= 1 &&
    afterDot.length <= 2 &&
    beforeDot.trim().length > 0;

  let normalized: string;
  if (isDecimalDot) {
    normalized = numStr;
  } else if (commaCount > 1 || (commaCount === 1 && dotCount === 0 && afterComma.length === 3 && !unit)) {
    // English-style thousands commas (e.g. "25,000" or "1,500,000")
    normalized = numStr.replace(/,/g, '');
  } else if (commaCount === 1 && dotCount === 0 && afterComma.length >= 1 && afterComma.length <= 2) {
    // Indonesian decimal comma (e.g. "1,5jt")
    normalized = numStr.replace(',', '.');
  } else {
    // Standard Indonesian thousands dot + optional decimal comma ("1.500.000,50")
    normalized = numStr.replace(/\./g, '').replace(/,/g, '.');
  }

  const rawNum = Number(normalized);
  if (!Number.isFinite(rawNum) || rawNum <= 0) return null;

  if (unit === 'rb' || unit === 'ribu' || unit === 'k') return rawNum * 1000;
  if (unit === 'jt' || unit === 'juta') return rawNum * 1_000_000;
  return rawNum >= 1 && rawNum <= 999 ? rawNum * 1000 : rawNum;
}

export function extractAmountFromText(textLower: string): number | null {
  const re = makeNumberUnitRegex();
  let fallbackNum: string | null = null;
  let m: RegExpExecArray | null;
  while ((m = re.exec(textLower)) !== null) {
    const numStr = m[1];
    const unit = m[2];
    if (!numStr) continue;
    if (unit) return toRupiah(numStr, unit);
    if (countDigits(numStr) < 2) continue;
    if (isNonMonetaryNumber(textLower, numStr, m.index, re.lastIndex)) continue;
    if (fallbackNum === null) fallbackNum = numStr;
  }
  return fallbackNum ? toRupiah(fallbackNum) : null;
}

function clampDateInMonth(year: number, monthIndex0: number, targetDay: number): Date {
  const maxDay = new Date(year, monthIndex0 + 1, 0).getDate();
  return new Date(year, monthIndex0, Math.max(1, Math.min(maxDay, targetDay)));
}

export function detectDateOffset(textLower: string, referenceTime = Date.now()): number | null {
  const dayMs = 86_400_000;
  if (textLower.includes('kemarin lusa')) return -2 * dayMs;
  if (
    textLower.includes('kemarin') ||
    textLower.includes('tadi malam') ||
    textLower.includes('tadi sore')
  ) {
    return -dayMs;
  }
  if (/\btadi\b/.test(textLower)) return -2 * 3_600_000;
  if (textLower.includes('minggu lalu') || textLower.includes('pekan lalu')) return -7 * dayMs;
  if (textLower.includes('bulan lalu')) return -30 * dayMs;
  if (/\b(?:tanggal|tgl)\b/.test(textLower)) {
    const m = textLower.match(/\b(?:tanggal|tgl)\s*(\d{1,2})\b/);
    const day = m ? Number(m[1]) : NaN;
    if (!Number.isFinite(day) || day < 1 || day > 31) return null;
    const ref = new Date(referenceTime);
    let candidate = clampDateInMonth(ref.getFullYear(), ref.getMonth(), day);
    candidate.setHours(ref.getHours(), ref.getMinutes(), ref.getSeconds(), ref.getMilliseconds());
    if (candidate.getTime() > referenceTime) {
      const prevMonth = ref.getMonth() - 1;
      const targetYear = prevMonth < 0 ? ref.getFullYear() - 1 : ref.getFullYear();
      const targetMonth = (prevMonth + 12) % 12;
      candidate = clampDateInMonth(targetYear, targetMonth, day);
      candidate.setHours(ref.getHours(), ref.getMinutes(), ref.getSeconds(), ref.getMilliseconds());
    }
    return candidate.getTime() - referenceTime;
  }
  return null;
}

export function splitByAmountBoundaries(text: string): string[] {
  const lower = text.toLowerCase();
  const matches: Array<[number, number]> = [];
  const re = makeNumberUnitRegex();
  let m: RegExpExecArray | null;
  while ((m = re.exec(lower)) !== null) {
    const numStr = m[1];
    const unit = m[2];
    if (!numStr) continue;
    if (!unit) {
      if (countDigits(numStr) < 2) continue;
      if (isNonMonetaryNumber(lower, numStr, m.index, re.lastIndex)) continue;
    }
    matches.push([m.index, re.lastIndex]);
  }
  if (matches.length < 2) return [text.trim()];

  const segs: string[] = [];
  let prevEnd = 0;
  for (const [, end] of matches) {
    segs.push(text.slice(prevEnd, end).trim());
    prevEnd = end;
  }
  if (prevEnd < text.length && segs.length > 0) {
    const last = segs.pop()!;
    segs.push(`${last} ${text.slice(prevEnd)}`.trim());
  }
  return segs.filter(Boolean);
}

export function countAmounts(text: string): number {
  const lower = text.toLowerCase();
  const re = makeNumberUnitRegex();
  let count = 0;
  let m: RegExpExecArray | null;
  while ((m = re.exec(lower)) !== null) {
    const numStr = m[1];
    const unit = m[2];
    if (!numStr) continue;
    if (!unit) {
      if (countDigits(numStr) < 2) continue;
      if (isNonMonetaryNumber(lower, numStr, m.index, re.lastIndex)) continue;
    }
    count++;
  }
  return count;
}

export function isCorrectionOrCancellation(text: string): boolean {
  const lower = text.toLowerCase();
  const wordRegex =
    /(?:^|\s)(?:batal|bukan|salah|hapus|yang tadi|jangan|revisi|maksudnya)(?:\b|$)/;
  if (wordRegex.test(lower)) return true;
  if (/(?:^|\s)eh(?:\s*,|\s+|$)/.test(lower)) return true;
  return false;
}

export function isFinancialQuestion(text: string): boolean {
  const lower = text.toLowerCase().trim();
  if (lower.length < 4 || lower.length > 150) return false;
  const moneyQuestion = [
    'berapa', 'total', 'saldo', 'berapa banyak', 'berapa sisa', 'habis berapa', 'sisa uang',
  ].some((k) => lower.includes(k));
  const generalQuestion = [' apa', ' mana', ' kapan', ' berapa'].some((k) => lower.includes(k));
  const hasQuestionMark = lower.includes('?');
  const financial = [
    'uang', 'keluar', 'masuk', 'pengeluaran', 'pemasukan', 'saldo', 'transaksi',
    'rekap', 'belanja', 'beli', 'bayar', 'gaji', 'arisan', 'bensin', 'listrik',
    'pulsa', 'tabungan', 'nabung', 'cicilan', 'utang', 'hutang', 'anggaran', 'budget',
  ].some((k) => lower.includes(k));
  return (moneyQuestion || hasQuestionMark || generalQuestion) && financial;
}

export function shouldHeuristicBackup(text: string): boolean {
  if (isCorrectionOrCancellation(text)) return false;
  if (isFinancialQuestion(text)) return false;
  const lower = text.toLowerCase();
  if (lower.includes('ingatkan') || lower.includes('reminder') || lower.includes('rencana')) {
    return false;
  }
  return countAmounts(text) >= 2;
}

const INCOME_KEYWORDS = [
  'terima gaji', 'dapat gaji', 'menerima gaji', 'gaji masuk', 'gaji cair', 'cair gaji', 'gaji',
  'terima bonus', 'dapat bonus', 'menerima bonus', 'bonus masuk', 'bonus cair', 'cair bonus',
  'terima komisi', 'dapat komisi', 'menerima komisi', 'komisi masuk', 'komisi cair', 'cair komisi',
  'bonus',
  'terima dividen', 'dapat dividen', 'menerima dividen', 'dividen masuk', 'dividen cair', 'cair dividen', 'dividen',
  'terima arisan', 'dapat arisan', 'menerima arisan', 'arisan masuk', 'arisan cair', 'cair arisan', 'menang arisan',
  'terima rejeki', 'dapat rejeki', 'menerima rejeki', 'rejeki nomplok', 'rejeki',
  'terima uang', 'dapat uang', 'menerima uang', 'uang masuk', 'uang jajan masuk',
  'terima hadiah', 'dapat hadiah', 'menerima hadiah', 'menang undian', 'dapat undian', 'undian',
  'hasil jualan', 'hasil dagang', 'hasil usaha', 'omzet', 'omset', 'penjualan',
  'jualan', 'laku', 'terjual', 'dapat hasil', 'terima hasil',
  'cashback', 'refund', 'pengembalian dana', 'uang kembali',
  'terima thr', 'dapat thr', 'thr masuk', 'thr cair',
  'terima insentif', 'dapat insentif', 'insentif masuk',
  'terima tips', 'dapat tips', 'menerima tips',
  'bunga bank', 'bunga deposito', 'cair deposito', 'kupon obligasi',
  'transfer masuk', 'pemasukan', 'pencairan', 'bagi hasil', 'warisan', 'hibah',
];

const EXPENSE_TRIGGERS = [
  'beli', 'bayar', 'pengeluaran', 'habis', 'belanja', 'ongkir', 'sewa', 'pulsa',
  'listrik', 'air', 'popok', 'susu', 'makan', 'minum', 'transaksi',
  'uang keluar', 'keluar', 'kopi', 'teh', 'jajan', 'renovasi', 'upgrade',
  'bensin', 'taxi', 'ojek', 'grab', 'gojek', 'tol', 'parkir', 'isi',
  'cicilan', 'kredit', 'angsuran', 'hutang', 'utang', 'pinjaman',
  'spp', 'kuliah', 'les', 'kursus',
  'sedekah', 'zakat', 'infaq', 'infak', 'donasi', 'sumbangan',
  'asuransi', 'premi', 'pajak', 'stnk', 'bpjs', 'topup', 'top up',
  'rokok', 'tembakau',
];

function classifyIncomeCategory(textLower: string): string {
  if (
    ['jual', 'dagang', 'omzet', 'omset', 'orderan', 'usaha', 'laku', 'terjual', 'penjualan'].some(
      (k) => textLower.includes(k)
    )
  ) {
    return CATEGORIES.BUSINESS;
  }
  if (
    ['dividen', 'bunga', 'bagi hasil', 'saham', 'reksadana', 'investasi', 'deposito', 'capital gain'].some(
      (k) => textLower.includes(k)
    )
  ) {
    return CATEGORIES.INVESTMENT;
  }
  if (
    ['arisan', 'hadiah', 'undian', 'rejeki', 'warisan', 'hibah'].some((k) =>
      textLower.includes(k)
    )
  ) {
    return CATEGORIES.GIFT;
  }
  if (
    ['cashback', 'refund', 'pengembalian', 'uang kembali'].some((k) => textLower.includes(k))
  ) {
    return CATEGORIES.CASHBACK;
  }
  if (['bonus', 'komisi', 'thr', 'insentif', 'tips'].some((k) => textLower.includes(k))) {
    return CATEGORIES.BONUS;
  }
  return CATEGORIES.SALARY;
}

function classifyExpenseCategory(textLower: string): string {
  if (
    ['beras', 'minyak', 'sayur', 'sembako', 'pasar', 'supermarket', 'market'].some((k) =>
      textLower.includes(k)
    )
  ) {
    return CATEGORIES.GROCERIES;
  }
  if (
    ['makan', 'minum', 'kopi', 'teh', 'jajan', 'bakso', 'snack', 'nasi'].some((k) =>
      textLower.includes(k)
    )
  ) {
    return CATEGORIES.FOOD;
  }
  if (
    ['listrik', 'air', 'wifi', 'pulsa', 'kontrakan', 'token'].some((k) => textLower.includes(k))
  ) {
    return CATEGORIES.UTILITIES;
  }
  if (
    textLower.includes('spp') ||
    textLower.includes('kuliah') ||
    (textLower.includes('les') && !textLower.includes('lesehan')) ||
    ['kursus', 'bimbel', 'uang gedung', 'ujian', 'pendidikan'].some((k) => textLower.includes(k))
  ) {
    return CATEGORIES.EDUCATION;
  }
  if (['popok', 'susu', 'sekolah', 'mainan', 'anak'].some((k) => textLower.includes(k))) {
    return CATEGORIES.KIDS;
  }
  if (
    ['bensin', 'ojek', 'grab', 'gojek', 'tol', 'parkir', 'taxi'].some((k) =>
      textLower.includes(k)
    )
  ) {
    return CATEGORIES.TRANSPORT;
  }
  if (['skincare', 'obat', 'dokter', 'sabun', 'shampoo'].some((k) => textLower.includes(k))) {
    return CATEGORIES.HEALTH;
  }
  if (
    ['baju', 'sepatu', 'nonton', 'tas', 'shopee', 'tokped', 'belanja', 'rokok', 'tembakau'].some(
      (k) => textLower.includes(k)
    )
  ) {
    return CATEGORIES.ENTERTAINMENT;
  }
  if (
    ['cicilan', 'kredit', 'angsuran', 'kpr', 'kkb', 'hutang', 'utang', 'pinjaman', 'nyicil'].some(
      (k) => textLower.includes(k)
    )
  ) {
    return CATEGORIES.DEBT;
  }
  if (
    ['sedekah', 'zakat', 'infaq', 'infak', 'donasi', 'sumbangan', 'amal', 'kotak amal'].some(
      (k) => textLower.includes(k)
    )
  ) {
    return CATEGORIES.SOCIAL;
  }
  if (
    textLower.includes('asuransi') ||
    (textLower.includes('premi') && !textLower.includes('premium')) ||
    ['pajak', 'stnk', 'pbb', 'bpjs', 'retribusi'].some((k) => textLower.includes(k))
  ) {
    return CATEGORIES.INSURANCE;
  }
  return CATEGORIES.MISC;
}

function parseSegment(
  textLower: string,
  segText: string,
  referenceTime: number,
  inheritedPolarity?: TransactionType,
  inheritedOffset?: number | null
): AiTransaction | null {
  const amount = extractAmountFromText(textLower);
  if (amount === null || amount <= 0) return null;

  const segOffset = detectDateOffset(textLower, referenceTime);
  const effectiveOffset = segOffset ?? inheritedOffset ?? null;
  const timestamp = effectiveOffset !== null ? referenceTime + effectiveOffset : null;

  const isIncome = INCOME_KEYWORDS.some((k) => textLower.includes(k));
  const incomeBlocker =
    /(bagi|kasih|setor|kirim|beri|bayar|potong|kurang)\s+(bonus|komisi|tips|insentif|thr|gaji)/.test(
      textLower
    );

  if ((isIncome && !incomeBlocker) || (!EXPENSE_TRIGGERS.some((k) => textLower.includes(k)) && inheritedPolarity === TRANSACTION_TYPES.INCOME)) {
    return {
      type: TRANSACTION_TYPES.INCOME,
      category: classifyIncomeCategory(textLower),
      amount,
      description: cleanSuggestionDescription(segText) || segText.trim(),
      timestamp,
    };
  }

  const isExpenseTrigger = EXPENSE_TRIGGERS.some((k) => textLower.includes(k));
  if (isExpenseTrigger || inheritedPolarity === TRANSACTION_TYPES.EXPENSE) {
    return {
      type: TRANSACTION_TYPES.EXPENSE,
      category: classifyExpenseCategory(textLower),
      amount,
      description: cleanSuggestionDescription(segText) || segText.trim(),
      timestamp,
    };
  }

  return null;
}

export function splitTransactionSegments(text: string): string[] {
  const sepSplit = text
    .trim()
    .split(/,\s*|;\s*|\s+dan\s+|\s+sama\s+|\s+atau\s+/i)
    .map((s) => s.trim())
    .filter(Boolean);

  if (sepSplit.length > 1) {
    const withAmount = sepSplit.filter((seg) => extractAmountFromText(seg.toLowerCase()) !== null);
    if (withAmount.length >= 2) {
      return withAmount.flatMap((seg) => {
        const sub = splitByAmountBoundaries(seg);
        return sub.length > 1 ? sub : [seg];
      });
    }
  }

  const amountSegs = splitByAmountBoundaries(text);
  if (amountSegs.length > 1) return amountSegs;
  return [text.trim()];
}

export function offlineHeuristicParse(
  messageText: string,
  sender: string,
  referenceTime = Date.now()
): AiChatParseResult {
  const textLower = messageText.toLowerCase();

  if (isCorrectionOrCancellation(textLower)) {
    return {
      containsTransaction: false,
      aiReply:
        'Pesan ini terlihat sebagai koreksi/pembatalan, jadi tidak dicatat sebagai transaksi baru. Edit pesan sebelumnya jika perlu.',
      transactions: [],
    };
  }

  if (
    textLower.includes('ingatkan') ||
    textLower.includes('reminder') ||
    textLower.includes('tolong catat nanti') ||
    textLower.includes('rencana beli')
  ) {
    return {
      containsTransaction: false,
      aiReply: 'Pesan ini terlihat sebagai pengingat/rencana, jadi tidak dicatat sebagai transaksi.',
      transactions: [],
    };
  }

  const wholeOffset = detectDateOffset(textLower, referenceTime);
  const segments = splitTransactionSegments(messageText);

  // First pass without polarity inheritance to detect dominant polarity if multi-segment
  const firstPass = segments.map((seg) =>
    parseSegment(seg.toLowerCase(), seg, referenceTime, undefined, wholeOffset)
  );
  const dominantPolarity: TransactionType | undefined =
    segments.length > 1 ? firstPass.find((tx) => tx !== null)?.type : undefined;

  const transactions = segments
    .map((seg, idx) =>
      firstPass[idx] ??
      (dominantPolarity
        ? parseSegment(seg.toLowerCase(), seg, referenceTime, dominantPolarity, wholeOffset)
        : null)
    )
    .filter((tx): tx is AiTransaction => tx !== null);

  if (transactions.length === 0) {
    return {
      containsTransaction: false,
      aiReply: 'Tercatat dalam ruang obrolan Nyachat.',
      transactions: [],
    };
  }

  const first = transactions[0];
  const total = transactions.reduce((acc, t) => acc + t.amount, 0);

  const reply =
    transactions.length === 1
      ? `${first.type === TRANSACTION_TYPES.INCOME ? 'PEMASUKAN' : 'Pengeluaran'} Rp ${formatGroupedNumber(first.amount)} (${first.category}: ${first.description}) dicatat oleh ${sender}.`
      : `${transactions.length} transaksi dicatat oleh ${sender}: ${transactions
          .slice(0, 3)
          .map((t) => `${t.category} Rp ${formatGroupedNumber(t.amount)}`)
          .join(' + ')}.`;

  return {
    containsTransaction: true,
    type: first.type,
    category: first.category,
    amount: total,
    description: first.description,
    aiReply: reply,
    detectedBy: 'HEURISTIK',
    transactions,
  };
}
