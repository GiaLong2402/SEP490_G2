import { num } from '@/shared/lib/format';
import type { ReceiptLineView, ReceiptListItem } from './types';

const round3 = (n: number) => Math.round(n * 1000) / 1000;

/** Số nhà cung cấp đã giao: nhiều hơn số vào kho khi giao dư mà Chủ chưa lấy hoặc không lấy. */
export const deliveredOf = (line: ReceiptLineView) => line.qtyDelivered ?? line.qtyReceived;

/** Các món còn phần giao dư chưa vào kho, chờ Chủ quyết. */
export const excessLines = (r: ReceiptListItem) => r.lines.filter((l) => (l.qtyExcessPending ?? 0) > 0);

/** "Mực ống 5 kg, Tôm sú 2 kg": phần dư còn chờ của phiếu. */
export const excessText = (r: ReceiptListItem, unitLabel: (unit: string) => string) =>
  excessLines(r).map((l) => `${l.rawMaterialName} ${num(l.qtyExcessPending)} ${unitLabel(l.unit)}`).join(', ');

const isShort = (l: ReceiptLineView) =>
  l.qtyReceived !== null && l.qtyExpected > 0 && ((l.qtyExpected - l.qtyReceived) / l.qtyExpected) * 100 > l.qtyTolerancePercent + 1e-9;

/** Các món giao thiếu quá mức cho phép. */
export const shortLines = (r: ReceiptListItem) =>
  r.status !== 'completed' ? [] : r.lines.filter(isShort).map((line) => ({ line, qty: round3(line.qtyExpected - (line.qtyReceived ?? 0)) }));

/** "Mực ống 5 kg, Tôm sú 2 kg": phần giao thiếu của phiếu. */
export const shortText = (r: ReceiptListItem, unitLabel: (unit: string) => string) =>
  shortLines(r).map(({ line, qty }) => `${line.rawMaterialName} ${num(qty)} ${unitLabel(line.unit)}`).join(', ');

/** Mở form lập phiếu bù, điền sẵn các món còn thiếu; lập xong quay lại phiếu này. */
export function compensationUrl(r: ReceiptListItem) {
  const query = new URLSearchParams({
    new: 'raw',
    lines: shortLines(r).map(({ line, qty }) => `${line.rawMaterialId}:${qty}`).join(','),
    compensatesId: String(r.id),
    compensates: r.code,
    returnTo: `/receipts/${r.id}`,
  });
  if (r.forProductionOrderId && r.forProductionOrderCode) {
    query.set('forOrderId', String(r.forProductionOrderId));
    query.set('forOrder', r.forProductionOrderCode);
  }
  return `/receipts?${query}`;
}

/** Nhãn "Giao dư 5 kg (10%)"; nhiều món cùng dư thì chỉ ghi "Giao dư". */
export function overLabel(r: ReceiptListItem, unitLabel: (unit: string) => string) {
  const over = r.lines.flatMap((line) => {
    const diff = round3((deliveredOf(line) ?? 0) - line.qtyExpected);
    const percent = line.qtyExpected > 0 ? (diff / line.qtyExpected) * 100 : 0;
    return percent > line.qtyTolerancePercent + 1e-9 ? [{ line, diff, percent }] : [];
  });
  if (over.length !== 1) return 'Giao dư';
  const [{ line, diff, percent }] = over;
  return `Giao dư ${num(diff)} ${unitLabel(line.unit)} (${percent.toLocaleString('vi-VN', { maximumFractionDigits: 2 })}%)`;
}
