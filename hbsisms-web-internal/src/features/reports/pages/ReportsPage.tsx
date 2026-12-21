import { useMemo, useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Download } from 'lucide-react';
import { money, num } from '@/shared/lib/format';
import {
  BarChart,
  Button,
  Card,
  ErrorState,
  InfoTip,
  Input,
  PageHeader,
  PageLoading,
  RankBars,
  Select,
} from '@/shared/ui';
import { maxReportYearMonth, previousYearMonth, reportsApi, type SalesReportQuery } from '../api';
import { downloadSalesReportExcel, downloadYearlyReportExcel } from '../exportSalesReport';
import {
  completedOrdersHref,
  periodToDateRange,
  productionOverheadHref,
  revenueOrdersHref,
} from '../ordersLinks';
import type { RankRow, ReportViewMode, VoidedBreakdown } from '../types';
import YearlyReportView from './YearlyReportView';

const DAY_RANGES = [7, 14, 30, 60];
const toBars = (rows: RankRow[]) =>
  rows.map((r) => ({
    label: r.label,
    value: r.value,
    display: money(r.value),
    href: r.href,
  }));

function parseMode(raw: string | null): ReportViewMode {
  if (raw === 'quarter' || raw === 'days' || raw === 'month' || raw === 'year') return raw;
  return 'month';
}

function parseYear(raw: string | null): number {
  const y = Number(raw);
  return Number.isInteger(y) && y >= 2000 && y <= 2100 ? y : new Date().getFullYear();
}

function currentYear() {
  return new Date().getFullYear();
}

function buildQuery(params: URLSearchParams): SalesReportQuery {
  const mode = parseMode(params.get('mode'));
  if (mode === 'quarter') {
    const year = Number(params.get('year') || currentYear());
    const q = Number(params.get('q') || Math.ceil((new Date().getMonth() + 1) / 3));
    const quarter = ([1, 2, 3, 4].includes(q) ? q : 1) as 1 | 2 | 3 | 4;
    return { mode: 'quarter', year: Number.isFinite(year) ? year : currentYear(), quarter };
  }
  if (mode === 'days') {
    const days = DAY_RANGES.includes(Number(params.get('days'))) ? Number(params.get('days')) : 30;
    return { mode: 'days', days };
  }
  const maxYm = maxReportYearMonth();
  let yearMonth = params.get('ym') || previousYearMonth();
  if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(yearMonth) || yearMonth > maxYm) {
    yearMonth = previousYearMonth();
  }
  return { mode: 'month', yearMonth };
}

function seriesLabel(period: string, groupBy: 'day' | 'month') {
  if (groupBy === 'month') {
    const [, m] = period.split('-');
    return `T${Number(m)}`;
  }
  if (period.length >= 10) return `${period.slice(8, 10)}/${period.slice(5, 7)}`;
  return period;
}

function overheadYm(query: SalesReportQuery) {
  if (query.mode === 'month') return query.yearMonth;
  if (query.mode === 'quarter') {
    const endMonth = query.quarter * 3;
    return `${query.year}-${String(endMonth).padStart(2, '0')}`;
  }
  return undefined;
}

function Metric({
  label,
  value,
  hint,
  tip,
  to,
  emphasize,
  danger,
}: {
  label: string;
  value: string;
  hint?: string | null;
  tip?: ReactNode;
  to?: string;
  emphasize?: boolean;
  danger?: boolean;
}) {
  const body = (
    <>
      <div className="flex items-center gap-1 text-micro font-semibold uppercase tracking-wide text-ink-faint">
        {label}
        {tip ? (
          <span
            className="inline-flex"
            onClick={(e) => {
              e.preventDefault();
              e.stopPropagation();
            }}
            onKeyDown={(e) => e.stopPropagation()}
          >
            <InfoTip label={label}>{tip}</InfoTip>
          </span>
        ) : null}
      </div>
      <div
        className={`mt-1.5 break-words tabular-nums tracking-tight ${
          emphasize ? 'text-h1 font-semibold leading-none sm:text-[1.65rem]' : 'text-h2 font-semibold'
        } ${danger ? 'text-red-fg' : 'text-ink'}`}
      >
        {value}
      </div>
      {hint ? <div className="mt-1 text-micro text-ink-faint">{hint}</div> : null}
    </>
  );
  const cls =
    'min-w-0 rounded-md border border-line bg-card px-4 py-3.5 shadow-card transition hover:border-primary/35';
  if (to) {
    return (
      <Link to={to} className={`${cls} block hover:bg-rowalt/40`}>
        {body}
      </Link>
    );
  }
  return <div className={cls}>{body}</div>;
}

