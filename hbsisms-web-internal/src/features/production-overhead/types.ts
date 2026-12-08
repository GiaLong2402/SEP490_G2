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
  /** ISO date — 25 tháng trước (inclusive). */
  cycleStart?: string;
  /** ISO date — 25 tháng nhãn (exclusive trên API; UI hiện ngày trước = 24). */
  cycleEnd?: string;
  /** Kỳ giá vốn cùng nhãn đã khóa — không sửa/xóa OH. */
  costPeriodClosed?: boolean;
  createdAt?: string;
  updatedAt?: string;
}

function parseIsoDate(iso: string): Date {
  const [y, m, d] = iso.slice(0, 10).split('-').map(Number);
  return new Date(y, m - 1, d);
}

function fmtDate(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()}`;
}

/**
 * Nhãn chu kỳ inclusive (dễ đọc, khớp khóa sổ): 25/(M-1) → 24/M.
 * API `cycleEnd` là ngày 25 exclusive — UI trừ 1 ngày khi hiển thị.
 */
export function billingCycleLabel(yearMonth: string, cycleStart?: string, cycleEnd?: string) {
  if (cycleStart && cycleEnd) {
    const start = parseIsoDate(cycleStart);
    const endExclusive = parseIsoDate(cycleEnd);
    const endInclusive = new Date(endExclusive);
    endInclusive.setDate(endInclusive.getDate() - 1);
    return `${fmtDate(start)} → ${fmtDate(endInclusive)}`;
  }
  const [y, m] = yearMonth.split('-').map(Number);
  const start = new Date(y, m - 1, 25);
  start.setMonth(start.getMonth() - 1);
  const endInclusive = new Date(y, m - 1, 24);
  return `${fmtDate(start)} → ${fmtDate(endInclusive)}`;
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
