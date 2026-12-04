import { APP_VERSION, CATEGORIES, TRANSACTION_TYPES } from '../constants/nyachat';
import type { BackupData, ChatMessage, FinancialTransaction } from '../types/models';
import { formatRupiah, normalizeAmount } from '../utils/currency';
import { formatExportDate } from '../utils/dateLabels';
import { decryptEnvelope, isEncryptedEnvelope } from './crypto';

const FORMAT_VERSION = 1;

function csvCell(value: unknown): string {
  const s = value == null ? '' : String(value);
  const numeric = /^-?\d[\d.,]*$/.test(s);
  const needQuote = !numeric && (s.includes(';') || s.includes(',') || s.includes('"') || s.includes('\n'));
  return needQuote ? `"${s.replace(/"/g, '""')}"` : s;
}

function csvRow(...cells: unknown[]): string {
  return cells.map(csvCell).join(';');
}

function csvNum(value: number): string {
  return value.toFixed(2).replace('.', ',');
}

function nonEmptyId(val: unknown): string | undefined {
  if (typeof val !== 'string') return undefined;
  const trimmed = val.trim();
  return trimmed.length > 0 ? trimmed : undefined;
}

export function buildRecapCsv(
  transactions: FinancialTransaction[],
  messages: ChatMessage[]
): string {
  const lines: string[] = [];
  const income = transactions
    .filter((t) => t.type === TRANSACTION_TYPES.INCOME)
    .reduce((s, t) => s + t.amount, 0);
  const expense = transactions
    .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
    .reduce((s, t) => s + t.amount, 0);

  lines.push(csvRow('Rekapan Keuangan Nyachat'));
  lines.push(csvRow('Dibuat', formatExportDate(Date.now())));
  lines.push(csvRow('Total Saldo', formatRupiah(income - expense)));
  lines.push(csvRow('Total Pemasukan', formatRupiah(income)));
  lines.push(csvRow('Total Pengeluaran', formatRupiah(expense)));
  lines.push(csvRow('Jumlah Transaksi', transactions.length));
  lines.push(csvRow('Jumlah Pesan Chat', messages.length));
  lines.push('');

  lines.push(csvRow('REKAP PER KATEGORI'));
  lines.push(csvRow('Kategori', 'Tipe', 'Total'));
  const grouped = new Map<string, { category: string; type: string; sum: number }>();
  for (const t of transactions) {
    const key = `${t.category}__${t.type}`;
    const entry = grouped.get(key) ?? { category: t.category, type: t.type, sum: 0 };
    entry.sum += t.amount;
    grouped.set(key, entry);
  }
  Array.from(grouped.values())
    .sort((a, b) => b.sum - a.sum)
    .forEach((g) => {
      lines.push(csvRow(g.category, g.type, formatRupiah(g.sum)));
    });
  lines.push('');

  lines.push(csvRow('RIWAYAT TRANSAKSI'));
  lines.push(csvRow('No', 'Tanggal', 'Tipe', 'Kategori', 'Deskripsi', 'Dicatat oleh', 'Jumlah'));
  [...transactions]
    .sort((a, b) => b.timestamp - a.timestamp)
    .forEach((t, idx) => {
      lines.push(
        csvRow(
          idx + 1,
          formatExportDate(t.timestamp),
          t.type,
          t.category,
          t.description,
          t.loggedBy,
          csvNum(t.amount)
        )
      );
    });
  lines.push('');

  lines.push(csvRow('RIWAYAT CHAT'));
  lines.push(
    csvRow('No', 'Tanggal', 'Pengirim', 'Pesan', 'Transaksi terdeteksi', 'Tipe', 'Kategori', 'Jumlah')
  );
  [...messages]
    .sort((a, b) => a.timestamp - b.timestamp)
    .forEach((m, idx) => {
      lines.push(
        csvRow(
          idx + 1,
          formatExportDate(m.timestamp),
          m.sender,
          m.messageText,
          m.isFinancial ? 'Ya' : 'Tidak',
          m.detectedType ?? '',
          m.detectedCategory ?? '',
          m.detectedAmount !== undefined ? csvNum(m.detectedAmount) : ''
        )
      );
    });

  return lines.join('\n');
}