function pctOf(part: number, whole: number) {
  if (whole <= 0) return 0;
  return Math.round((part / whole) * 1000) / 10;
}

function pctLabel(part: number, whole: number) {
  return `${pctOf(part, whole).toLocaleString('vi-VN')}%`;
}

function MixRow({
  color,
  label,
  tip,
  count,
  amount,
  total,
  to,
}: {
  color: string;
  label: string;
  tip: string;
  count: number;
  amount: number;
  total: number;
  to?: string;
}) {
  const body = (
    <>
      <div className="flex items-center gap-2 text-small font-medium text-ink">
        <span className={`h-2.5 w-2.5 shrink-0 rounded-full ${color}`} aria-hidden />
        {label}
        <span
          className="inline-flex"
          onClick={(e) => {
            e.preventDefault();
            e.stopPropagation();
          }}
          onKeyDown={(e) => e.stopPropagation()}
        >
          <InfoTip label={label}>{tip}</InfoTip>
        </span>
      </div>
      <div className="mt-1.5 text-h2 font-semibold tabular-nums text-ink">{money(amount)}</div>
      <div className="mt-0.5 text-micro text-ink-faint">
        {num(count)} đơn · {pctLabel(amount, total)} doanh thu
      </div>
    </>
  );
  const cls = 'min-w-0 rounded-md border border-line bg-card px-4 py-3 shadow-card transition hover:border-primary/35';
  return to ? (
    <Link to={to} className={`${cls} block hover:bg-rowalt/40`}>
      {body}
    </Link>
  ) : (
    <div className={cls}>{body}</div>
  );
}

function OrderMixSection({
  revenue,
  retained,
  orderCount,
  avgOrder,
  breakdown,
  completedHref,
  forfeitHref,
  partialHref,
}: {
  revenue: number;
  retained: number;
  orderCount: number;
  avgOrder: number;
  breakdown: VoidedBreakdown;
  completedHref: string;
  forfeitHref: string;
  partialHref: string;
}) {
  const completedRevenue = Math.max(0, revenue - retained);
  const segments = [
    { key: 'completed', value: completedRevenue, color: 'bg-primary' },
    { key: 'forfeit', value: breakdown.forfeitAmount, color: 'bg-amber-fg' },
    { key: 'partial', value: breakdown.partialRefundAmount, color: 'bg-green-fg' },
  ].filter((s) => s.value > 0);
  const voidCount = breakdown.forfeitCount + breakdown.partialRefundCount + breakdown.fullRefundCount;

  return (
    <div className="border-t border-line px-4 py-4">
      <div className="mb-3 flex flex-col gap-1 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h3 className="text-body font-semibold text-ink">Cơ cấu đơn &amp; nguồn tiền</h3>
          <p className="text-small text-ink-muted">
            Doanh thu kỳ đến từ đơn hoàn tất và tiền cửa hàng giữ lại khi đơn bị hủy
          </p>
        </div>
        <div className="text-small text-ink-muted">
          Giá trị đơn TB <span className="font-semibold tabular-nums text-ink">{money(avgOrder)}</span>
          <span className="ml-1 inline-flex align-middle">
            <InfoTip label="AOV">Doanh thu đơn hoàn tất ÷ số đơn hoàn tất (không tính tiền giữ lại từ đơn hủy)</InfoTip>
          </span>
        </div>
      </div>

      {revenue > 0 && (
        <div className="mb-3 flex h-2.5 w-full overflow-hidden rounded-full bg-rowalt" aria-hidden>
          {segments.map((s) => (
            <div key={s.key} className={s.color} style={{ width: `${pctOf(s.value, revenue)}%` }} />
          ))}
        </div>
      )}

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
        <MixRow
          color="bg-primary"
          label="Đơn hoàn tất"
          tip="Đơn đã giao xong trong kỳ, doanh thu đã trừ tiền hoàn (nếu có)."
          count={orderCount}
          amount={completedRevenue}
          total={revenue}
          to={completedHref}
        />
        <MixRow
          color="bg-amber-fg"
          label="Khách mất cọc / không hoàn"
          tip="Đơn hủy hoặc hết hạn mà cửa hàng giữ lại toàn bộ tiền đã thu (cọc hoặc tiền hàng), không hoàn cho khách. Không có vốn hàng nên toàn bộ là lãi."
          count={breakdown.forfeitCount}
          amount={breakdown.forfeitAmount}
          total={revenue}
          to={forfeitHref}
        />
        <MixRow
          color="bg-green-fg"
          label="Hoàn một phần"
          tip="Đơn hủy chỉ hoàn lại một phần cho khách (ví dụ hoàn 70%); số tiền ở đây là phần cửa hàng giữ lại."
          count={breakdown.partialRefundCount}
          amount={breakdown.partialRefundAmount}
          total={revenue}
          to={partialHref}
        />
      </div>

      {voidCount > 0 && (
        <div className="mt-3 rounded-md bg-rowalt/60 px-3 py-2 text-small text-ink-muted">
          Đơn hủy đã thu tiền: <span className="font-semibold tabular-nums text-ink">{num(voidCount)}</span> đơn, đã thu{' '}
          <span className="font-semibold tabular-nums text-ink">{money(breakdown.collected)}</span> · cửa hàng giữ lại{' '}
          <span className="font-semibold tabular-nums text-ink">{money(retained)}</span> (
          <span className="font-semibold tabular-nums text-ink">{pctLabel(retained, breakdown.collected)}</span>
          ) · hoàn hết / chờ hoàn{' '}
          <span className="font-semibold tabular-nums text-ink">{num(breakdown.fullRefundCount)}</span> đơn
        </div>
      )}
    </div>
  );
}

