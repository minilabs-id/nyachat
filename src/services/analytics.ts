import {
  CATEGORY_COLORS_DARK,
  CATEGORY_COLORS_LIGHT,
  TRANSACTION_TYPES,
} from '../constants/nyachat';
import type { FinancialTransaction } from '../types/models';
import { formatRupiah } from '../utils/currency';

export interface FinancialInsights {
  totalIncome: number;
  totalExpense: number;
  expenseChangePct: number;
  topExpenseCategory: string | null;
  topExpenseAmount: number;
  topExpensePct: number;
  biggestSingleDesc: string | null;
  biggestSingleAmount: number;
  topSpender: string | null;
  topSpenderAmount: number;
  transactionCount: number;
  savingsRate: number;
  expenseRate: number;
}

export interface MonthlySummary {
  year: number;
  month: number; // 1..12
  income: number;
  expense: number;
  balance: number;
  label: string;
}

export interface CategoryBreakdownItem {
  category: string;
  amount: number;
  percentage: number;
  color: string;
  trendText: string | null;
  trendKind: 'up' | 'down' | 'new' | null;
}

export function computeFinancialInsights(
  transactions: FinancialTransaction[],
  nowMillis = Date.now()
): FinancialInsights {
  const windowDate = new Date(nowMillis);
  windowDate.setDate(windowDate.getDate() - 30);
  const windowStart = windowDate.getTime();
  windowDate.setDate(windowDate.getDate() - 30);
  const prevStart = windowDate.getTime();

  const expenses = transactions.filter((t) => t.type === TRANSACTION_TYPES.EXPENSE);
  const totalIncome = transactions
    .filter((t) => t.type === TRANSACTION_TYPES.INCOME)
    .reduce((s, t) => s + t.amount, 0);
  const totalExpense = expenses.reduce((s, t) => s + t.amount, 0);

  const current = expenses
    .filter((t) => t.timestamp >= windowStart)
    .reduce((s, t) => s + t.amount, 0);
  const previous = expenses
    .filter((t) => t.timestamp >= prevStart && t.timestamp < windowStart)
    .reduce((s, t) => s + t.amount, 0);
  const expenseChangePct = previous > 0 ? (current - previous) / previous : 0;

  const byCat = new Map<string, number>();
  for (const e of expenses) {
    byCat.set(e.category, (byCat.get(e.category) ?? 0) + e.amount);
  }
  let topExpenseCategory: string | null = null;
  let topExpenseAmount = 0;
  for (const [cat, amt] of byCat.entries()) {
    if (amt > topExpenseAmount) {
      topExpenseAmount = amt;
      topExpenseCategory = cat;
    }
  }
  const topExpensePct = totalExpense > 0 ? topExpenseAmount / totalExpense : 0;

  const biggest = expenses.reduce<FinancialTransaction | null>(
    (best, cur) => (!best || cur.amount > best.amount ? cur : best),
    null
  );

  const bySpender = new Map<string, number>();
  for (const e of expenses) {
    bySpender.set(e.loggedBy, (bySpender.get(e.loggedBy) ?? 0) + e.amount);
  }
  let topSpender: string | null = null;
  let topSpenderAmount = 0;
  for (const [sp, amt] of bySpender.entries()) {
    if (amt > topSpenderAmount) {
      topSpenderAmount = amt;
      topSpender = sp;
    }
  }

  return {
    totalIncome,
    totalExpense,
    expenseChangePct,
    topExpenseCategory,
    topExpenseAmount,
    topExpensePct,
    biggestSingleDesc: biggest?.description ?? null,
    biggestSingleAmount: biggest?.amount ?? 0,
    topSpender,
    topSpenderAmount,
    transactionCount: transactions.length,
    savingsRate: totalIncome > 0 ? (totalIncome - totalExpense) / totalIncome : 0,
    expenseRate: totalIncome > 0 ? totalExpense / totalIncome : 0,
  };
}

export function trendText(pct: number): string {
  if (pct > 0.001) return `naik ${Math.trunc(pct * 100)}%`;
  if (pct < -0.001) return `turun ${Math.trunc(Math.abs(pct) * 100)}%`;
  return 'stagnan (0%)';
}

