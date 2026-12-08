import { money, num } from '@/shared/lib/format';
import type { SupplierSuggestionItem, SupplierSuggestions as Suggestions } from '../types';

const pct = (rate: number) => `${Math.round(rate * 100)}%`;

/** Một nhà cung cấp gợi ý trong ô chọn: dòng chi tiết + màu (xanh/vàng/đỏ theo % giao không trễ, xám = chưa đủ dữ liệu). */
export interface PickerSuggestion {
  id: number;
  detail: string;
  tone: 'green' | 'amber' | 'red' | 'muted';
  /** Đứng đầu gợi ý (đã đủ dữ liệu để xếp hạng). */
  best?: boolean;
}

const toneOf = (rate: number | null): PickerSuggestion['tone'] => (rate === null ? 'muted' : rate >= 0.8 ? 'green' : rate >= 0.6 ? 'amber' : 'red');

/**
 * Gộp gợi ý của các nguyên liệu trong một khung thành danh sách cho ô chọn nhà cung cấp.
 * Một món: "Giao không trễ 90% · 25.000 ₫/kg" (mua dưới ngưỡng thì ghi "Mới mua N lần", không tô màu %).
 * Nhiều món: NCC bán được nhiều món hơn lên trước, ghi "Từng bán 2/3 món".
 */
export function buildPickerSuggestions(
  materials: { id: number }[],
  byMaterial: Map<number, Suggestions>,
  unitLabel: (u: string) => string,
): PickerSuggestion[] {
  const tally = new Map<number, { count: number; ranked: boolean; rate: number | null; item: SupplierSuggestionItem }>();
  for (const m of materials) {
    for (const it of byMaterial.get(m.id)?.items ?? []) {
      const prev = tally.get(it.supplierId);
      const ranked = it.status === 'ranked';
      tally.set(it.supplierId, { count: (prev?.count ?? 0) + 1, ranked: (prev?.ranked ?? false) || ranked, rate: it.onTimeRate, item: it });
    }
  }
  const single = materials.length === 1;
  const rows = [...tally.entries()].sort(
    ([, a], [, b]) => b.count - a.count || Number(b.ranked) - Number(a.ranked) || (b.rate ?? -1) - (a.rate ?? -1),
  );
  return rows.map(([id, t], i) => {
    const price = `${money(t.item.avgPrice)}/${unitLabel(t.item.unit)}`;
    const rateText = t.rate === null ? null : `Giao không trễ ${pct(t.rate)}`;
    const detail = single
      ? t.ranked
        ? [rateText ?? 'Chưa có kết quả giao', price].join(' · ')
        : `Mới mua ${num(t.item.receiptCount)} lần, chưa đủ để đánh giá · ${price}`
      : [`Từng bán ${num(t.count)}/${num(materials.length)} món`, t.ranked ? rateText : null].filter(Boolean).join(' · ');
    return { id, detail, tone: t.ranked ? toneOf(t.rate) : 'muted', best: i === 0 && t.ranked };
  });
}
