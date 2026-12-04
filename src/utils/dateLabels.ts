import type { FinancialTransaction } from '../types/models';

const MONTH_NAMES_ID = [
  'Januari',
  'Februari',
  'Maret',
  'April',
  'Mei',
  'Juni',
  'Juli',
  'Agustus',
  'September',
  'Oktober',
  'November',
  'Desember',
];

const SHORT_MONTHS_ID = [
  'Jan',
  'Feb',
  'Mar',
  'Apr',
  'Mei',
  'Jun',
  'Jul',
  'Agu',
  'Sep',
  'Okt',
  'Nov',
  'Des',
];

const DAY_NAMES_ID = [
  'Minggu',
  'Senin',
  'Selasa',
  'Rabu',
  'Kamis',
  'Jumat',
  'Sabtu',
];

export function isSameDay(a: number, b: number): boolean {
  const da = new Date(a);
  const db = new Date(b);
  return (
    da.getFullYear() === db.getFullYear() &&
    da.getMonth() === db.getMonth() &&
    da.getDate() === db.getDate()
  );
}

export function dayLabel(
  timestamp: number,
  todayLabel = 'Hari Ini',
  yesterdayLabel = 'Kemarin'
): string {
  const now = new Date();
  const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const yesterdayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1).getTime();

  const d = new Date(timestamp);
  const targetStart = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();

  if (targetStart === todayStart) return todayLabel;
  if (targetStart === yesterdayStart) return yesterdayLabel;

  const dayName = DAY_NAMES_ID[d.getDay()];
  const dd = String(d.getDate()).padStart(2, '0');
  const mon = SHORT_MONTHS_ID[d.getMonth()];
  const yyyy = d.getFullYear();
  return `${dayName}, ${dd} ${mon} ${yyyy}`;
}

export function formatClockTime(millis: number): string {
  const d = new Date(millis);
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
}

export function formatMonthYear(year: number, monthIndex0: number): string {
  return `${MONTH_NAMES_ID[monthIndex0]} ${year}`;
}

export function formatBackupTime(timestampOrIso: number | string): string {
  const d = typeof timestampOrIso === 'number' ? new Date(timestampOrIso) : new Date(timestampOrIso);
  if (Number.isNaN(d.getTime())) return String(timestampOrIso);
  const day = d.getDate();
  const mon = SHORT_MONTHS_ID[d.getMonth()];
  const yyyy = d.getFullYear();
  return `${day} ${mon} ${yyyy} · ${formatClockTime(d.getTime())}`;
}

export function formatExportDate(timestamp: number): string {
  const d = new Date(timestamp);
  const yyyy = d.getFullYear();
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const dd = String(d.getDate()).padStart(2, '0');
  return `${yyyy}-${mm}-${dd} ${formatClockTime(timestamp)}`;
}

export function formatTimestampForFile(ts = Date.now()): string {
  const d = new Date(ts);
  const yyyy = d.getFullYear();
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const dd = String(d.getDate()).padStart(2, '0');
  const hh = String(d.getHours()).padStart(2, '0');
  const min = String(d.getMinutes()).padStart(2, '0');
  const sec = String(d.getSeconds()).padStart(2, '0');
  return `${yyyy}${mm}${dd}-${hh}${min}${sec}`;
}

export function toDateInputValue(ts: number): string {
  const d = new Date(ts);
  const yyyy = d.getFullYear();
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const dd = String(d.getDate()).padStart(2, '0');
  return `${yyyy}-${mm}-${dd}`;
}

export function parseDateInputValue(value: string, preserveTimeFrom?: number): number {
  const [y, m, d] = value.split('-').map(Number);
  if (!y || !m || !d) return preserveTimeFrom ?? Date.now();
  const base = new Date(preserveTimeFrom ?? Date.now());
  base.setFullYear(y, m - 1, d);
  return base.getTime();
}

export type TransactionRow =
  | { kind: 'header'; key: string; label: string }
  | { kind: 'item'; key: string; transaction: FinancialTransaction };

export function buildTransactionRows(
  transactions: FinancialTransaction[],
  todayLabel = 'Hari Ini',
  yesterdayLabel = 'Kemarin'
): TransactionRow[] {
  const rows: TransactionRow[] = [];
  transactions.forEach((tx, index) => {
    const prev = index > 0 ? transactions[index - 1] : null;
    if (!prev || !isSameDay(prev.timestamp, tx.timestamp)) {
      rows.push({
        kind: 'header',
        key: `txday_${tx.timestamp}_${index}`,
        label: dayLabel(tx.timestamp, todayLabel, yesterdayLabel),
      });
    }
    rows.push({
      kind: 'item',
      key: tx.id,
      transaction: tx,
    });
  });
  return rows;
}
