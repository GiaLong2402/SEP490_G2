import { useState } from 'react';
import { Link } from 'react-router-dom';
import { moneyShort } from '@/shared/lib/format';

export interface BarDatum {
  label: string;
  value: number;
  /** Chữ hiện trong tooltip, mặc định là giá trị rút gọn. */
  display?: string;
  /** Deep-link khi bấm cột / dòng xếp hạng. */
  href?: string;
}

function niceMax(value: number) {
  if (value <= 0) return 1;
  const mag = 10 ** Math.floor(Math.log10(value));
  const step = [1, 2, 2.5, 5, 10].find((s) => s * mag >= value) ?? 10;
  return step * mag;
}

/**
 * Biểu đồ cột một chuỗi: một màu, không cần chú giải vì tiêu đề thẻ đã gọi tên.
 * Có tooltip khi rê/focus và bảng số liệu thay thế cho trình đọc màn hình.
 */
export function BarChart({
  data,
  height = 200,
  title,
  onBarClick,
}: {
  data: BarDatum[];
  height?: number;
  title: string;
  /** Bấm cột / dòng bảng — dùng cho drill-down. */
  onBarClick?: (datum: BarDatum, index: number) => void;
}) {
  const [active, setActive] = useState<number | null>(null);
  const max = niceMax(Math.max(...data.map((d) => d.value), 0));
  const ticks = [0, 0.5, 1].map((t) => t * max);
  // ~8–10 nhãn trên trục; luôn hiện điểm đầu/cuối để dễ đọc theo lịch.
  const labelEvery = Math.max(1, Math.ceil(data.length / 10));
  const showLabel = (i: number) =>
    i === 0 || i === data.length - 1 || i % labelEvery === 0;
  const clickable = !!onBarClick || data.some((d) => d.href);

  const activate = (d: BarDatum, i: number) => {
    if (onBarClick) onBarClick(d, i);
    else if (d.href) window.location.assign(d.href);
  };

  return (
    <figure className="m-0">
      <div className="relative flex" style={{ height }} onMouseLeave={() => setActive(null)}>
        <div className="relative w-12 shrink-0 text-right text-micro font-normal text-ink-faint" aria-hidden>
          {ticks.map((t) => (
            <span key={t} className="absolute right-2 -translate-y-1/2" style={{ bottom: `calc(${(t / max) * 100}% - 7px + ${t === 0 ? 7 : 0}px)` }}>
              {moneyShort(t)}
            </span>
          ))}
        </div>
        <div className="relative flex flex-1 items-end gap-[2px] border-b border-field">
          {ticks.slice(1).map((t) => (
            <div key={t} className="absolute inset-x-0 border-t border-line" style={{ bottom: `${(t / max) * 100}%` }} aria-hidden />
          ))}
          {data.map((d, i) => (
            <button
              key={`${d.label}-${i}`}
              type="button"
              aria-label={`${d.label}: ${d.display ?? moneyShort(d.value)}${clickable ? ' — xem đơn' : ''}`}
              onMouseEnter={() => setActive(i)}
              onFocus={() => setActive(i)}
              onBlur={() => setActive(null)}
              onClick={() => activate(d, i)}
              className={`relative z-[1] flex h-full flex-1 items-end justify-center rounded-t-[4px] hover:bg-rowalt/60 ${clickable ? 'cursor-pointer' : ''}`}
            >
              <span className={`w-full max-w-[28px] rounded-t-[4px] ${active === i ? 'bg-primary-hover' : 'bg-primary'}`} style={{ height: `${(d.value / max) * 100}%`, minHeight: d.value > 0 ? 2 : 0 }} />
            </button>
          ))}
          {active !== null && (
            <div
              role="status"
              className="pointer-events-none absolute top-0 z-10 -translate-x-1/2 whitespace-nowrap rounded-sm border border-line bg-card px-2 py-1 text-small shadow-pop"
              style={{ left: `${Math.min(88, Math.max(12, ((active + 0.5) / data.length) * 100))}%` }}
            >
              <span className="text-ink-muted">{data[active].label}: </span>
              <span className="font-semibold tabular-nums">{data[active].display ?? moneyShort(data[active].value)}</span>
              {clickable && <span className="ml-1 text-ink-faint">· xem đơn</span>}
            </div>
          )}
        </div>
      </div>
      <div className="ml-12 mt-1 flex gap-[2px] text-micro font-normal text-ink-faint" aria-hidden>
        {data.map((d, i) => (
          <span key={`${d.label}-${i}`} className="flex w-0 flex-1 justify-center whitespace-nowrap">
            {showLabel(i) ? d.label : ''}
          </span>
        ))}
      </div>
      <details className="mt-2 text-small text-ink-muted">
        <summary className="cursor-pointer select-none">Xem bảng số liệu</summary>
        <div className="mt-2 max-h-64 overflow-auto rounded-md border border-line">
          <table className="w-full">
            <caption className="sr-only">{title}</caption>
            <thead className="sticky top-0 bg-card text-micro font-semibold uppercase tracking-wide text-ink-muted">
              <tr className="border-b border-line">
                <th scope="col" className="px-2 py-1.5 text-left font-semibold">
                  Ngày
                </th>
                <th scope="col" className="px-2 py-1.5 text-right font-semibold">
                  Doanh thu
                </th>
              </tr>
            </thead>
            <tbody>
              {data.map((d, i) => (
                <tr key={`${d.label}-${i}`} className="border-t border-line">
                  <th scope="row" className="px-2 py-1 text-left font-normal tabular-nums">
                    {d.href || onBarClick ? (
                      <button
                        type="button"
                        className="text-primary hover:underline"
                        onClick={() => activate(d, i)}
                      >
                        {d.label}
                      </button>
                    ) : (
                      d.label
                    )}
                  </th>
                  <td className="num px-2 py-1 text-right text-ink">{d.display ?? moneyShort(d.value)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </figure>
  );
}

/** Xếp hạng theo cột ngang: nhãn và số luôn dùng màu chữ, không dùng màu cột. */
export function RankBars({ data }: { data: BarDatum[] }) {
  const max = Math.max(...data.map((d) => d.value), 1);
  return (
    <ul className="space-y-2.5">
      {data.map((d) => {
        const body = (
          <>
            <div className="mb-1 flex justify-between gap-3 text-small">
              <span className="min-w-0 truncate text-ink">{d.label}</span>
              <span className="num text-ink-muted">{d.display ?? moneyShort(d.value)}</span>
            </div>
            <div className="h-2 rounded-r-[4px] bg-rowalt">
              <div className="h-full rounded-r-[4px] bg-primary" style={{ width: `${(d.value / max) * 100}%` }} />
            </div>
          </>
        );
        return (
          <li key={d.label}>
            {d.href ? (
              <Link to={d.href} className="block rounded-sm transition hover:bg-rowalt/60">
                {body}
              </Link>
            ) : (
              body
            )}
          </li>
        );
      })}
    </ul>
  );
}
