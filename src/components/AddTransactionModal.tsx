import React, { useState } from 'react';
import { X } from 'lucide-react';
import {
  CATEGORIES,
  EXPENSE_CATEGORIES,
  INCOME_CATEGORIES,
  TRANSACTION_TYPES,
} from '../constants/nyachat';
import { useNyaChat } from '../context/NyaChatContext';
import type { TransactionType } from '../types/models';
import { formatGroupedNumber, parseGroupedInput } from '../utils/currency';
import { parseDateInputValue, toDateInputValue } from '../utils/dateLabels';

export function AddTransactionModal() {
  const {
    editingTransaction,
    closeSheet,
    addManualTransaction,
    updateTransaction,
  } = useNyaChat();

  const isEdit = Boolean(editingTransaction);
  const [type, setType] = useState<TransactionType>(
    editingTransaction?.type ?? TRANSACTION_TYPES.EXPENSE
  );
  const [amountRaw, setAmountRaw] = useState<string>(
    editingTransaction ? formatGroupedNumber(editingTransaction.amount) : ''
  );
  const [description, setDescription] = useState<string>(
    editingTransaction?.description ?? ''
  );
  const [category, setCategory] = useState<string>(
    editingTransaction?.category ?? CATEGORIES.MISC
  );
  const [dateStr, setDateStr] = useState<string>(
    toDateInputValue(editingTransaction?.timestamp ?? Date.now())
  );

  const categoryOptions =
    type === TRANSACTION_TYPES.INCOME ? INCOME_CATEGORIES : EXPENSE_CATEGORIES;

  const amountValue = parseGroupedInput(amountRaw);
  const isValid = amountValue > 0 && description.trim().length > 0;

  const handleTypeChange = (nextType: TransactionType) => {
    setType(nextType);
    const list = nextType === TRANSACTION_TYPES.INCOME ? INCOME_CATEGORIES : EXPENSE_CATEGORIES;
    if (!list.includes(category)) {
      setCategory(nextType === TRANSACTION_TYPES.INCOME ? CATEGORIES.SALARY : CATEGORIES.MISC);
    }
  };

  const handleAmountChange = (val: string) => {
    const num = parseGroupedInput(val);
    setAmountRaw(num > 0 ? formatGroupedNumber(num) : '');
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!isValid) return;
    const timestamp = parseDateInputValue(dateStr, editingTransaction?.timestamp);
    if (editingTransaction) {
      updateTransaction(editingTransaction.id, {
        type,
        category,
        amount: amountValue,
        description,
        timestamp,
      });
    } else {
      addManualTransaction({
        type,
        category,
        amount: amountValue,
        description,
        timestamp,
      });
    }
    closeSheet();
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/50 p-0 sm:p-4"
    >
      <div className="w-full max-w-md rounded-t-3xl sm:rounded-3xl bg-surface p-5 shadow-2xl border border-outline-variant/50 max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between">
          <h2 className="text-lg font-bold text-on-surface">
            {isEdit ? 'Edit Transaksi' : 'Catat Transaksi Manual'}
          </h2>
          <button
            type="button"
            onClick={closeSheet}
            aria-label="Tutup"
            className="flex h-10 w-10 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant/60"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="mt-4 space-y-4">
          {/* Type toggle */}
          <div className="grid grid-cols-2 gap-2 rounded-2xl bg-surface-variant/70 p-1">
            <button
              type="button"
              onClick={() => handleTypeChange(TRANSACTION_TYPES.EXPENSE)}
              className={`rounded-xl py-2.5 text-sm font-bold transition-colors ${
                type === TRANSACTION_TYPES.EXPENSE
                  ? 'bg-expense text-white shadow-xs'
                  : 'text-on-surface-variant hover:text-on-surface'
              }`}
            >
              Pengeluaran
            </button>
            <button
              type="button"
              onClick={() => handleTypeChange(TRANSACTION_TYPES.INCOME)}
              className={`rounded-xl py-2.5 text-sm font-bold transition-colors ${
                type === TRANSACTION_TYPES.INCOME
                  ? 'bg-income text-white shadow-xs'
                  : 'text-on-surface-variant hover:text-on-surface'
              }`}
            >
              Pemasukan
            </button>
          </div>

          {/* Nominal */}
          <div>
            <label className="block text-xs font-bold text-on-surface-variant mb-1.5">
              Nominal
            </label>
            <div className="flex items-center rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 focus-within:border-primary">
              <span className="mr-2 font-mono text-sm font-bold text-on-surface-variant">Rp</span>
              <input
                type="text"
                inputMode="numeric"
                value={amountRaw}
                onChange={(e) => handleAmountChange(e.target.value)}
                placeholder="Contoh: 150.000"
                className="w-full bg-transparent font-mono text-base font-bold text-on-surface tabular-nums focus:outline-none"
              />
            </div>
            {amountRaw.length > 0 && amountValue <= 0 && (
              <p className="mt-1 text-xs text-error">Nominal harus lebih dari 0</p>
            )}
          </div>

          {/* Description */}
          <div>
            <label className="block text-xs font-bold text-on-surface-variant mb-1.5">
              Keterangan Transaksi
            </label>
            <input
              type="text"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="Contoh: Belanja bahan pokok harian"
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
          </div>

          {/* Category */}
          <div>
            <label className="block text-xs font-bold text-on-surface-variant mb-1.5">
              Kategori
            </label>
            <select
              value={category}
              onChange={(e) => setCategory(e.target.value)}
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm font-medium text-on-surface focus:border-primary focus:outline-none"
            >
              {categoryOptions.map((c) => (
                <option key={c} value={c}>
                  {c}
                </option>
              ))}
            </select>
          </div>

          {/* Date */}
          <div>
            <label className="block text-xs font-bold text-on-surface-variant mb-1.5">
              Tanggal transaksi
            </label>
            <input
              type="date"
              value={dateStr}
              onChange={(e) => setDateStr(e.target.value)}
              className="w-full rounded-2xl border border-outline-variant bg-bg px-3.5 py-2.5 text-sm text-on-surface focus:border-primary focus:outline-none"
            />
          </div>

          {!isValid && (
            <p className="text-xs text-on-surface-variant">
              Isi keterangan dan nominal lebih dari 0
            </p>
          )}

          <div className="flex items-center justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={closeSheet}
              className="rounded-xl px-4 py-2.5 text-sm font-semibold text-on-surface-variant hover:bg-surface-variant/60"
            >
              Batal
            </button>
            <button
              type="submit"
              disabled={!isValid}
              className="rounded-xl bg-primary px-5 py-2.5 text-sm font-bold text-on-primary disabled:opacity-40"
            >
              Simpan
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
