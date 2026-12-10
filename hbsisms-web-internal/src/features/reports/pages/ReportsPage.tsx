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
import { downloadSalesReportExcel } from '../exportSalesReport';
import { completedOrdersHref, periodToDateRange, productionOverheadHref } from '../ordersLinks';
import type { RankRow, ReportMode } from '../types';

const DAY_RANGES = [7, 14, 30, 60];
const toBars = (rows: RankRow[]) =>
  rows.map((r) => ({
    label: r.label,
    value: r.value,
    display: money(r.value),
    href: r.href,
  }));

function growthHint(pct: number | null | undefined) {
  if (pct == null) return null;
  const sign = pct > 0 ? '+' : '';
  return `${sign}${pct}% so với kỳ trước`;
}

function parseMode(raw: string | null): ReportMode {
  if (raw === 'quarter' || raw === 'days' || raw === 'month') return raw;
  return 'month';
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
        className={`mt-1.5 tabular-nums tracking-tight ${
          emphasize ? 'text-[1.65rem] font-semibold leading-none' : 'text-h2 font-semibold'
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

function Op({ children }: { children: ReactNode }) {
  return (
    <div className="hidden items-center justify-center text-h2 text-ink-faint sm:flex" aria-hidden>
      {children}
    </div>
  );
}

export default function ReportsPage() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const query = useMemo(() => buildQuery(params), [params]);
  const mode = query.mode;
  const [exporting, setExporting] = useState(false);

  const { data, isLoading, error, refetch } = useQuery({
    queryKey: ['report-sales', query],
    queryFn: () => reportsApi.sales(query),
  });

  const setMode = (next: ReportMode) => {
    if (next === 'month') setParams({ mode: 'month', ym: previousYearMonth() });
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
    if (!data) return;
    setExporting(true);
    try {
      downloadSalesReportExcel(data);
    } finally {
      setExporting(false);
    }
  };

  return (
    <>
      <PageHeader
        title="Báo cáo bán hàng"
        subtitle={
          data
            ? `${data.label} · ${data.fromDate} → ${data.toDate}`
            : 'Doanh thu, vốn hàng và lợi nhuận theo kỳ'
        }
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Select
              aria-label="Kiểu kỳ"
              className="!w-[140px]"
              value={mode}
              onChange={(e) => setMode(e.target.value as ReportMode)}
            >
              <option value="month">Theo tháng</option>
              <option value="quarter">Theo quý</option>
              <option value="days">X ngày qua</option>
            </Select>
            {mode === 'month' && (
              <Input
                type="month"
                aria-label="Tháng báo cáo"
                className="!w-[160px]"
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
                  className="!w-[100px]"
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
                  className="!w-[110px]"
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
                className="!w-[140px]"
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
              icon={<Download size={16} />}
              loading={exporting}
              disabled={!data || exporting}
              onClick={onExport}
            >
              Xuất Excel
            </Button>
          </div>
        }
      />
      {isLoading && <PageLoading />}
      {!!error && <ErrorState error={error} onRetry={refetch} />}
      {data && (
        <div className="space-y-4">
          <section className="overflow-hidden rounded-md border border-line bg-card shadow-card">
            <header className="flex flex-wrap items-center justify-between gap-2 border-b border-line px-4 py-2.5">
              <div>
                <h2 className="text-h2 text-ink">Chuỗi lợi nhuận kỳ</h2>
                <p className="text-small text-ink-muted">
                  Doanh thu − vốn hàng = lãi gộp · lãi gộp − chi phí SX = lãi ròng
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
                  hint={growthHint(data.revenueGrowthPct)}
                  to={ordersHref}
                  emphasize
                />
                <Op>−</Op>
                <Metric
                  label="Vốn hàng"
                  value={money(data.cogs)}
                  tip="Tổng vốn thành phẩm đã bán (ĐG lúc xuất × SL). Bấm để xem đơn."
                  to={ordersHref}
                  emphasize
                />
                <Op>=</Op>
                <Metric
                  label="Lợi nhuận gộp"
                  value={money(data.profit)}
                  tip="Doanh thu − vốn hàng"
                  hint={growthHint(data.profitGrowthPct)}
                  emphasize
                />
              </div>
            </div>

            <div className="px-4 py-4">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1fr_auto_1fr_auto_1fr] sm:items-stretch">
                <Metric
                  label="Lãi gộp"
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
                  tip="Lãi gộp − chi phí SX (điện/nước/gas)"
                  hint={growthHint(data.netProfitGrowthPct)}
                  emphasize
                  danger={data.netProfit < 0}
                />
              </div>
            </div>

            <div className="grid grid-cols-2 border-t border-line sm:grid-cols-2">
              <Link
                to={ordersHref}
                className="border-r border-line px-4 py-3 transition hover:bg-rowalt/50"
              >
                <div className="text-micro font-semibold uppercase tracking-wide text-ink-faint">
                  Số đơn
                </div>
                <div className="mt-1 text-h2 font-semibold tabular-nums text-ink">
                  {num(data.orderCount)}
                </div>
                {growthHint(data.orderCountGrowthPct) ? (
                  <div className="mt-0.5 text-micro text-ink-faint">
                    {growthHint(data.orderCountGrowthPct)}
                  </div>
                ) : null}
              </Link>
              <div className="px-4 py-3">
                <div className="flex items-center gap-1 text-micro font-semibold uppercase tracking-wide text-ink-faint">
                  Giá trị đơn TB
                  <InfoTip label="AOV">Doanh thu ÷ số đơn trong kỳ</InfoTip>
                </div>
                <div className="mt-1 text-h2 font-semibold tabular-nums text-ink">
                  {money(data.avgOrder)}
                </div>
              </div>
            </div>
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
              height={280}
              onBarClick={(_d, i) => {
                const period = data.series[i]?.date;
                if (!period) return;
                const range = periodToDateRange(period, data.groupBy);
                navigate(completedOrdersHref(range));
              }}
              data={data.series.map((p) => {
                const range = periodToDateRange(p.date, data.groupBy);
                return {
                  label: seriesLabel(p.date, data.groupBy),
                  value: p.revenue,
                  display: `${money(p.revenue)} · ${p.orders} đơn`,
                  href: completedOrdersHref(range),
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