export function describeInsightsForPrompt(ins: FinancialInsights): string {
  const lines = [
    `- Kategori pengeluaran terbesar: ${ins.topExpenseCategory ?? 'tidak ada'} (Rp ${Math.trunc(ins.topExpenseAmount)}, ${Math.trunc(ins.topExpensePct * 100)}% dari total).`,
    `- Pengeluaran tunggal terbesar: ${ins.biggestSingleDesc ?? '-'} (Rp ${Math.trunc(ins.biggestSingleAmount)}).`,
  ];
  if (ins.topSpender) {
    lines.push(`- Pengeluaran terbesar: ${ins.topSpender} (Rp ${Math.trunc(ins.topSpenderAmount)}).`);
  }
  lines.push(`- Perubahan pengeluaran 30 hari terakhir vs sebelumnya: ${trendText(ins.expenseChangePct)}.`);
  lines.push(`- Jumlah transaksi terdata: ${ins.transactionCount}.`);
  return lines.join('\n');
}

function weekStartDateOf(timestamp: number): Date {
  const d = new Date(timestamp);
  d.setHours(0, 0, 0, 0);
  while (d.getDay() !== 1) {
    d.setDate(d.getDate() - 1);
  }
  return d;
}

export function generateWeeklyInsights(
  transactions: FinancialTransaction[],
  now = Date.now()
): string[] {
  if (transactions.length === 0) return [];
  const insights: string[] = [];

  const nowDate = new Date(now);
  const dayOfMonth = nowDate.getDate();
  const monthStart = new Date(nowDate.getFullYear(), nowDate.getMonth(), 1).getTime();
  const monthEnd = new Date(nowDate.getFullYear(), nowDate.getMonth() + 1, 1).getTime();
  const monthTxs = transactions.filter((t) => t.timestamp >= monthStart && t.timestamp < monthEnd);

  const thisWeekDate = weekStartDateOf(now);
  const thisWeekStart = thisWeekDate.getTime();
  const nextWeekDate = new Date(thisWeekDate);
  nextWeekDate.setDate(nextWeekDate.getDate() + 7);
  const nextWeekStart = nextWeekDate.getTime();

  const lastWeekDate = new Date(thisWeekDate);
  lastWeekDate.setDate(lastWeekDate.getDate() - 7);
  const lastWeekStart = lastWeekDate.getTime();

  const expenseBetween = (start: number, end: number) =>
    transactions
      .filter(
        (t) =>
          t.type === TRANSACTION_TYPES.EXPENSE &&
          t.timestamp >= start &&
          t.timestamp < end
      )
      .reduce((s, t) => s + t.amount, 0);

  const thisWeekExpense = expenseBetween(thisWeekStart, nextWeekStart);
  const lastWeekExpense = expenseBetween(lastWeekStart, thisWeekStart);

  if (thisWeekExpense > 0 && lastWeekExpense > 0) {
    const pct = Math.round(((thisWeekExpense - lastWeekExpense) / lastWeekExpense) * 100);
    if (pct >= 1000) {
      insights.push(
        `Pengeluaran minggu ini ${formatRupiah(thisWeekExpense)}, naik tajam dibanding minggu lalu.`
      );
    } else if (pct > 0) {
      insights.push(
        `Pengeluaran minggu ini ${formatRupiah(thisWeekExpense)}, naik ${pct}% dibanding minggu lalu.`
      );
    } else if (pct < 0) {
      insights.push(
        `Pengeluaran minggu ini ${formatRupiah(thisWeekExpense)}, turun ${-pct}% dibanding minggu lalu. Pertahankan!`
      );
    } else {
      insights.push(
        `Pengeluaran minggu ini ${formatRupiah(thisWeekExpense)}, sama dengan minggu lalu.`
      );
    }
  }

  const monthIncome = monthTxs
    .filter((t) => t.type === TRANSACTION_TYPES.INCOME)
    .reduce((s, t) => s + t.amount, 0);
  const monthExpense = monthTxs
    .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
    .reduce((s, t) => s + t.amount, 0);

  if (monthIncome > 0) {
    const rate = Math.round(((monthIncome - monthExpense) / monthIncome) * 100);
    insights.push(
      `Rasio tabungan bulan ini ${rate}% dari pemasukan ${formatRupiah(monthIncome)}.`
    );
  }

  const byCat = new Map<string, number>();
  for (const t of monthTxs) {
    if (t.type === TRANSACTION_TYPES.EXPENSE) {
      byCat.set(t.category, (byCat.get(t.category) ?? 0) + t.amount);
    }
  }
  let topCat: [string, number] | null = null;
  for (const entry of byCat.entries()) {
    if (!topCat || entry[1] > topCat[1]) topCat = entry;
  }
  if (topCat && monthExpense > 0) {
    const share = Math.round((topCat[1] / monthExpense) * 100);
    insights.push(
      `Kategori terboros bulan ini: ${topCat[0]} (${formatRupiah(topCat[1])}, ${share}% dari pengeluaran).`
    );
  }

  const largest = monthTxs
    .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
    .reduce<FinancialTransaction | null>(
      (best, cur) => (!best || cur.amount > best.amount ? cur : best),
      null
    );
  if (largest) {
    insights.push(
      `Pengeluaran terbesar bulan ini: ${largest.description} (${formatRupiah(largest.amount)}).`
    );
  }

  if (monthExpense > 0 && dayOfMonth > 0) {
    insights.push(
      `Rata-rata pengeluaran harian bulan ini ${formatRupiah(monthExpense / dayOfMonth)}.`
    );
  }

  return insights.slice(0, 5);
}

