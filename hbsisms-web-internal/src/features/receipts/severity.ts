import { NEAR_EXPIRY_DAYS, SOON_EXPIRY_DAYS } from '@/features/suppliers/policy';

/** Mức nhắc khi nhận hàng: ok = xanh lá, warn = vàng, danger = đỏ. Chỉ để nhắc, không chặn nhập kho. */
export type Severity = 'ok' | 'warn' | 'danger';

/** Lệch số lượng quá mức cho phép: tới 10% là vàng, trên 10% là đỏ. */
const BIG_VARIANCE_PERCENT = 10;
/** Hạn sử dụng còn dưới mức tối thiểu (chỉnh ở màn Cấu hình) hoặc từ 7 ngày trở xuống là vàng; dưới 15% cả hạn hoặc từ 3 ngày trở xuống là đỏ. */
const CRITICAL_LIFE_PERCENT = 15;

export const severityClass: Record<Severity, string> = {
  ok: 'font-medium text-green-fg',
  warn: 'font-semibold text-[color:var(--yellow-fg)]',
  danger: 'font-medium text-red-fg',
};

export function varianceSeverity(percent: number, tolerance: number): Severity {
  if (percent <= tolerance + 1e-9) return 'ok';
  return percent <= BIG_VARIANCE_PERCENT + 1e-9 ? 'warn' : 'danger';
}

const daysBetween = (from: string, to: string) => Math.round((Date.parse(to) - Date.parse(from)) / 86_400_000);

/**
 * Hạn còn lại tính từ ngày hàng về (các ngày dạng yyyy-mm-dd): chữ hiển thị và mức màu, áp dụng cho mọi loại hàng.
 * Chưa có ngày sản xuất thì chỉ xét theo số ngày. minShelfLife: mức tối thiểu từ API, ví dụ "1/3".
 */
export function shelfLifeOf(mfgDate: string | null, expDate: string, deliveredOn: string, minShelfLife: string): { text: string; severity: Severity } | null {
  const left = daysBetween(deliveredOn, expDate);
  if (Number.isNaN(left) || left < 0) return null;
  const total = mfgDate ? daysBetween(mfgDate, expDate) : null;
  const percent = total === null ? null : total > 0 ? (left / total) * 100 : 0;
  const [part, whole] = minShelfLife.split('/').map(Number);
  const belowMin = total !== null && left * whole < total * part;
  const severity: Severity =
    left <= NEAR_EXPIRY_DAYS || (percent !== null && percent < CRITICAL_LIFE_PERCENT) ? 'danger' : belowMin || left <= SOON_EXPIRY_DAYS ? 'warn' : 'ok';
  // Hàng sản xuất ngay ngày về thì còn nguyên hạn: ghi "100%" không nói thêm gì nên chỉ ghi số ngày.
  const life = total !== null && percent !== null && left < total ? `${left}/${total} ngày (${Math.floor(percent)}%)` : `${left} ngày`;
  const why = severity === 'danger' ? ', sắp hết hạn' : severity === 'warn' ? (belowMin ? `, dưới mức ${minShelfLife}` : ', gần hết hạn') : '';
  return { text: `còn ${life}${why}`, severity };
}
