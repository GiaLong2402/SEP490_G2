import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate } from 'react-router-dom';
import { money, num } from '@/shared/lib/format';
import { BarChart, Card, ErrorState, InfoTip, PageLoading } from '@/shared/ui';
import { reportsApi } from '../api';
import type { YearMonthPoint, YearlyReport } from '../types';

function pad2(n: number) {
  return String(n).padStart(2, '0');
}

/** % thay đổi; {@code null} khi kỳ gốc bằng 0 (chưa có dữ liệu để so). */
function changePct(current: number, base: number | undefined): number | null {
  if (base == null || base <= 0) return null;
  return Math.round(((current - base) / base) * 1000) / 10;
}

function PctText({ value }: { value: number | null }) {
  if (value == null) return <span className="text-ink-faint">—</span>;
  const cls = value > 0 ? 'text-green-fg' : value < 0 ? 'text-red-fg' : 'text-ink-muted';
  const sign = value > 0 ? '+' : '';
  return (
    <span className={`tabular-nums ${cls}`}>
      {sign}
      {value.toLocaleString('vi-VN')}%
    </span>
  );
}

function monthHref(year: number, month: number) {
  return `/reports?mode=month&ym=${year}-${pad2(month)}`;
}

function SummaryCard({
  label,
  value,
  growth,
  prevLabel,
  danger,
}: {
  label: string;
  value: string;
  growth: number | null;
  prevLabel: string;
  danger?: boolean;
}) {
  return (
    <div className="min-w-0 rounded-md border border-line bg-card px-4 py-3.5 shadow-card">
      <div className="text-micro font-semibold uppercase tracking-wide text-ink-faint">{label}</div>
      <div
        className={`mt-1.5 break-words text-h1 font-semibold leading-none tabular-nums tracking-tight sm:text-[1.5rem] ${
          danger ? 'text-red-fg' : 'text-ink'
        }`}
      >
        {value}
      </div>
      <div className="mt-1.5 text-micro text-ink-faint">
        {growth == null ? (
          'Chưa có dữ liệu năm trước để so sánh'
        ) : (
          <>
            <PctText value={growth} /> {prevLabel}
          </>
        )}
      </div>
    </div>
  );
}

