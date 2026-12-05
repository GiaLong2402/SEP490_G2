export interface DailyPoint {
  date: string;
  revenue: number;
  orders: number;
  profit?: number;
}

export interface RankRow {
  label: string;
  value: number;
  /** Deep-link tới danh sách đơn (nếu có). */
  href?: string;
  variantId?: number | null;
  customerId?: number | null;
  sku?: string | null;
}

export type ReportMode = 'month' | 'quarter' | 'days';

export interface SalesReport {
  mode: ReportMode;
  /** Chỉ khi mode=days. */
  days: number | null;
  fromDate: string;
  toDate: string;
  label: string;
  groupBy: 'day' | 'month';
  revenue: number;
  cogs: number;
  /** Lãi gộp = doanh thu − COGS. */
  profit: number;
  overhead: number;
  /** Lãi ròng: OPEN = gộp − OH; CLOSED = gộp (OH đã gồm trong COGS chốt). */
  netProfit: number;
  /** true = kỳ giá vốn tháng nhãn (chu kỳ 25→25) / các tháng trong khoảng đã CLOSED — không trừ OH lần 2. */
  overheadEmbeddedInCogs: boolean;
  orderCount: number;
  avgOrder: number;
  revenueGrowthPct: number | null;
  profitGrowthPct: number | null;
  orderCountGrowthPct: number | null;
  netProfitGrowthPct: number | null;
  previousFrom?: string | null;
  previousTo?: string | null;
  previousRevenue?: number | null;
  previousProfit?: number | null;
  previousOrderCount?: number | null;
  previousOverhead?: number | null;
  previousNetProfit?: number | null;
  /** Chuỗi thời gian (ngày hoặc tháng tùy groupBy). */
  series: DailyPoint[];
  topProducts: RankRow[];
  topCustomers: RankRow[];
  byChannel: RankRow[];
  byOrderType: RankRow[];
}
