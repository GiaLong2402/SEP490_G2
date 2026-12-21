/** Deep-link sang danh sách đơn COMPLETED theo khoảng ngày / khách / variant. */

export function completedOrdersHref(opts: {
  from: string;
  to: string;
  customerId?: number | null;
  variantId?: number | null;
  q?: string;
}) {
  const p = new URLSearchParams();
  p.set('state', 'completed');
  p.set('fromReport', '1');
  p.set('excludeRefunded', 'true');
  p.set('placedFrom', opts.from);
  p.set('placedTo', opts.to);
  if (opts.customerId != null) p.set('customerId', String(opts.customerId));
  if (opts.variantId != null) p.set('variantId', String(opts.variantId));
  if (opts.q?.trim()) p.set('q', opts.q.trim());
  return `/orders?${p.toString()}`;
}

/** Deep-link mọi đơn tạo doanh thu trong khoảng: hoàn tất + đơn hủy giữ cọc / hoàn một phần. */
export function revenueOrdersHref(opts: { from: string; to: string }) {
  const p = new URLSearchParams();
  p.set('voidOutcome', 'revenue');
  p.set('fromReport', '1');
  p.set('placedFrom', opts.from);
  p.set('placedTo', opts.to);
  return `/orders?${p.toString()}`;
}

/** Chuỗi period API (yyyy-MM-dd | yyyy-MM) → khoảng ngày inclusive. */
export function periodToDateRange(period: string, groupBy: 'day' | 'month') {
  if (groupBy === 'month' && /^\d{4}-\d{2}$/.test(period)) {
    const [y, m] = period.split('-').map(Number);
    const last = new Date(y, m, 0).getDate();
    return {
      from: `${period}-01`,
      to: `${period}-${String(last).padStart(2, '0')}`,
    };
  }
  const day = period.slice(0, 10);
  return { from: day, to: day };
}

export function productionOverheadHref(yearMonth?: string) {
  if (yearMonth && /^\d{4}-(0[1-9]|1[0-2])$/.test(yearMonth)) {
    return `/production-overhead?ym=${yearMonth}`;
  }
  return '/production-overhead';
}