export function groupTransactionsByMonth(
  transactions: FinancialTransaction[]
): MonthlySummary[] {
  const map = new Map<string, { year: number; month: number; income: number; expense: number }>();
  for (const tx of transactions) {
    const d = new Date(tx.timestamp);
    const year = d.getFullYear();
    const month = d.getMonth() + 1;
    const key = `${year}-${month}`;
    const entry = map.get(key) ?? { year, month, income: 0, expense: 0 };
    if (tx.type === TRANSACTION_TYPES.INCOME) entry.income += tx.amount;
    else entry.expense += tx.amount;
    map.set(key, entry);
  }

  return Array.from(map.values())
    .sort((a, b) => b.year * 100 + b.month - (a.year * 100 + a.month))
    .map((m) => ({
      ...m,
      balance: m.income - m.expense,
      label: `${String(m.month).padStart(2, '0')}/${m.year}`,
    }));
}

export function topExpenseCategoryForMonth(
  month: MonthlySummary,
  transactions: FinancialTransaction[]
): string | null {
  const map = new Map<string, number>();
  for (const tx of transactions) {
    if (tx.type !== TRANSACTION_TYPES.EXPENSE) continue;
    const d = new Date(tx.timestamp);
    if (d.getFullYear() === month.year && d.getMonth() + 1 === month.month) {
      map.set(tx.category, (map.get(tx.category) ?? 0) + tx.amount);
    }
  }
  let top: string | null = null;
  let max = 0;
  for (const [cat, amt] of map.entries()) {
    if (amt > max) {
      max = amt;
      top = cat;
    }
  }
  return top;
}