function voidedOrdersHref(from: string, to: string, outcome: 'forfeit' | 'partial') {
  const p = new URLSearchParams();
  p.set('voidOutcome', outcome);
  p.set('fromReport', '1');
  p.set('placedFrom', from);
  p.set('placedTo', to);
  return `/orders?${p.toString()}`;
}

function Op({ children }: { children: ReactNode }) {
  return (
    <div className="flex items-center justify-center py-0.5 text-body text-ink-faint sm:py-0 sm:text-h2" aria-hidden>
      {children}
    </div>
  );
}

export default function ReportsPage() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const query = useMemo(() => buildQuery(params), [params]);
  const isYear = params.get('mode') === 'year';
  const reportYear = parseYear(params.get('year'));
  const mode: ReportViewMode = isYear ? 'year' : query.mode;
  const [exporting, setExporting] = useState(false);

  const { data, isLoading, error, refetch } = useQuery({
    queryKey: ['report-sales', query],
    queryFn: () => reportsApi.sales(query),
    enabled: !isYear,
  });
  const { data: yearly } = useQuery({
    queryKey: ['report-yearly', reportYear],
    queryFn: () => reportsApi.yearly(reportYear),
    enabled: isYear,
  });

  const setMode = (next: ReportViewMode) => {
    if (next === 'year') setParams({ mode: 'year', year: String(currentYear()) });
    else if (next === 'month') setParams({ mode: 'month', ym: previousYearMonth() });
    else if (next === 'quarter') {
      const now = new Date();
      const q = Math.ceil((now.getMonth() + 1) / 3) as 1 | 2 | 3 | 4;
      const quarter = q === 1 ? 4 : ((q - 1) as 1 | 2 | 3 | 4);
      const year = q === 1 ? now.getFullYear() - 1 : now.getFullYear();
      setParams({ mode: 'quarter', year: String(year), q: String(quarter) });
    } else setParams({ mode: 'days', days: '30' });
  };

  const chartTitle =
    data?.groupBy === 'month' ? 'Doanh thu theo tháng' : 'Doanh thu theo ngày';

  const ordersHref = data
    ? completedOrdersHref({ from: data.fromDate, to: data.toDate })
    : '/orders?state=completed';

  const onExport = () => {
    if (isYear ? !yearly : !data) return;
    setExporting(true);
    try {
      if (isYear) downloadYearlyReportExcel(yearly!);
      else downloadSalesReportExcel(data!);
    } finally {
      setExporting(false);
    }
  };

  return (
    <>
      <PageHeader
        title="Báo cáo bán hàng"
        subtitle={
          isYear
            ? `Năm ${reportYear} · so sánh các tháng và so với năm ${reportYear - 1}`
            : data
              ? `${data.label} · ${data.fromDate} → ${data.toDate}`
              : 'Doanh thu, vốn hàng và lợi nhuận theo kỳ'
        }
        actions={
          <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto">
            <Select
              aria-label="Kiểu kỳ"
              className="w-full min-w-0 sm:!w-[140px]"
              value={mode}
              onChange={(e) => setMode(e.target.value as ReportViewMode)}
            >
              <option value="month">Theo tháng</option>
              <option value="quarter">Theo quý</option>
              <option value="year">Theo năm</option>
              <option value="days">X ngày qua</option>
            </Select>
            {isYear && (
              <Select
                aria-label="Năm"
                className="w-full min-w-0 sm:!w-[110px]"
                value={reportYear}
                onChange={(e) => setParams({ mode: 'year', year: e.target.value })}
              >
                {Array.from({ length: 5 }, (_, i) => currentYear() - i).map((y) => (
                  <option key={y} value={y}>
                    {y}
                  </option>
                ))}
              </Select>
            )}
            {mode === 'month' && (
              <Input
                type="month"
                aria-label="Tháng báo cáo"
                className="w-full min-w-0 sm:!w-[160px]"
                max={maxReportYearMonth()}
                value={query.mode === 'month' ? query.yearMonth : previousYearMonth()}
                onChange={(e) => {
                  const ym = e.target.value;
                  if (ym && ym <= maxReportYearMonth()) setParams({ mode: 'month', ym });
                }}
              />
            )}
            {mode === 'quarter' && query.mode === 'quarter' && (
              <>
                <Select
                  aria-label="Quý"
                  className="w-full min-w-0 sm:!w-[100px]"
                  value={query.quarter}
                  onChange={(e) =>
                    setParams({
                      mode: 'quarter',
                      year: String(query.year),
                      q: e.target.value,
                    })
                  }
                >
                  <option value={1}>Quý 1</option>
                  <option value={2}>Quý 2</option>
                  <option value={3}>Quý 3</option>
                  <option value={4}>Quý 4</option>
                </Select>
                <Select
                  aria-label="Năm"
                  className="w-full min-w-0 sm:!w-[110px]"
                  value={query.year}
                  onChange={(e) =>
                    setParams({
                      mode: 'quarter',
                      year: e.target.value,
                      q: String(query.quarter),
                    })
                  }
                >
                  {Array.from({ length: 5 }, (_, i) => currentYear() - i).map((y) => (
                    <option key={y} value={y}>
                      {y}
                    </option>
                  ))}
                </Select>
              </>
            )}
            {mode === 'days' && query.mode === 'days' && (
              <Select
                aria-label="Số ngày"
                className="w-full min-w-0 sm:!w-[140px]"
                value={query.days}
                onChange={(e) => setParams({ mode: 'days', days: e.target.value })}
              >
                {DAY_RANGES.map((r) => (
                  <option key={r} value={r}>
                    {r} ngày qua
                  </option>
                ))}
              </Select>
            )}
            <Button
              variant="secondary"
              className="w-full sm:w-auto"
              icon={<Download size={16} />}
              loading={exporting}
              disabled={(isYear ? !yearly : !data) || exporting}
              onClick={onExport}
            >
              Xuất Excel
            </Button>
          </div>
        }
      />
      {isYear && <YearlyReportView year={reportYear} />}
      {!isYear && isLoading && <PageLoading />}
      {!isYear && !!error && <ErrorState error={error} onRetry={refetch} />}
      {!isYear && data && (
        <div className="space-y-4">
          <section className="overflow-hidden rounded-md border border-line bg-card shadow-card">
            <header className="flex flex-col gap-2 border-b border-line px-4 py-2.5 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
              <div>
                <h2 className="text-h2 text-ink">Chuỗi lợi nhuận kỳ</h2>
                <p className="text-small text-ink-muted">
                  Doanh thu − vốn hàng = lợi nhuận gộp · lợi nhuận gộp − chi phí SX = lợi nhuận ròng
                </p>
              </div>
              <Link to={ordersHref} className="text-small font-medium text-primary hover:underline">
                Xem đơn kỳ này →
              </Link>
            </header>

            <div className="border-b border-line px-4 py-4">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1fr_auto_1fr_auto_1fr] sm:items-stretch">
                <Metric
                  label="Doanh thu"
                  value={money(data.revenue)}
                  hint={
                    data.retainedFromVoided > 0
                      ? `Gồm ${money(data.retainedFromVoided)} giữ lại từ đơn hủy`
                      : null
                  }
                  tip="Đơn hoàn tất (đã trừ hoàn tiền) + tiền cửa hàng giữ lại từ đơn hủy/hết hạn (cọc khách bỏ, không hoàn). Đơn hủy không có vốn hàng."
                  to={ordersHref}
                  emphasize
                />
                <Op>−</Op>
                <Metric
                  label="Vốn hàng"
                  value={money(data.cogs)}
                  tip="Tổng vốn thành phẩm đã bán trong kỳ. Bấm để xem từng đơn (cột Vốn hàng)."
                  to={ordersHref}
                  emphasize
                />
                <Op>=</Op>
                <Metric
                  label="Lợi nhuận gộp"
                  value={money(data.profit)}
                  tip="Doanh thu − vốn hàng"
                  emphasize
                />
              </div>
            </div>

            <div className="px-4 py-4">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1fr_auto_1fr_auto_1fr] sm:items-stretch">
                <Metric
                  label="Lợi nhuận gộp"
                  value={money(data.profit)}
                />
                <Op>−</Op>
                <Metric
                  label="Chi phí SX"
                  value={money(data.overhead)}
                  tip="Điện / nước / gas theo kỳ"
                  to={productionOverheadHref(overheadYm(query))}
                />
                <Op>=</Op>
                <Metric
                  label="Lợi nhuận ròng"
                  value={money(data.netProfit)}
                  tip="Lợi nhuận gộp − chi phí SX (điện/nước/gas)"
                  emphasize
                  danger={data.netProfit < 0}
                />
              </div>
            </div>

            <OrderMixSection
              revenue={data.revenue}
              retained={data.retainedFromVoided}
              orderCount={data.orderCount}
              avgOrder={data.avgOrder}
              breakdown={data.voidedBreakdown}
              completedHref={ordersHref}
              forfeitHref={voidedOrdersHref(data.fromDate, data.toDate, 'forfeit')}
              partialHref={voidedOrdersHref(data.fromDate, data.toDate, 'partial')}
            />
          </section>

          <Card
            title={chartTitle}
            actions={
              <span className="text-micro text-ink-faint">
                Đủ ngày trong kỳ · bấm cột để mở đơn
              </span>
            }
          >
            <BarChart
              title={chartTitle}
              height={220}
              onBarClick={(_d, i) => {
                const period = data.series[i]?.date;
                if (!period) return;
                const range = periodToDateRange(period, data.groupBy);
                navigate(revenueOrdersHref(range));
              }}
              data={data.series.map((p) => {
                const range = periodToDateRange(p.date, data.groupBy);
                const voidOrders = p.voidOrders ?? 0;
                const counts =
                  voidOrders > 0
                    ? `${p.orders} đơn hoàn tất + ${voidOrders} đơn hủy giữ tiền (${money(p.voidRetained ?? 0)})`
                    : `${p.orders} đơn`;
                return {
                  label: seriesLabel(p.date, data.groupBy),
                  value: p.revenue,
                  display: `${money(p.revenue)} · ${counts}`,
                  href: revenueOrdersHref(range),
                };
              })}
            />
          </Card>

          <div className="grid gap-4 lg:grid-cols-2">
            <Card
              title="Top sản phẩm"
              actions={<span className="text-micro text-ink-faint">Theo doanh thu</span>}
            >
              {data.topProducts.length === 0 ? (
                <p className="text-small text-ink-muted">Chưa có doanh thu sản phẩm trong kỳ</p>
              ) : (
                <RankBars data={toBars(data.topProducts)} />
              )}
            </Card>
            <Card
              title="Top khách hàng"
              actions={<span className="text-micro text-ink-faint">Theo doanh thu</span>}
            >
              {data.topCustomers.length === 0 ? (
                <p className="text-small text-ink-muted">Chưa có doanh thu khách trong kỳ</p>
              ) : (
                <RankBars data={toBars(data.topCustomers)} />
              )}
            </Card>
          </div>
        </div>
      )}
    </>
  );
}
