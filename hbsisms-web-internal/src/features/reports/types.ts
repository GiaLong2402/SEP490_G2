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

export interface VoidedBreakdown {
  /** Đơn hủy giữ lại tiền, không hoàn đồng nào (khách mất cọc / không hoàn). */
  forfeitCount: number;
  forfeitAmount: number;
  /** Đơn hủy chỉ hoàn một phần — số tiền còn giữ lại. */
  partialRefundCount: number;
  partialRefundAmount: number;
  /** Đơn hủy đã thu nhưng hoàn hết / đang chờ hoàn (giữ 0). */
  fullRefundCount: number;
  /** Tổng đã thu của mọi đơn hủy — mẫu số tỉ lệ giữ lại. */
  collected: number;
}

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
  /** Chi phí SX kỳ — trừ lãi ròng, không vào vốn đơn. */
  overhead: number;
  /** Lãi ròng = lãi gộp − OH (− phí giao thực tế). */
  netProfit: number;
  /** Luôn false — giữ field API tương thích. */
  overheadEmbeddedInCogs: boolean;
  /** Phần doanh thu/lãi là tiền giữ lại từ đơn hủy / hết hạn (cọc mất, không hoàn); vốn 0. */
  retainedFromVoided: number;
  /** Tách {@link retainedFromVoided} theo mất cọc / hoàn một phần. */
  voidedBreakdown: VoidedBreakdown;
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