export default function YearlyReportView({ year }: { year: number }) {
  const navigate = useNavigate();
  const { data, isLoading, error, refetch } = useQuery<YearlyReport>({
    queryKey: ['report-yearly', year],
    queryFn: () => reportsApi.yearly(year),
  });

  if (isLoading) return <PageLoading />;
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return null;

  const { months, previousMonths, total, previousTotal, elapsedMonths } = data;
  const prevYear = year - 1;
  const partial = elapsedMonths > 0 && elapsedMonths < 12;
  const prevLabel = partial
    ? `so với ${elapsedMonths} tháng đầu năm ${prevYear}`
    : `so với năm ${prevYear}`;
  const hasAnyPrev = previousMonths.some((m) => m.revenue > 0 || m.orderCount > 0);

  const bestMonth = months
    .filter((m) => !m.future && m.revenue > 0)
    .reduce<YearMonthPoint | null>((best, m) => (best == null || m.revenue > best.revenue ? m : best), null);

  const revenueBars = months.map((m) => ({
    label: `T${m.month}`,
    value: m.future ? 0 : m.revenue,
    display: m.future ? 'Chưa tới kỳ' : `${money(m.revenue)} · ${num(m.orderCount)} đơn`,
    href: m.future ? undefined : monthHref(year, m.month),
  }));
  const profitBars = months.map((m) => ({
    label: `T${m.month}`,
    value: m.future ? 0 : Math.max(0, m.profit),
    display: m.future ? 'Chưa tới kỳ' : money(m.profit),
    href: m.future ? undefined : monthHref(year, m.month),
  }));

  return (
    <div className="space-y-4">
      <section className="overflow-hidden rounded-md border border-line bg-card shadow-card">
        <header className="border-b border-line px-4 py-2.5">
          <h2 className="text-h2 text-ink">Tổng kết năm {year}</h2>
          <p className="text-small text-ink-muted">
            12 tháng theo chu kỳ 25→24 (tháng 1 từ 25/12/{prevYear}) · so cùng kỳ năm {prevYear}
          </p>
        </header>
        <div className="grid grid-cols-1 gap-3 px-4 py-4 sm:grid-cols-2 lg:grid-cols-4">
          <SummaryCard
            label="Doanh thu"
            value={money(total.revenue)}
            growth={data.revenueGrowthPct}
            prevLabel={prevLabel}
          />
          <SummaryCard
            label="Lợi nhuận gộp"
            value={money(total.profit)}
            growth={data.profitGrowthPct}
            prevLabel={prevLabel}
          />
          <SummaryCard
            label="Lợi nhuận ròng"
            value={money(total.netProfit)}
            growth={data.netProfitGrowthPct}
            prevLabel={prevLabel}
            danger={total.netProfit < 0}
          />
          <SummaryCard
            label="Số đơn hoàn tất"
            value={num(total.orderCount)}
            growth={data.orderCountGrowthPct}
            prevLabel={prevLabel}
          />
        </div>
        <div className="border-t border-line bg-rowalt/50 px-4 py-2 text-small text-ink-muted">
          {bestMonth ? (
            <>
              Tháng doanh thu cao nhất:{' '}
              <Link to={monthHref(year, bestMonth.month)} className="font-semibold text-primary hover:underline">
                Tháng {bestMonth.month}
              </Link>{' '}
              ({money(bestMonth.revenue)})
            </>
          ) : (
            'Chưa có doanh thu trong năm này'
          )}
          {total.retainedFromVoided > 0 && (
            <>
              {' '}
              · Gồm <span className="font-semibold tabular-nums text-ink">{money(total.retainedFromVoided)}</span> giữ
              lại từ đơn hủy
            </>
          )}
          {!hasAnyPrev && (
            <> · Năm {prevYear} chưa có dữ liệu bán hàng nên chưa so sánh được cùng kỳ</>
          )}
        </div>
      </section>

      <div className="grid gap-4 lg:grid-cols-2">
        <Card
          title="Doanh thu theo tháng"
          actions={<span className="text-micro text-ink-faint">Bấm cột để mở báo cáo tháng</span>}
        >
          <BarChart
            title="Doanh thu theo tháng"
            height={220}
            data={revenueBars}
            onBarClick={(d) => d.href && navigate(d.href)}
          />
        </Card>
        <Card
          title="Lợi nhuận gộp theo tháng"
          actions={<span className="text-micro text-ink-faint">Bấm cột để mở báo cáo tháng</span>}
        >
          <BarChart
            title="Lợi nhuận gộp theo tháng"
            height={220}
            data={profitBars}
            onBarClick={(d) => d.href && navigate(d.href)}
          />
        </Card>
      </div>

      <Card
        title="So sánh các tháng"
        actions={
          <span className="inline-flex items-center gap-1 text-micro text-ink-faint">
            So với tháng trước · so cùng tháng năm {prevYear}
            <InfoTip label="Cách so sánh">
              “So tháng trước” lấy tháng liền trước (tháng 1 so với tháng 12 năm {prevYear}). “So năm trước” lấy cùng
              tháng của năm {prevYear}. Hiện "—" khi kỳ gốc chưa có doanh thu.
            </InfoTip>
          </span>
        }
      >
        <div className="-mx-1 overflow-x-auto px-1">
          <table className="w-full min-w-[820px] border-collapse text-small">
            <thead>
              <tr className="border-b border-line text-micro uppercase tracking-wide text-ink-faint">
                <th className="py-2 pr-3 text-left font-semibold">Tháng</th>
                <th className="px-3 py-2 text-right font-semibold">Doanh thu</th>
                <th className="px-3 py-2 text-right font-semibold">So tháng trước</th>
                <th className="px-3 py-2 text-right font-semibold">Cùng tháng {prevYear}</th>
                <th className="px-3 py-2 text-right font-semibold">So năm trước</th>
                <th className="px-3 py-2 text-right font-semibold">Lợi nhuận gộp</th>
                <th className="px-3 py-2 text-right font-semibold">Lợi nhuận ròng</th>
                <th className="py-2 pl-3 text-right font-semibold">Số đơn</th>
              </tr>
            </thead>
            <tbody>
              {months.map((m, i) => {
                const prevMonth = i === 0 ? previousMonths[11] : months[i - 1];
                const sameLastYear = previousMonths[i];
                const mom = m.future ? null : changePct(m.revenue, prevMonth?.revenue);
                const yoy = m.future ? null : changePct(m.revenue, sameLastYear?.revenue);
                return (
                  <tr
                    key={m.month}
                    className={`border-b border-line/60 ${m.future ? 'text-ink-faint' : 'hover:bg-rowalt/40'}`}
                  >
                    <td className="py-2 pr-3">
                      {m.future ? (
                        <span>Tháng {m.month}</span>
                      ) : (
                        <Link to={monthHref(year, m.month)} className="font-medium text-primary hover:underline">
                          Tháng {m.month}
                        </Link>
                      )}
                      <div className="text-micro text-ink-faint">
                        {m.fromDate.slice(8, 10)}/{m.fromDate.slice(5, 7)} → {m.toDate.slice(8, 10)}/
                        {m.toDate.slice(5, 7)}
                      </div>
                    </td>
                    <td className="px-3 py-2 text-right tabular-nums">{m.future ? '—' : money(m.revenue)}</td>
                    <td className="px-3 py-2 text-right">
                      <PctText value={mom} />
                    </td>
                    <td className="px-3 py-2 text-right tabular-nums">
                      {sameLastYear && sameLastYear.revenue > 0 ? money(sameLastYear.revenue) : '—'}
                    </td>
                    <td className="px-3 py-2 text-right">
                      <PctText value={yoy} />
                    </td>
                    <td className="px-3 py-2 text-right tabular-nums">{m.future ? '—' : money(m.profit)}</td>
                    <td
                      className={`px-3 py-2 text-right tabular-nums ${
                        !m.future && m.netProfit < 0 ? 'text-red-fg' : ''
                      }`}
                    >
                      {m.future ? '—' : money(m.netProfit)}
                    </td>
                    <td className="py-2 pl-3 text-right tabular-nums">{m.future ? '—' : num(m.orderCount)}</td>
                  </tr>
                );
              })}
            </tbody>
            <tfoot>
              <tr className="border-t-2 border-line font-semibold text-ink">
                <td className="py-2.5 pr-3">{partial ? `${elapsedMonths} tháng đầu năm` : `Cả năm ${year}`}</td>
                <td className="px-3 py-2.5 text-right tabular-nums">{money(total.revenue)}</td>
                <td className="px-3 py-2.5" />
                <td className="px-3 py-2.5 text-right tabular-nums">
                  {previousTotal.revenue > 0 ? money(previousTotal.revenue) : '—'}
                </td>
                <td className="px-3 py-2.5 text-right">
                  <PctText value={data.revenueGrowthPct} />
                </td>
                <td className="px-3 py-2.5 text-right tabular-nums">{money(total.profit)}</td>
                <td className={`px-3 py-2.5 text-right tabular-nums ${total.netProfit < 0 ? 'text-red-fg' : ''}`}>
                  {money(total.netProfit)}
                </td>
                <td className="py-2.5 pl-3 text-right tabular-nums">{num(total.orderCount)}</td>
              </tr>
            </tfoot>
          </table>
        </div>
      </Card>
    </div>
  );
}
