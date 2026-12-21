import { api } from '@/shared/api/client';
import { API_PATHS } from '@/shared/api/httpPaths';
import { todayISO } from '@/shared/lib/format';
import { completedOrdersHref } from './ordersLinks';
import type {
  DailyPoint,
  RankRow,
  ReportMode,
  SalesReport,
  VoidedBreakdown,
  YearlyReport,
  YearMonthPoint,
} from './types';

type RevenueDto = {
  fromDate: string;
  toDate: string;
  groupBy?: string;
  revenue: number;
  cogs: number;
  profit: number;
  orderCount: number;
  revenueGrowthPct: number | null;
  profitGrowthPct: number | null;
  orderCountGrowthPct: number | null;
  overhead?: number;
  netProfit?: number;
  netProfitGrowthPct?: number | null;
  overheadEmbeddedInCogs?: boolean;
  retainedFromVoided?: number;
  voidedBreakdown?: Partial<VoidedBreakdown> | null;
  previousFrom?: string | null;
  previousTo?: string | null;
  previousRevenue?: number | null;
  previousProfit?: number | null;
  previousOrderCount?: number | null;
  previousOverhead?: number | null;
  previousNetProfit?: number | null;
  series: {
    period: string;
    revenue: number;
    profit: number;
    orderCount: number;
    voidRetained?: number;
    voidOrderCount?: number;
  }[];
};

type TopProductDto = {
  variantId?: number | null;
  productName: string | null;
  sku: string;
  packLabel: string | null;
  revenue: number;
};

type TopCustomerDto = {
  customerId?: number | null;
  customerName: string;
  orderType: string | null;
  revenue: number;
};

export type SalesReportQuery =
  | { mode: 'month'; yearMonth: string }
  | { mode: 'quarter'; year: number; quarter: 1 | 2 | 3 | 4 }
  | { mode: 'days'; days: number };

function pad2(n: number) {
  return String(n).padStart(2, '0');
}

function daysInMonth(year: number, month1to12: number) {
  return new Date(year, month1to12, 0).getDate();
}

/** Tháng đã kết thúc gần nhất (yyyy-MM) — dùng làm mặc định khi mở báo cáo. */
export function previousYearMonth() {
  const d = new Date();
  d.setDate(1);
  d.setMonth(d.getMonth() - 1);
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}`;
}

/** Cho chọn tới tháng hiện tại (chu kỳ 25→25 có thể đang chạy). */
export function maxReportYearMonth() {
  const d = new Date();
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}`;
}

export function resolveReportRange(query: SalesReportQuery): {
  mode: ReportMode;
  days: number | null;
  fromDate: string;
  toDate: string;
  label: string;
  groupBy: 'day' | 'month';
} {
  if (query.mode === 'month') {
    const [ys, ms] = query.yearMonth.split('-').map(Number);
    // Chu kỳ chốt điện/nước: 25 tháng trước → trước 25 tháng nhãn.
    const endExclusive = new Date(ys, ms - 1, 25);
    const start = new Date(ys, ms - 1, 25);
    start.setMonth(start.getMonth() - 1);
    const endInclusive = new Date(endExclusive);
    endInclusive.setDate(endInclusive.getDate() - 1);
    const fromDate = `${start.getFullYear()}-${pad2(start.getMonth() + 1)}-${pad2(start.getDate())}`;
    const toDate = `${endInclusive.getFullYear()}-${pad2(endInclusive.getMonth() + 1)}-${pad2(endInclusive.getDate())}`;
    return {
      mode: 'month',
      days: null,
      fromDate,
      toDate,
      label: `Tháng ${pad2(ms)}/${ys} (25/${pad2(start.getMonth() + 1)} → 25/${pad2(ms)})`,
      groupBy: 'day',
    };
  }
  if (query.mode === 'quarter') {
    const startMonth = (query.quarter - 1) * 3 + 1;
    const endMonth = startMonth + 2;
    const fromDate = `${query.year}-${pad2(startMonth)}-01`;
    const toDate = `${query.year}-${pad2(endMonth)}-${pad2(daysInMonth(query.year, endMonth))}`;
    return {
      mode: 'quarter',
      days: null,
      fromDate,
      toDate,
      label: `Quý ${query.quarter}/${query.year}`,
      groupBy: 'month',
    };
  }
  const n = Math.min(90, Math.max(1, query.days));
  return {
    mode: 'days',
    days: n,
    fromDate: todayISO(-(n - 1)),
    toDate: todayISO(),
    label: `${n} ngày qua`,
    groupBy: 'day',
  };
}

