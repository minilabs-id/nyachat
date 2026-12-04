import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  ChevronLeft,
  ChevronRight,
  MoreVertical,
  Pencil,
  Plus,
  Trash2,
  Wallet,
  X,
} from 'lucide-react';
import { TRANSACTION_TYPES } from '../constants/nyachat';
import { useNyaChat } from '../context/NyaChatContext';
import { isAiAvailable } from '../services/aiService';
import {
  buildCategoryBreakdown,
  generateWeeklyInsights,
} from '../services/analytics';
import type { FinancialTransaction } from '../types/models';
import { formatCompactRupiah, formatRupiah } from '../utils/currency';
import { buildTransactionRows, formatMonthYear } from '../utils/dateLabels';
import { CategoryIcon } from './CategoryIcon';
import {
  BalanceBannerCard,
  InsightsAiCard,
  RekapCategoryBreakdown,
} from './RekapCharts';

type TypeFilter = 'ALL' | 'EXPENSE' | 'INCOME';

export function RekapScreen() {
  const {
    transactions,
    settings,
    syncState,
    lastSyncedAt,
    openSheet,
    openEditTransaction,
    deleteTransaction,
    openAuditReport,
    openMonthlyReport,
    highlightedTransactionId,
    clearHighlightedTransaction,
  } = useNyaChat();

  const [selectedMonth, setSelectedMonth] = useState<{ year: number; month: number } | null>(() => {
    const now = new Date();
    return { year: now.getFullYear(), month: now.getMonth() };
  });
  const [typeFilter, setTypeFilter] = useState<TypeFilter>('ALL');
  const [selectedCategory, setSelectedCategory] = useState<string | null>(null);
  const [expandedTxIds, setExpandedTxIds] = useState<Record<string, boolean>>({});
  const [openMenuTxId, setOpenMenuTxId] = useState<string | null>(null);
  const [deletingTx, setDeletingTx] = useState<FinancialTransaction | null>(null);
  const [bannerCompact, setBannerCompact] = useState(false);

  const scrollRef = useRef<HTMLDivElement | null>(null);
  const bannerRef = useRef<HTMLDivElement | null>(null);
  const txRowRefs = useRef<Record<string, HTMLDivElement | null>>({});
  const lastHandledHighlightRef = useRef<string | null>(null);

  // If navigated from chat financial badge, switch to that month and scroll to transaction
  useEffect(() => {
    if (!highlightedTransactionId) {
      lastHandledHighlightRef.current = null;
      return;
    }
    if (lastHandledHighlightRef.current === highlightedTransactionId) return;
    const target = transactions.find((t) => t.id === highlightedTransactionId);
    if (!target) return;

    lastHandledHighlightRef.current = highlightedTransactionId;
    const d = new Date(target.timestamp);
    setSelectedMonth({ year: d.getFullYear(), month: d.getMonth() });
    setTypeFilter('ALL');
    setSelectedCategory(null);

    let clearTimer: number | undefined;
    const scrollTimer = window.setTimeout(() => {
      const el = txRowRefs.current[highlightedTransactionId];
      el?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      clearTimer = window.setTimeout(() => clearHighlightedTransaction(), 2200);
    }, 150);

    return () => {
      window.clearTimeout(scrollTimer);
      if (clearTimer !== undefined) window.clearTimeout(clearTimer);
    };
  }, [highlightedTransactionId, transactions, clearHighlightedTransaction]);

  const now = new Date();
  const isAtCurrentMonth =
    selectedMonth !== null &&
    selectedMonth.year === now.getFullYear() &&
    selectedMonth.month === now.getMonth();

  const stepPrevMonth = () => {
    setSelectedCategory(null);
    if (selectedMonth === null) {
      setSelectedMonth({ year: now.getFullYear(), month: now.getMonth() });
      return;
    }
    const d = new Date(selectedMonth.year, selectedMonth.month - 1, 1);
    setSelectedMonth({ year: d.getFullYear(), month: d.getMonth() });
  };

  const stepNextMonth = () => {
    setSelectedCategory(null);
    if (selectedMonth === null || isAtCurrentMonth) return;
    const d = new Date(selectedMonth.year, selectedMonth.month + 1, 1);
    setSelectedMonth({ year: d.getFullYear(), month: d.getMonth() });
  };

  const monthTransactions = useMemo(() => {
    const sorted = [...transactions].sort((a, b) => b.timestamp - a.timestamp);
    if (!selectedMonth) return sorted;
    return sorted.filter((t) => {
      const d = new Date(t.timestamp);
      return d.getFullYear() === selectedMonth.year && d.getMonth() === selectedMonth.month;
    });
  }, [transactions, selectedMonth]);

  const previousMonthExpenses = useMemo(() => {
    if (!selectedMonth) return null;
    const prevDate = new Date(selectedMonth.year, selectedMonth.month - 1, 1);
    return transactions.filter((t) => {
      if (t.type !== TRANSACTION_TYPES.EXPENSE) return false;
      const d = new Date(t.timestamp);
      return d.getFullYear() === prevDate.getFullYear() && d.getMonth() === prevDate.getMonth();
    });
  }, [transactions, selectedMonth]);

  const totalIncome = useMemo(
    () =>
      monthTransactions
        .filter((t) => t.type === TRANSACTION_TYPES.INCOME)
        .reduce((s, t) => s + t.amount, 0),
    [monthTransactions]
  );

  const totalExpense = useMemo(
    () =>
      monthTransactions
        .filter((t) => t.type === TRANSACTION_TYPES.EXPENSE)
        .reduce((s, t) => s + t.amount, 0),
    [monthTransactions]
  );

  const monthExpenses = useMemo(
    () => monthTransactions.filter((t) => t.type === TRANSACTION_TYPES.EXPENSE),
    [monthTransactions]
  );

  const categoryBreakdown = useMemo(
    () => buildCategoryBreakdown(monthExpenses, previousMonthExpenses, settings.isDarkMode),
    [monthExpenses, previousMonthExpenses, settings.isDarkMode]
  );

  const weeklyInsights = useMemo(
    () => generateWeeklyInsights(transactions),
    [transactions]
  );

  const filteredTransactions = useMemo(() => {
    return monthTransactions.filter((t) => {
      if (typeFilter === 'EXPENSE' && t.type !== TRANSACTION_TYPES.EXPENSE) return false;
      if (typeFilter === 'INCOME' && t.type !== TRANSACTION_TYPES.INCOME) return false;
      if (selectedCategory && t.category !== selectedCategory) return false;
      return true;
    });
  }, [monthTransactions, typeFilter, selectedCategory]);

  const rows = useMemo(
    () => buildTransactionRows(filteredTransactions),
    [filteredTransactions]
  );

  const handleScroll = () => {
    if (!scrollRef.current || !bannerRef.current) return;
    setBannerCompact(scrollRef.current.scrollTop > bannerRef.current.offsetHeight);
  };

  const aiEnabled = isAiAvailable(settings.geminiApiKey, settings.openRouterApiKey);

  return (
    <div className="relative flex h-full flex-col bg-bg">
      <div ref={scrollRef} onScroll={handleScroll} className="flex-1 overflow-y-auto px-3 py-4 sm:px-5 pb-24">
        <div className="mx-auto max-w-4xl space-y-4">
          {/* Month Stepper */}
          <div className="flex items-center justify-between rounded-2xl border border-outline-variant/60 bg-surface px-2 py-1.5">
            <button
              type="button"
              onClick={stepPrevMonth}
              aria-label="Bulan sebelumnya"
              className="flex h-10 w-10 items-center justify-center rounded-xl text-on-surface-variant hover:bg-surface-variant/60"
            >
              <ChevronLeft className="h-5 w-5" />
            </button>

            <button
              type="button"
              onClick={() => {
                setSelectedCategory(null);
                setSelectedMonth((prev) =>
                  prev === null ? { year: now.getFullYear(), month: now.getMonth() } : null
                );
              }}
              className="rounded-xl px-4 py-1.5 text-sm font-bold text-on-surface hover:bg-surface-variant/50 transition-colors"
            >
              {selectedMonth ? formatMonthYear(selectedMonth.year, selectedMonth.month) : 'Semua'}
            </button>

            <button
              type="button"
              onClick={stepNextMonth}
              disabled={selectedMonth === null || isAtCurrentMonth}
              aria-label="Bulan berikutnya"
              className="flex h-10 w-10 items-center justify-center rounded-xl text-on-surface-variant disabled:opacity-30 hover:bg-surface-variant/60"
            >
              <ChevronRight className="h-5 w-5" />
            </button>
          </div>

          {/* Balance Banner */}
          <div ref={bannerRef}>
            <BalanceBannerCard
              income={totalIncome}
              expense={totalExpense}
              syncState={syncState}
              lastSyncedAt={lastSyncedAt}
            />
          </div>

          {/* Category Donut Breakdown */}
          <RekapCategoryBreakdown
            items={categoryBreakdown}
            totalExpense={totalExpense}
            selectedCategory={selectedCategory}
            onSelectCategory={(cat) => {
              setSelectedCategory(cat);
              if (cat) setTypeFilter('EXPENSE');
            }}
          />

          {/* Automatic Weekly Insights + AI Reports */}
          <InsightsAiCard
            insights={weeklyInsights}
            aiAvailable={aiEnabled}
            onOpenMonthly={() => void openMonthlyReport()}
            onOpenAudit={() => void openAuditReport()}
          />

          {/* Sticky Filter Header + History */}
          <div className="sticky top-0 z-10 -mx-3 bg-bg/95 px-3 py-2.5 backdrop-blur-sm sm:-mx-5 sm:px-5 border-b border-outline-variant/40">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <h2 className="text-sm font-bold text-on-surface">📝 Riwayat Transaksi</h2>
                {bannerCompact && (
                  <span className="font-mono text-xs font-bold text-primary tabular-nums">
                    · {formatCompactRupiah(totalIncome - totalExpense)}
                  </span>
                )}
              </div>

              <button
                type="button"
                onClick={() => openSheet('addTx')}
                className="flex h-9 items-center gap-1.5 rounded-xl bg-primary px-3 text-xs font-bold text-on-primary hover:opacity-95"
              >
                <Plus className="h-4 w-4" />
                <span>Tambah</span>
              </button>
            </div>

            <div className="mt-2.5 flex flex-wrap items-center gap-2">
              <div className="grid flex-1 min-w-[240px] grid-cols-3 rounded-xl bg-surface-variant/70 p-1">
                {(
                  [
                    ['ALL', 'Semua'],
                    ['EXPENSE', 'Pengeluaran'],
                    ['INCOME', 'Pemasukan'],
                  ] as const
                ).map(([key, label]) => (
                  <button
                    key={key}
                    type="button"
                    onClick={() => {
                      setTypeFilter(key);
                      if (key === 'INCOME') setSelectedCategory(null);
                    }}
                    className={`rounded-lg py-1.5 text-xs font-semibold transition-colors ${
                      typeFilter === key
                        ? 'bg-surface text-on-surface shadow-xs'
                        : 'text-on-surface-variant hover:text-on-surface'
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>

              {selectedCategory && (
                <button
                  type="button"
                  onClick={() => setSelectedCategory(null)}
                  className="flex h-8 items-center gap-1.5 rounded-xl bg-primary-container px-3 text-xs font-semibold text-on-primary-container"
                >
                  <span>Filter: {selectedCategory}</span>
                  <X className="h-3.5 w-3.5" />
                </button>
              )}
            </div>
          </div>

          {/* Transaction List */}
          {rows.length === 0 ? (
            <div className="flex flex-col items-center justify-center rounded-3xl border border-dashed border-outline-variant bg-surface/60 px-6 py-12 text-center">
              <div className="mb-3 flex h-14 w-14 items-center justify-center rounded-2xl bg-surface-variant/70 text-on-surface-variant">
                <Wallet className="h-7 w-7" />
              </div>
              {monthTransactions.length > 0 ? (
                <>
                  <h3 className="text-sm font-bold text-on-surface">
                    Tidak ada hasil untuk filter ini
                  </h3>
                  <button
                    type="button"
                    onClick={() => {
                      setTypeFilter('ALL');
                      setSelectedCategory(null);
                    }}
                    className="mt-3 rounded-xl bg-primary-container px-4 py-2 text-xs font-bold text-on-primary-container"
                  >
                    Hapus filter
                  </button>
                </>
              ) : (
                <>
                  <h3 className="text-sm font-bold text-on-surface">Belum Ada Transaksi</h3>
                  <p className="mt-1 max-w-xs text-xs text-on-surface-variant">
                    Kirim pesan obrolan atau klik &lsquo;Tambah&rsquo; untuk mencatat transaksi finansial.
                  </p>
                </>
              )}
            </div>
          ) : (
            <div className="space-y-2">
              {rows.map((row) => {
                if (row.kind === 'header') {
                  return (
                    <div
                      key={row.key}
                      className="pt-2 pb-1 text-xs font-bold uppercase tracking-wider text-on-surface-variant"
                    >
                      {row.label}
                    </div>
                  );
                }

                const tx = row.transaction;
                const isIncome = tx.type === TRANSACTION_TYPES.INCOME;
                const isHighlighted = highlightedTransactionId === tx.id;
                const isExpanded = Boolean(expandedTxIds[tx.id]);
                const menuOpen = openMenuTxId === tx.id;

                return (
                  <div
                    key={row.key}
                    ref={(el) => {
                      txRowRefs.current[tx.id] = el;
                    }}
                    className={`relative flex items-start justify-between gap-3 rounded-2xl border p-3.5 transition-colors ${
                      isHighlighted
                        ? 'border-primary bg-primary-container/35'
                        : 'border-outline-variant/55 bg-surface'
                    }`}
                  >
                    <div className="flex min-w-0 flex-1 items-start gap-3">
                      <div
                        className={`mt-0.5 flex h-10 w-10 shrink-0 items-center justify-center rounded-xl ${
                          isIncome
                            ? 'bg-income-bg text-income'
                            : 'bg-expense-bg text-expense'
                        }`}
                      >
                        <CategoryIcon category={tx.category} className="h-5 w-5" />
                      </div>

                      <div className="min-w-0 flex-1">
                        <button
                          type="button"
                          onClick={() =>
                            setExpandedTxIds((prev) => ({ ...prev, [tx.id]: !prev[tx.id] }))
                          }
                          className="w-full text-left"
                        >
                          <p
                            className={`text-sm font-semibold text-on-surface ${
                              isExpanded ? '' : 'line-clamp-2'
                            }`}
                          >
                            {tx.description || tx.category}
                          </p>
                        </button>
                        <p className="mt-0.5 truncate text-xs text-on-surface-variant">
                          {tx.category} · {tx.loggedBy}
                        </p>
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-1">
                      <span
                        className={`font-mono text-sm font-bold tabular-nums ${
                          isIncome ? 'text-income' : 'text-expense'
                        }`}
                      >
                        {isIncome ? '+' : '-'} {formatRupiah(tx.amount)}
                      </span>

                      <div className="relative">
                        <button
                          type="button"
                          onClick={() => setOpenMenuTxId(menuOpen ? null : tx.id)}
                          aria-label="Aksi transaksi"
                          className="flex h-9 w-9 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant/60"
                        >
                          <MoreVertical className="h-4 w-4" />
                        </button>

                        {menuOpen && (
                          <div className="absolute right-0 top-10 z-20 w-36 rounded-xl border border-outline-variant bg-surface py-1 shadow-lg">
                            <button
                              type="button"
                              onClick={() => {
                                setOpenMenuTxId(null);
                                openEditTransaction(tx);
                              }}
                              className="flex w-full items-center gap-2 px-3 py-2 text-left text-xs font-medium text-on-surface hover:bg-surface-variant/60"
                            >
                              <Pencil className="h-3.5 w-3.5" /> Edit
                            </button>
                            <button
                              type="button"
                              onClick={() => {
                                setOpenMenuTxId(null);
                                setDeletingTx(tx);
                              }}
                              className="flex w-full items-center gap-2 px-3 py-2 text-left text-xs font-medium text-error hover:bg-error-container/40"
                            >
                              <Trash2 className="h-3.5 w-3.5" /> Hapus
                            </button>
                          </div>
                        )}
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>

      {/* Floating Action Button */}
      <button
        type="button"
        onClick={() => openSheet('addTx')}
        aria-label="Tambah Transaksi"
        className="absolute bottom-5 right-5 z-20 flex h-14 w-14 items-center justify-center rounded-2xl bg-primary text-on-primary shadow-lg hover:opacity-95 transition-opacity"
      >
        <Plus className="h-6 w-6" />
      </button>

      {/* Delete Transaction Confirm */}
      {deletingTx && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
        >
          <div className="w-full max-w-sm rounded-2xl border border-outline-variant/50 bg-surface p-5 shadow-xl">
            <h3 className="text-base font-bold text-on-surface">Hapus transaksi?</h3>
            <p className="mt-1.5 text-sm text-on-surface-variant">
              Transaksi ini akan dihapus permanen dari rekap.
            </p>
            <div className="mt-5 flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setDeletingTx(null)}
                className="rounded-xl px-4 py-2 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant/60"
              >
                Batal
              </button>
              <button
                type="button"
                onClick={() => {
                  const id = deletingTx.id;
                  setDeletingTx(null);
                  deleteTransaction(id);
                }}
                className="rounded-xl bg-error px-4 py-2 text-sm font-semibold text-white"
              >
                Hapus
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
