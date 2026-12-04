import {
  ArrowDownLeft,
  ArrowUpRight,
  Calendar,
  CloudOff,
  Lightbulb,
  RefreshCw,
  Sparkles,
  WifiOff,
} from 'lucide-react';
import type { CategoryBreakdownItem } from '../services/analytics';
import type { SyncState } from '../types/models';
import { formatCompactRupiah, formatRupiah } from '../utils/currency';
import { formatClockTime } from '../utils/dateLabels';

export function BalanceBannerCard({
  income,
  expense,
  syncState,
  lastSyncedAt,
}: {
  income: number;
  expense: number;
  syncState: SyncState;
  lastSyncedAt: number | null;
}) {
  const balance = income - expense;

  return (
    <section className="rounded-3xl border border-outline-variant/60 bg-surface p-5 shadow-xs">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <p className="text-xs font-semibold uppercase tracking-wider text-on-surface-variant">
            Total Saldo
          </p>
          <p
            className={`mt-1 font-mono text-2xl sm:text-3xl font-extrabold tabular-nums ${
              balance < 0 ? 'text-expense' : 'text-on-surface'
            }`}
          >
            {formatRupiah(balance)}
          </p>
        </div>

        {/* Honest SyncIndicator */}
        <div className="flex items-center gap-1.5 text-xs font-medium text-on-surface-variant">
          {syncState === 'SYNCING' ? (
            <>
              <RefreshCw className="h-3.5 w-3.5 animate-spin text-tertiary" />
              <span>Menyinkronkan…</span>
            </>
          ) : syncState === 'OFFLINE' ? (
            <>
              <WifiOff className="h-3.5 w-3.5 text-on-surface-variant" />
              <span>Mode offline</span>
            </>
          ) : syncState === 'ERROR' ? (
            <>
              <CloudOff className="h-3.5 w-3.5 text-expense" />
              <span className="text-expense">Belum sinkron</span>
            </>
          ) : (
            <>
              <span className="inline-block h-2 w-2 rounded-full bg-income" />
              <span>
                Tersinkron{lastSyncedAt ? ` · ${formatClockTime(lastSyncedAt)}` : ''}
              </span>
            </>
          )}
        </div>
      </div>

      <div className="mt-4 grid grid-cols-2 gap-3 border-t border-outline-variant/50 pt-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-income-bg text-income">
            <ArrowDownLeft className="h-4 w-4" />
          </div>
          <div className="min-w-0">
            <p className="text-[11px] font-medium text-on-surface-variant">Pemasukan</p>
            <p className="truncate font-mono text-sm sm:text-base font-bold text-income tabular-nums">
              {formatRupiah(income)}
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-expense-bg text-expense">
            <ArrowUpRight className="h-4 w-4" />
          </div>
          <div className="min-w-0">
            <p className="text-[11px] font-medium text-on-surface-variant">Pengeluaran</p>
            <p className="truncate font-mono text-sm sm:text-base font-bold text-expense tabular-nums">
              {formatRupiah(expense)}
            </p>
          </div>
        </div>
      </div>
    </section>
  );
}