export function buildCategoryBreakdown(
  currentExpenses: FinancialTransaction[],
  previousMonthExpenses: FinancialTransaction[] | null,
  isDark: boolean
): CategoryBreakdownItem[] {
  const total = currentExpenses.reduce((s, t) => s + t.amount, 0);
  if (total <= 0) return [];

  const totals = new Map<string, number>();
  for (const tx of currentExpenses) {
    totals.set(tx.category, (totals.get(tx.category) ?? 0) + tx.amount);
  }

  const prevTotals = new Map<string, number>();
  if (previousMonthExpenses) {
    for (const tx of previousMonthExpenses) {
      prevTotals.set(tx.category, (prevTotals.get(tx.category) ?? 0) + tx.amount);
    }
  }

  const sorted = Array.from(totals.entries()).sort((a, b) => b[1] - a[1]);
  const palette = isDark ? CATEGORY_COLORS_DARK : CATEGORY_COLORS_LIGHT;

  const top7 = sorted.slice(0, 7);
  const rest = sorted.slice(7);

  const items: CategoryBreakdownItem[] = top7.map(([category, amount], idx) => {
    let trend: string | null = null;
    let trendKind: 'up' | 'down' | 'new' | null = null;
    if (previousMonthExpenses !== null && previousMonthExpenses.length > 0) {
      const prev = prevTotals.get(category) ?? 0;
      if (prev <= 0) {
        trend = 'Baru';
        trendKind = 'new';
      } else {
        const delta = Math.round(((amount - prev) / prev) * 100);
        if (delta > 0) {
          trend = `+${delta}%`;
          trendKind = 'up';
        } else if (delta < 0) {
          trend = `${delta}%`;
          trendKind = 'down';
        }
      }
    }
    return {
      category,
      amount,
      percentage: (amount / total) * 100,
      color: palette[idx % 7],
      trendText: trend,
      trendKind,
    };
  });

  if (rest.length > 0) {
    const restSum = rest.reduce((s, [, a]) => s + a, 0);
    items.push({
      category: 'Lainnya',
      amount: restSum,
      percentage: (restSum / total) * 100,
      color: palette[7],
      trendText: null,
      trendKind: null,
    });
  }

  return items;
}

export function answerFinancialQuestionFromData(
  question: string,
  transactions: FinancialTransaction[],
  nowMs = Date.now()
): string {
  const lower = question.toLowerCase();
  const now = new Date(nowMs);
  const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const yesterdayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1).getTime();
  const weekStart = weekStartDateOf(nowMs).getTime();
  const monthStart = new Date(now.getFullYear(), now.getMonth(), 1).getTime();
  const prevMonthStart = new Date(now.getFullYear(), now.getMonth() - 1, 1).getTime();

  let scoped = transactions;
  let periodLabel = 'keseluruhan';
  if (lower.includes('hari ini')) {
    scoped = transactions.filter((t) => t.timestamp >= todayStart);
    periodLabel = 'hari ini';
  } else if (lower.includes('kemarin')) {
    scoped = transactions.filter((t) => t.timestamp >= yesterdayStart && t.timestamp < todayStart);
    periodLabel = 'kemarin';
  } else if (lower.includes('minggu ini') || lower.includes('pekan ini')) {
    scoped = transactions.filter((t) => t.timestamp >= weekStart);
    periodLabel = 'minggu ini';
  } else if (lower.includes('bulan lalu')) {
    scoped = transactions.filter((t) => t.timestamp >= prevMonthStart && t.timestamp < monthStart);
    periodLabel = 'bulan lalu';
  } else if (lower.includes('bulan ini')) {
    scoped = transactions.filter((t) => t.timestamp >= monthStart);
    periodLabel = 'bulan ini';
  }

  const income = scoped
    .filter((t) => t.type === TRANSACTION_TYPES.INCOME)
    .reduce((s, t) => s + t.amount, 0);
  const expense = scoped
    .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
    .reduce((s, t) => s + t.amount, 0);
  const balance = income - expense;

  const byCat = new Map<string, number>();
  for (const t of scoped) {
    if (t.type === TRANSACTION_TYPES.EXPENSE) {
      byCat.set(t.category, (byCat.get(t.category) ?? 0) + t.amount);
    }
  }
  const topCat = Array.from(byCat.entries()).sort((a, b) => b[1] - a[1])[0];

  if (lower.includes('terbesar') || lower.includes('terboros')) {
    if (!topCat) return `Belum ada pengeluaran tercatat untuk ${periodLabel}.`;
    return `Pengeluaran terbesar ${periodLabel} adalah ${topCat[0]} sebesar ${formatRupiah(topCat[1])}.`;
  }

  return `Ringkasan keuangan ${periodLabel}: Pemasukan ${formatRupiah(income)}, Pengeluaran ${formatRupiah(expense)}, Sisa Saldo ${formatRupiah(balance)}${topCat ? ` (pos terbesar: ${topCat[0]} ${formatRupiah(topCat[1])})` : ''}.`;
}
