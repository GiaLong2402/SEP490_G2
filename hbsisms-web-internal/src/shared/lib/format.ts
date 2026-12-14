/** Hiển thị tiền VNĐ làm tròn đến đồng (không hiện phần thập phân). */
const moneyFmt = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 0 });
const numFmt = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 });

export const money = (value: number | null | undefined) =>
  value === null || value === undefined ? '—' : `${moneyFmt.format(Math.round(value))} ₫`;
export const num = (value: number | null | undefined) =>
  value === null || value === undefined ? '—' : numFmt.format(value);

/** Chỉ giữ chữ số từ ô nhập (bỏ dấu nghìn / khoảng trắng). */
export function parseThousands(display: string) {
  return display.replace(/\D/g, '');
}

/** Hiển thị hàng nghìn kiểu Việt: 150000 → 150.000 */
export function formatThousands(digits: string) {
  const raw = parseThousands(digits);
  if (!raw) return '';
  return raw.replace(/\B(?=(\d{3})+(?!\d))/g, '.');
}

/** Tiền rút gọn cho nhãn hẹp: 18,5 tr */
export function moneyShort(value: number) {
  const abs = Math.abs(value);
  const fmt = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 1 });
  if (abs >= 1e9) return `${fmt(value / 1e9)} tỷ`;
  if (abs >= 1e6) return `${fmt(value / 1e6)} tr`;
  if (abs >= 1e3) return `${fmt(value / 1e3)} k`;
  return String(value);
}

/** Bỏ dấu tiếng Việt để tìm kiếm phía giao diện. */
export const foldText = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[đĐ]/g, 'd').toLowerCase();

/** Múi giờ cửa hàng — mọi hiển thị ngày/giờ Instant từ API theo VN. */
export const VN_TZ = 'Asia/Ho_Chi_Minh';

function vnParts(value: string | Date, options: Intl.DateTimeFormatOptions) {
  const d = value instanceof Date ? value : new Date(value);
  const map: Record<string, string> = {};
  for (const p of new Intl.DateTimeFormat('en-GB', { timeZone: VN_TZ, ...options }).formatToParts(d)) {
    if (p.type !== 'literal') map[p.type] = p.value;
  }
  return map;
}

export function date(value: string | null | undefined) {
  if (!value) return '—';
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    const [y, m, d] = value.split('-');
    return `${d}/${m}/${y}`;
  }
  const p = vnParts(value, { day: '2-digit', month: '2-digit', year: 'numeric' });
  return `${p.day}/${p.month}/${p.year}`;
}

/** ISO → "HH:mm · DD/MM/YYYY" (giờ Việt Nam). */
export function dateTime(value: string | null | undefined) {
  if (!value) return '—';
  const p = vnParts(value, {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  });
  return `${p.hour}:${p.minute} · ${p.day}/${p.month}/${p.year}`;
}

/** dd/mm/yyyy - hh:mm:ss: đầy đủ năm và giây (dùng ở khu Nhập kho). */
export function dateTimeFull(value: string | null | undefined) {
  if (!value) return '-';
  const p = vnParts(value, {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  });
  return `${p.day}/${p.month}/${p.year} - ${p.hour}:${p.minute}:${p.second}`;
}

/** "Ngày D tháng M năm YYYY" theo giờ Việt Nam (biên lai). */
export function receiptDateText(value: string | null | undefined) {
  const p = vnParts(value || new Date(), { day: 'numeric', month: 'numeric', year: 'numeric' });
  return `Ngày ${Number(p.day)} tháng ${Number(p.month)} năm ${p.year}`;
}

export function daysUntil(value: string | null | undefined) {
  if (!value) return null;
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  return Math.round((new Date(`${value.slice(0, 10)}T00:00:00`).getTime() - today.getTime()) / 86_400_000);
}

/** Ngày lịch theo Asia/Ho_Chi_Minh — khớp nút «Hôm nay» / lọc `scheduledDate` với BE. */
export function todayISO(offsetDays = 0) {
  const ms = Date.now() + offsetDays * 86_400_000;
  return new Date(ms).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
}

/**
 * Cộng ngày lịch (VN) từ ngày hoặc Instant ISO — dùng gợi ý hiệu lực báo giá (= tiếp nhận + 1 ngày).
 */
export function datePlusDaysISO(value: string | null | undefined, days: number) {
  if (!value) return todayISO(days);
  const p = /^\d{4}-\d{2}-\d{2}$/.test(value.trim())
    ? { year: value.slice(0, 4), month: value.slice(5, 7), day: value.slice(8, 10) }
    : vnParts(value, { day: '2-digit', month: '2-digit', year: 'numeric' });
  const startMs = new Date(`${p.year}-${p.month}-${p.day}T12:00:00+07:00`).getTime();
  if (!Number.isFinite(startMs)) return todayISO(days);
  return new Date(startMs + days * 86_400_000).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
}
