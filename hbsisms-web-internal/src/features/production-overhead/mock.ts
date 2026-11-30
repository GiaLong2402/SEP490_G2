import { ApiError } from '@/shared/api/client';
import { mock } from '@/shared/api/mockServer';
import type { ProductionOverheadLine, ProductionOverheadMonth } from './types';

const months: ProductionOverheadMonth[] = [];
let nextMonthId = 1;
let nextLineId = 1;

function totalOf(lines: ProductionOverheadLine[]) {
  return lines.reduce((s, l) => s + Number(l.amount || 0), 0);
}

function requireYm(ym: string) {
  if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(ym)) {
    throw new ApiError(400, 'yearMonth không hợp lệ (yyyy-MM)');
  }
  return ym;
}

/** Chu kỳ [25 tháng trước, 25 tháng nhãn). */
function cycleDates(ym: string) {
  const [y, m] = ym.split('-').map(Number);
  const end = new Date(y, m - 1, 25);
  const start = new Date(y, m - 1, 25);
  start.setMonth(start.getMonth() - 1);
  const iso = (d: Date) =>
    `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  return { cycleStart: iso(start), cycleEnd: iso(end) };
}

mock('GET', '/production-overheads', () =>
  [...months]
    .sort((a, b) => b.yearMonth.localeCompare(a.yearMonth))
    .map((m) => ({ ...m, lines: [] })),
);

mock('GET', '/production-overheads/:yearMonth', ({ params }) => {
  const ym = requireYm(String(params.yearMonth));
  const month = months.find((m) => m.yearMonth === ym);
  if (!month) throw new ApiError(404, `Không tìm thấy chi phí tháng ${ym}`);
  return month;
});

mock('PUT', '/production-overheads/:yearMonth', ({ params, body }) => {
  const ym = requireYm(String(params.yearMonth));
  const payload = body as { note?: string | null; lines?: ProductionOverheadLine[] };
  const rawLines = Array.isArray(payload.lines) ? payload.lines : [];
  if (rawLines.some((l) => !(Number(l.amount) > 0))) {
    throw new ApiError(400, 'Số tiền phải > 0');
  }
  const lines = rawLines.map((l) => ({
    id: nextLineId++,
    category: l.category,
    amount: Math.round(Number(l.amount) * 100) / 100,
    description: l.description?.trim() || null,
  }));
  const now = new Date().toISOString();
  const cycle = cycleDates(ym);
  let month = months.find((m) => m.yearMonth === ym);
  if (!month) {
    month = {
      id: nextMonthId++,
      yearMonth: ym,
      note: payload.note?.trim() || null,
      totalAmount: totalOf(lines),
      lines,
      ...cycle,
      createdAt: now,
      updatedAt: now,
    };
    months.push(month);
  } else {
    month.note = payload.note?.trim() || null;
    month.lines = lines;
    month.totalAmount = totalOf(lines);
    month.cycleStart = cycle.cycleStart;
    month.cycleEnd = cycle.cycleEnd;
    month.updatedAt = now;
  }
  return month;
});

mock('DELETE', '/production-overheads/:yearMonth', ({ params }) => {
  const ym = requireYm(String(params.yearMonth));
  const idx = months.findIndex((m) => m.yearMonth === ym);
  if (idx < 0) throw new ApiError(404, `Không tìm thấy chi phí tháng ${ym}`);
  months.splice(idx, 1);
});
