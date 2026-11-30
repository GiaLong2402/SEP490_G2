import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Download } from 'lucide-react';
import { money, num } from '@/shared/lib/format';
import {
  BarChart,
  Button,
  Card,
  ErrorState,
  Input,
  PageHeader,
  PageLoading,
  RankBars,
  Select,
  StatCard,
  StatGrid,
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

function growthHint(pct: number | null | undefined, previousValue: number | null | undefined) {
  if (pct != null) {
    const sign = pct > 0 ? '+' : '';
    return `${sign}${pct}% so với kỳ trước`;
  }
  if (previousValue != null && previousValue === 0) {
    return 'Kỳ trước: 0';
  }
  if (previousValue == null) return 'Không so sánh được với kỳ trước';
  return 'Không so sánh được với kỳ trước';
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
  const overheadHint =
    mode === 'days'
      ? 'Điện/nước/ga… theo chu kỳ 25→25, chia đều ngày giao với khoảng xem'
      : 'Chi phí SX theo chu kỳ 25→25 khớp kỳ báo cáo (nhập ở Chi phí sản xuất)';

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
        <>
          <div className="mb-3 flex flex-wrap items-center gap-2 text-small text-ink-muted">
            <span>
              Kỳ: <span className="font-medium text-ink">{data.label}</span> ({data.fromDate} →{' '}
              {data.toDate})
            </span>
            <Link to={ordersHref} className="text-primary hover:underline">
              Xem đơn kỳ này
            </Link>
          </div>
          <StatGrid>
            <StatCard
              label="Doanh thu"
              value={money(data.revenue)}
              hint={growthHint(data.revenueGrowthPct, data.previousRevenue)}
              to={ordersHref}
            />
            <StatCard
              label="Lợi nhuận gộp"
              value={money(data.profit)}
              hint={growthHint(data.profitGrowthPct, data.previousProfit)}
            />
            <StatCard
              label="Chi phí SX"
              value={money(data.overhead)}
              hint={overheadHint}
              to={productionOverheadHref(overheadYm(query))}
            />
            <StatCard
              label="Lợi nhuận ròng"
              value={money(data.netProfit)}
              hint={growthHint(data.netProfitGrowthPct, data.previousNetProfit)}
              tone={data.netProfit < 0 ? 'danger' : undefined}
            />
            <StatCard
              label="Số đơn"
              value={num(data.orderCount)}
              hint={growthHint(data.orderCountGrowthPct, data.previousOrderCount)}
              to={ordersHref}
            />
            <StatCard label="Giá trị đơn trung bình" value={money(data.avgOrder)} />
          </StatGrid>
          <Card title={chartTitle} className="mb-4">
            <BarChart
              title={chartTitle}
              height={240}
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
            <Card title="Theo sản phẩm">
              <RankBars data={toBars(data.topProducts)} />
            </Card>
            <Card title="Theo khách hàng">
              <RankBars data={toBars(data.topCustomers)} />
            </Card>
          </div>
        </>
      )}
    </>
  );
}