function productLabel(p: TopProductDto) {
  const name = p.productName?.trim() || p.sku;
  return p.packLabel ? `${name} · ${p.packLabel}` : name;
}

function customerLabel(c: TopCustomerDto) {
  const type = c.orderType ? ` · ${c.orderType}` : '';
  return `${c.customerName}${type}`;
}

type YearMonthDto = Partial<Record<keyof YearMonthPoint, unknown>>;

function toYearMonth(p: YearMonthDto | null | undefined): YearMonthPoint {
  return {
    month: Number(p?.month ?? 0),
    fromDate: String(p?.fromDate ?? ''),
    toDate: String(p?.toDate ?? ''),
    future: Boolean(p?.future),
    revenue: Number(p?.revenue ?? 0),
    cogs: Number(p?.cogs ?? 0),
    profit: Number(p?.profit ?? 0),
    overhead: Number(p?.overhead ?? 0),
    netProfit: Number(p?.netProfit ?? 0),
    orderCount: Number(p?.orderCount ?? 0),
    retainedFromVoided: Number(p?.retainedFromVoided ?? 0),
  };
}

const pctOrNull = (v: unknown) => (v == null ? null : Number(v));

export const reportsApi = {
  /** 12 tháng theo chu kỳ 25→24 + cùng kỳ năm trước. */
  async yearly(year: number): Promise<YearlyReport> {
    const dto = await api.get<
      Omit<Partial<YearlyReport>, 'months' | 'previousMonths' | 'total' | 'previousTotal'> & {
        months?: YearMonthDto[];
        previousMonths?: YearMonthDto[];
        total?: YearMonthDto;
        previousTotal?: YearMonthDto;
      }
    >(API_PATHS.analytics.revenueYearly, { year });
    return {
      year: Number(dto.year ?? year),
      fromDate: String(dto.fromDate ?? ''),
      toDate: String(dto.toDate ?? ''),
      months: (dto.months ?? []).map(toYearMonth),
      previousMonths: (dto.previousMonths ?? []).map(toYearMonth),
      total: toYearMonth(dto.total),
      previousTotal: toYearMonth(dto.previousTotal),
      elapsedMonths: Number(dto.elapsedMonths ?? 0),
      revenueGrowthPct: pctOrNull(dto.revenueGrowthPct),
      profitGrowthPct: pctOrNull(dto.profitGrowthPct),
      netProfitGrowthPct: pctOrNull(dto.netProfitGrowthPct),
      orderCountGrowthPct: pctOrNull(dto.orderCountGrowthPct),
    };
  },

  async sales(query: SalesReportQuery): Promise<SalesReport> {
    const range = resolveReportRange(query);
    const apiQuery = { fromDate: range.fromDate, toDate: range.toDate };
    const [rev, products, customers] = await Promise.all([
      api.get<RevenueDto>(API_PATHS.analytics.revenue, { ...apiQuery, groupBy: range.groupBy }),
      api.get<TopProductDto[]>(API_PATHS.analytics.topProducts, { ...apiQuery, limit: 8, sortBy: 'revenue' }),
      api.get<TopCustomerDto[]>(API_PATHS.analytics.topCustomers, { ...apiQuery, limit: 5, sortBy: 'revenue' }),
    ]);

    const series: DailyPoint[] = (rev.series ?? []).map((p) => ({
      date: p.period,
      revenue: Number(p.revenue ?? 0),
      orders: Number(p.orderCount ?? 0),
      profit: Number(p.profit ?? 0),
      voidRetained: Number(p.voidRetained ?? 0),
      voidOrders: Number(p.voidOrderCount ?? 0),
    }));

    const fromDate = rev.fromDate ?? range.fromDate;
    const toDate = rev.toDate ?? range.toDate;

    const topProducts: RankRow[] = (products ?? []).map((p) => {
      const variantId = p.variantId ?? null;
      return {
        label: productLabel(p),
        value: Number(p.revenue ?? 0),
        variantId,
        sku: p.sku,
        href: completedOrdersHref({
          from: fromDate,
          to: toDate,
          variantId,
          q: variantId == null ? p.sku : undefined,
        }),
      };
    });
    const topCustomers: RankRow[] = (customers ?? []).map((c) => {
      const customerId = c.customerId ?? null;
      return {
        label: customerLabel(c),
        value: Number(c.revenue ?? 0),
        customerId,
        href: completedOrdersHref({
          from: fromDate,
          to: toDate,
          customerId,
          q: customerId == null ? c.customerName : undefined,
        }),
      };
    });

    const revenue = Number(rev.revenue ?? 0);
    const orderCount = Number(rev.orderCount ?? 0);
    const profit = Number(rev.profit ?? 0);
    const overhead = Number(rev.overhead ?? 0);
    // Luôn trừ OH kỳ khỏi lãi ròng. BE thấp hơn = đã trừ thêm phí giao thực tế.
    const netAfterOh = profit - overhead;
    const beNet = rev.netProfit == null ? netAfterOh : Number(rev.netProfit);
    const netProfit = Math.min(beNet, netAfterOh);
    const overheadEmbeddedInCogs = false;
    const retainedFromVoided = Number(rev.retainedFromVoided ?? 0);
    const vb = rev.voidedBreakdown ?? {};
    const voidedBreakdown: VoidedBreakdown = {
      forfeitCount: Number(vb.forfeitCount ?? 0),
      forfeitAmount: Number(vb.forfeitAmount ?? 0),
      partialRefundCount: Number(vb.partialRefundCount ?? 0),
      partialRefundAmount: Number(vb.partialRefundAmount ?? 0),
      fullRefundCount: Number(vb.fullRefundCount ?? 0),
      collected: Number(vb.collected ?? 0),
    };

    return {
      mode: range.mode,
      days: range.days,
      fromDate,
      toDate,
      label: range.label,
      groupBy: range.groupBy,
      revenue,
      cogs: Number(rev.cogs ?? 0),
      profit,
      overhead,
      netProfit,
      overheadEmbeddedInCogs,
      retainedFromVoided,
      voidedBreakdown,
      orderCount,
      avgOrder: orderCount ? Math.round((revenue - retainedFromVoided) / orderCount) : 0,
      revenueGrowthPct: rev.revenueGrowthPct == null ? null : Number(rev.revenueGrowthPct),
      profitGrowthPct: rev.profitGrowthPct == null ? null : Number(rev.profitGrowthPct),
      orderCountGrowthPct: rev.orderCountGrowthPct == null ? null : Number(rev.orderCountGrowthPct),
      netProfitGrowthPct: rev.netProfitGrowthPct == null ? null : Number(rev.netProfitGrowthPct),
      previousFrom: rev.previousFrom ?? null,
      previousTo: rev.previousTo ?? null,
      previousRevenue: rev.previousRevenue == null ? null : Number(rev.previousRevenue),
      previousProfit: rev.previousProfit == null ? null : Number(rev.previousProfit),
      previousOrderCount: rev.previousOrderCount == null ? null : Number(rev.previousOrderCount),
      previousOverhead: rev.previousOverhead == null ? null : Number(rev.previousOverhead),
      previousNetProfit: rev.previousNetProfit == null ? null : Number(rev.previousNetProfit),
      series,
      topProducts,
      topCustomers,
      byChannel: [],
      byOrderType: [],
    };
  },
};
