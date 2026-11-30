export type ProductionOverheadCategory =
  | 'ELECTRICITY'
  | 'WATER'
  | 'GAS'
  | 'LABOR'
  | 'RENT'
  | 'OTHER';

export interface ProductionOverheadLine {
  id?: number;
  category: ProductionOverheadCategory;
  amount: number;
  description: string | null;
}

export interface ProductionOverheadMonth {
  id: number;
  yearMonth: string;
  note: string | null;
  totalAmount: number;
  lines: ProductionOverheadLine[];
  /** ISO date — 25 tháng trước. */
  cycleStart?: string;
  /** ISO date — 25 tháng nhãn (exclusive). */
  cycleEnd?: string;
  createdAt?: string;
  updatedAt?: string;
}

/** Nhãn chu kỳ chốt: 25/MM-1 → 25/MM. */
export function billingCycleLabel(yearMonth: string, cycleStart?: string, cycleEnd?: string) {
  if (cycleStart && cycleEnd) {
    const fmt = (iso: string) => {
      const [y, m, d] = iso.slice(0, 10).split('-');
      return `${d}/${m}/${y}`;
    };
    return `${fmt(cycleStart)} → ${fmt(cycleEnd)}`;
  }
  const [y, m] = yearMonth.split('-').map(Number);
  const start = new Date(y, m - 1, 25);
  start.setMonth(start.getMonth() - 1);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `25/${pad(start.getMonth() + 1)}/${start.getFullYear()} → 25/${pad(m)}/${y}`;
}

export const OVERHEAD_CATEGORY_LABEL: Record<ProductionOverheadCategory, string> = {
  ELECTRICITY: 'Điện',
  WATER: 'Nước',
  GAS: 'Gas',
  LABOR: 'Tiền công',
  RENT: 'Thuê mặt bằng',
  OTHER: 'Khác',
};

export const OVERHEAD_CATEGORIES = Object.keys(OVERHEAD_CATEGORY_LABEL) as ProductionOverheadCategory[];