export function RekapCategoryBreakdown({
  items,
  totalExpense,
  selectedCategory,
  onSelectCategory,
}: {
  items: CategoryBreakdownItem[];
  totalExpense: number;
  selectedCategory: string | null;
  onSelectCategory: (cat: string | null) => void;
}) {
  if (items.length === 0 || totalExpense <= 0) return null;

  const size = 180;
  const strokeWidth = 28;
  const radius = (size - strokeWidth) / 2;
  const circumference = 2 * Math.PI * radius;

  let cumulative = 0;
  const activeItem = selectedCategory
    ? items.find((i) => i.category === selectedCategory)
    : null;

  return (
    <section className="rounded-3xl border border-outline-variant/60 bg-surface p-5 shadow-xs">
      <h2 className="text-sm font-bold text-on-surface">📊 Alokasi Pengeluaran</h2>

      <div className="mt-4 flex flex-col items-center gap-6 sm:flex-row sm:items-center">
        {/* SVG Donut Chart */}
        <div className="relative flex shrink-0 items-center justify-center" style={{ width: size, height: size }}>
          <svg
            width={size}
            height={size}
            viewBox={`0 0 ${size} ${size}`}
            className="-rotate-90"
            role="img"
            aria-label={`Ringkasan pengeluaran per kategori: ${items
              .map((i) => `${i.category} ${Math.round(i.percentage)} persen`)
              .join(', ')}`}
          >
            {items.map((item) => {
              const frac = item.amount / totalExpense;
              const dashLen = Math.max(0, frac * circumference - (items.length > 1 ? 3 : 0));
              const dashOffset = -cumulative * circumference;
              cumulative += frac;
              const isSelected = selectedCategory === item.category;
              const dimmed = selectedCategory !== null && !isSelected;

              return (
                <circle
                  key={item.category}
                  cx={size / 2}
                  cy={size / 2}
                  r={radius}
                  fill="transparent"
                  stroke={item.color}
                  strokeWidth={isSelected ? strokeWidth + 4 : strokeWidth}
                  strokeDasharray={`${dashLen} ${circumference}`}
                  strokeDashoffset={dashOffset}
                  strokeLinecap="butt"
                  opacity={dimmed ? 0.32 : 1}
                  className="cursor-pointer transition-opacity"
                  onClick={() =>
                    item.category !== 'Lainnya' &&
                    onSelectCategory(isSelected ? null : item.category)
                  }
                />
              );
            })}
          </svg>

          <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center px-4 text-center">
            <span className="text-[10px] font-semibold uppercase tracking-wider text-on-surface-variant">
              {activeItem ? activeItem.category : 'Total Pengeluaran'}
            </span>
            <span className="mt-0.5 font-mono text-sm font-extrabold text-on-surface tabular-nums">
              {formatCompactRupiah(activeItem ? activeItem.amount : totalExpense)}
            </span>
            {activeItem && (
              <span className="text-[11px] font-bold text-primary tabular-nums">
                {Math.round(activeItem.percentage)}%
              </span>
            )}
          </div>
        </div>

        {/* Category Progress Rows */}
        <div className="w-full flex-1 space-y-2.5">
          {items.map((item) => {
            const isSelected = selectedCategory === item.category;
            const clickable = item.category !== 'Lainnya';
            return (
              <button
                key={item.category}
                type="button"
                disabled={!clickable}
                onClick={() => clickable && onSelectCategory(isSelected ? null : item.category)}
                className={`w-full rounded-xl p-2 text-left transition-colors ${
                  isSelected
                    ? 'bg-primary-container/45 ring-1 ring-primary'
                    : clickable
                      ? 'hover:bg-surface-variant/45'
                      : 'cursor-default'
                }`}
              >
                <div className="flex items-center justify-between gap-2 text-xs">
                  <span className="flex items-center gap-2 min-w-0">
                    <span
                      className="h-2.5 w-2.5 shrink-0 rounded-full"
                      style={{ backgroundColor: item.color }}
                    />
                    <span className="truncate font-semibold text-on-surface">{item.category}</span>
                    {item.trendText && (
                      <span
                        className={`shrink-0 font-bold tabular-nums ${
                          item.trendKind === 'up'
                            ? 'text-expense'
                            : item.trendKind === 'down'
                              ? 'text-income'
                              : 'text-primary'
                        }`}
                      >
                        {item.trendText}
                      </span>
                    )}
                  </span>
                  <span className="shrink-0 font-mono font-bold text-on-surface tabular-nums">
                    {formatRupiah(item.amount)} · {Math.round(item.percentage)}%
                  </span>
                </div>
                <div className="mt-1.5 h-1.5 w-full overflow-hidden rounded-full bg-surface-variant/70">
                  <div
                    className="h-full rounded-full transition-all"
                    style={{
                      width: `${Math.max(3, item.percentage)}%`,
                      backgroundColor: item.color,
                    }}
                  />
                </div>
              </button>
            );
          })}
        </div>
      </div>
    </section>
  );
}

export function InsightsAiCard({
  insights,
  aiAvailable,
  onOpenMonthly,
  onOpenAudit,
}: {
  insights: string[];
  aiAvailable: boolean;
  onOpenMonthly: () => void;
  onOpenAudit: () => void;
}) {
  return (
    <section className="rounded-3xl border border-ai/25 bg-surface p-5 shadow-xs">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-ai/12 text-ai">
            <Lightbulb className="h-4 w-4" />
          </div>
          <div>
            <h2 className="text-sm font-bold text-on-surface">Insight Otomatis</h2>
            <p className="text-xs text-on-surface-variant">
              Tren &amp; pola keuanganmu, dihitung langsung di perangkat
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={onOpenMonthly}
            className="flex h-9 items-center gap-1.5 rounded-xl border border-ai/40 px-3 text-xs font-semibold text-ai-text hover:bg-ai/10 transition-colors"
          >
            <Calendar className="h-3.5 w-3.5" />
            <span>Bulanan</span>
          </button>
          <button
            type="button"
            onClick={onOpenAudit}
            className="flex h-9 items-center gap-1.5 rounded-xl bg-ai-accent px-3.5 text-xs font-semibold text-ai-on-container hover:opacity-95 transition-opacity"
          >
            <Sparkles className="h-3.5 w-3.5" />
            <span>Evaluasi</span>
          </button>
        </div>
      </div>

      {insights.length > 0 && (
        <ul className="mt-4 space-y-2 border-t border-outline-variant/45 pt-3.5">
          {insights.map((line, i) => (
            <li key={i} className="flex items-start gap-2 text-xs leading-relaxed text-on-surface">
              <span className="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-ai" />
              <span>{line}</span>
            </li>
          ))}
        </ul>
      )}

      {!aiAvailable && (
        <p className="mt-3 text-[11px] text-on-surface-variant">
          Tambahkan kunci Gemini atau OpenRouter di Pengaturan untuk evaluasi AI mendalam — laporan tetap berjalan lokal saat offline.
        </p>
      )}
    </section>
  );
}
