/**
 * Format Rupiah dengan pemisah ribuan titik deterministik: "Rp 150.000".
 */
export function formatRupiah(amount: number): string {
  const neg = amount < 0;
  const rounded = Math.round(Math.abs(amount));
  const grouped = rounded.toString().replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  return `${neg ? '-' : ''}Rp ${grouped}`;
}

/**
 * Format nominal tanpa prefix "Rp", e.g. "150.000" — untuk input & saran cepat.
 */
export function formatGroupedNumber(amount: number): string {
  const rounded = Math.round(Math.abs(amount));
  return rounded.toString().replace(/\B(?=(\d{3})+(?!\d))/g, '.');
}

/**
 * Format nominal ringkas jika > 1 miliar atau panjang, atau standar Rp untuk tampilan normal.
 */
export function formatCompactRupiah(amount: number): string {
  const abs = Math.abs(amount);
  const sign = amount < 0 ? '-' : '';
  if (abs >= 1_000_000_000) {
    return `${sign}Rp ${(abs / 1_000_000_000).toFixed(1).replace('.', ',')}M`;
  }
  if (abs >= 100_000_000) {
    return `${sign}Rp ${(abs / 1_000_000).toFixed(0)}jt`;
  }
  return formatRupiah(amount);
}

/**
 * Snap nominal desimal ke rupiah penuh positif yang aman disimpan.
 */
export function normalizeAmount(amount: number): number {
  if (!Number.isFinite(amount) || amount <= 0) return 0;
  return Math.round(amount);
}

/**
 * Parse string angka dengan titik ribuan dari field input ("150.000" -> 150000).
 */
export function parseGroupedInput(raw: string): number {
  const digits = raw.replace(/\D/g, '');
  if (!digits) return 0;
  const parsed = Number(digits);
  return Number.isFinite(parsed) ? parsed : 0;
}