export function buildBackupJson(
  transactions: FinancialTransaction[],
  messages: ChatMessage[],
  familyId: string | null
): string {
  return JSON.stringify(
    {
      app: 'Nyachat',
      format: FORMAT_VERSION,
      createdAt: Date.now(),
      versionName: APP_VERSION,
      familyId: familyId ?? undefined,
      transactions: transactions.map((t) => ({
        type: t.type,
        category: t.category,
        amount: t.amount,
        description: t.description,
        loggedBy: t.loggedBy,
        authorUid: t.authorUid,
        timestamp: t.timestamp,
        editedAt: t.editedAt,
        chatMessageId: t.chatMessageId,
        cloudId: t.cloudId,
        sourceMessageCloudId: t.sourceMessageCloudId,
      })),
      messages: messages.map((m) => ({
        sender: m.sender,
        senderUid: m.senderUid,
        messageText: m.messageText,
        timestamp: m.timestamp,
        isFinancial: m.isFinancial,
        detectedAmount: m.detectedAmount,
        detectedCategory: m.detectedCategory,
        detectedType: m.detectedType,
        detectedCount: m.detectedCount,
        hasMixedTypes: m.hasMixedTypes,
        detectedBy: m.detectedBy,
        replyToSender: m.replyToSender,
        replyToText: m.replyToText,
        editedAt: m.editedAt,
        cloudId: m.cloudId,
        sourceMessageCloudId: m.sourceMessageCloudId,
      })),
    },
    null,
    2
  );
}

export async function parseBackupJson(
  rawJson: string,
  passphrase?: string
): Promise<BackupData | null> {
  try {
    if (isEncryptedEnvelope(rawJson)) {
      if (!passphrase) return null;
      const plain = await decryptEnvelope(rawJson, passphrase);
      if (!plain) return null;
      return parseBackupJson(plain);
    }

    const root = JSON.parse(rawJson) as Record<string, unknown>;
    const appTag = String(root.app || '');
    if (appTag !== 'Nyachat' && appTag !== 'MoneyChat') return null;
    const format = Number(root.format ?? 1);
    if (!Number.isFinite(format) || format > FORMAT_VERSION) return null;

    const txRaw = Array.isArray(root.transactions) ? root.transactions : [];
    const transactions: FinancialTransaction[] = txRaw
      .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
      .map((o) => {
        const cloudId = nonEmptyId(o.cloudId) ?? crypto.randomUUID();
        const ts = Number(o.timestamp);
        return {
          id: cloudId,
          cloudId,
          type:
            o.type === TRANSACTION_TYPES.INCOME
              ? TRANSACTION_TYPES.INCOME
              : TRANSACTION_TYPES.EXPENSE,
          category: typeof o.category === 'string' && o.category ? o.category : CATEGORIES.MISC,
          amount: normalizeAmount(Number(o.amount ?? 0)),
          description: String(o.description ?? ''),
          loggedBy: String(o.loggedBy ?? ''),
          authorUid: nonEmptyId(o.authorUid),
          timestamp: Number.isFinite(ts) && ts > 0 ? ts : Date.now(),
          editedAt: typeof o.editedAt === 'number' ? o.editedAt : undefined,
          chatMessageId: nonEmptyId(o.chatMessageId != null ? String(o.chatMessageId) : undefined),
          sourceMessageCloudId: nonEmptyId(o.sourceMessageCloudId),
        };
      })
      .filter((tx) => tx.amount > 0)
      .sort((a, b) => b.timestamp - a.timestamp);

    const msgRaw = Array.isArray(root.messages) ? root.messages : [];
    const messages: ChatMessage[] = msgRaw
      .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
      .map((o) => {
        const cloudId = nonEmptyId(o.cloudId) ?? crypto.randomUUID();
        const ts = Number(o.timestamp);
        return {
          id: cloudId,
          cloudId,
          sender: String(o.sender ?? ''),
          senderUid: nonEmptyId(o.senderUid),
          messageText: String(o.messageText ?? ''),
          timestamp: Number.isFinite(ts) && ts > 0 ? ts : Date.now(),
          isFinancial: Boolean(o.isFinancial),
          detectedAmount: typeof o.detectedAmount === 'number' ? o.detectedAmount : undefined,
          detectedCategory:
            typeof o.detectedCategory === 'string' ? o.detectedCategory : undefined,
          detectedType:
            o.detectedType === TRANSACTION_TYPES.INCOME ||
            o.detectedType === TRANSACTION_TYPES.EXPENSE
              ? o.detectedType
              : undefined,
          detectedCount: typeof o.detectedCount === 'number' ? o.detectedCount : undefined,
          hasMixedTypes: typeof o.hasMixedTypes === 'boolean' ? o.hasMixedTypes : undefined,
          detectedBy:
            o.detectedBy === 'AI'
              ? ('AI' as const)
              : o.detectedBy === 'HEURISTIK'
                ? ('HEURISTIK' as const)
                : undefined,
          replyToSender: typeof o.replyToSender === 'string' ? o.replyToSender : undefined,
          replyToText: typeof o.replyToText === 'string' ? o.replyToText : undefined,
          editedAt: typeof o.editedAt === 'number' ? o.editedAt : undefined,
          sourceMessageCloudId: nonEmptyId(o.sourceMessageCloudId),
          deliveryStatus: 'SYNCED' as const,
        };
      })
      .sort((a, b) => a.timestamp - b.timestamp);

    return {
      messages,
      transactions,
      familyId: nonEmptyId(root.familyId) ?? null,
      formatVersion: format,
    };
  } catch {
    return null;
  }
}

export function triggerFileDownload(filename: string, content: string, mimeType: string): void {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
