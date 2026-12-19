/** Màu so với quy định: ok = trong mức (xanh lá), danger = vượt mức (đỏ). */
export type Severity = 'ok' | 'danger';

export const severityClass: Record<Severity, string> = {
  ok: 'font-medium text-green-fg',
  danger: 'font-medium text-red-fg',
};

/** Lệch số lượng: trong mức cho phép của nhóm hàng là xanh, vượt là đỏ. */
export const varianceSeverity = (percent: number, tolerance: number): Severity => (percent <= tolerance + 1e-9 ? 'ok' : 'danger');

/**
 * Hạn sử dụng còn lại tính từ ngày hàng về (các ngày dạng yyyy-mm-dd) so với số ngày tối thiểu của nhóm hàng (giống API).
 * null = không xét: món không có mức tối thiểu (khay, túi), chưa đủ ngày, hoặc đã quá hạn.
 */
export function shelfLifeOf(expDate: string | null, deliveredOn: string | null | undefined, minDays: number | null | undefined): { left: number; severity: Severity } | null {
  if (minDays == null || !expDate || !deliveredOn) return null;
  const left = Math.round((Date.parse(expDate) - Date.parse(deliveredOn)) / 86_400_000);
  if (Number.isNaN(left) || left < 0) return null;
  return { left, severity: left < minDays ? 'danger' : 'ok' };
}
