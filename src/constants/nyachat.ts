export const APP_VERSION = 'r1.7.1';
export const APP_BUILD = 171;

export const LINKS = {
  GITHUB_OWNER_REPO: 'ngodingsendiri/nyachat',
  REPO: 'https://github.com/ngodingsendiri/nyachat',
  PRIVACY_POLICY: 'https://github.com/ngodingsendiri/nyachat/blob/main/PRIVACY_POLICY.md',
} as const;

export const TRANSACTION_TYPES = {
  INCOME: 'PEMASUKAN' as const,
  EXPENSE: 'PENGELUARAN' as const,
};

export const ROLES = {
  OWNER: 'owner' as const,
  MEMBER: 'member' as const,
};

export const PLANS = {
  FREE: 'free' as const,
  PRO: 'pro' as const,
};

export const LIMITS = {
  FREE_MAX_MEMBERS: 2,
  PRO_MAX_MEMBERS: 6,
} as const;

export const DEFAULTS = {
  PIN_LENGTH: 8,
  PIN_MIN_LENGTH: 8,
  PIN_MIN_LEGACY_LENGTH: 6,
  FAMILY_NAME: 'Keuangan Bersama',
  USER_NAME: 'Pengguna',
  LABEL: 'Anggota',
} as const;

export const PRESENCE = {
  HEARTBEAT_INTERVAL_MS: 60_000,
  ONLINE_WINDOW_MS: 3 * 60_000,
  UI_REFRESH_MS: 30_000,
} as const;

export const CATEGORIES = {
  GROCERIES: 'Groceries & Sembako',
  FOOD: 'Makanan & Minuman',
  UTILITIES: 'Tagihan & Utilitas',
  KIDS: 'Kebutuhan Anak',
  TRANSPORT: 'Transportasi',
  HEALTH: 'Kesehatan & Skincare',
  ENTERTAINMENT: 'Hiburan & Belanja',
  DEBT: 'Cicilan & Pinjaman',
  EDUCATION: 'Pendidikan',
  SOCIAL: 'Sosial & Donasi',
  INSURANCE: 'Asuransi & Pajak',
  MISC: 'Lain-lain',

  SALARY: 'Gaji & Pemasukan',
  BONUS: 'Bonus & Komisi',
  BUSINESS: 'Usaha & Jualan',
  INVESTMENT: 'Investasi & Dividen',
  GIFT: 'Hadiah & Arisan',
  CASHBACK: 'Cashback & Refund',
} as const;

export const EXPENSE_CATEGORIES: string[] = [
  CATEGORIES.GROCERIES,
  CATEGORIES.FOOD,
  CATEGORIES.UTILITIES,
  CATEGORIES.KIDS,
  CATEGORIES.TRANSPORT,
  CATEGORIES.HEALTH,
  CATEGORIES.ENTERTAINMENT,
  CATEGORIES.DEBT,
  CATEGORIES.EDUCATION,
  CATEGORIES.SOCIAL,
  CATEGORIES.INSURANCE,
  CATEGORIES.MISC,
];

export const INCOME_CATEGORIES: string[] = [
  CATEGORIES.SALARY,
  CATEGORIES.BONUS,
  CATEGORIES.BUSINESS,
  CATEGORIES.INVESTMENT,
  CATEGORIES.GIFT,
  CATEGORIES.CASHBACK,
];

export const ALL_CATEGORIES: string[] = [...EXPENSE_CATEGORIES, ...INCOME_CATEGORIES];

export const CATEGORY_COLORS_LIGHT = [
  '#1967D2', // Blue
  '#C5221F', // Red
  '#8D6E00', // Yellow (darkened WCAG AA)
  '#188038', // Green
  '#9334E6', // Purple
  '#00626E', // Cyan
  '#A83D00', // Orange
  '#5F6368', // Neutral "Lainnya"
];

export const CATEGORY_COLORS_DARK = [
  '#82B1FF',
  '#FF8A80',
  '#FFD740',
  '#69F0AE',
  '#EA80FC',
  '#80DEEA',
  '#FFD180',
  '#B0BEC5',
];

export const SENDER_AI = 'AI';
export const DEFAULT_SUGGESTIONS = [
  'Makan siang 25.000',
  'Bensin 20.000',
  'Beli token listrik 50.000',
];
