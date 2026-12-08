import { Chip, InfoTip } from '@/shared/ui';
import type { Tone } from '@/shared/domain/enums';
import { date } from '@/shared/lib/format';
import type { DeliveryStatus, ReceiptListItem } from '../types';

/** Ô lọc "Giao hàng" (thêm "Giao thiếu" — không phải một tình trạng riêng). */
export const deliveryFilterLabels: Record<DeliveryStatus | 'short', string> = {
  waiting: 'Đang chờ giao',
  overdue: 'Quá hẹn chưa giao',
  early: 'Giao sớm',
  on_time: 'Giao đúng hẹn',
  late: 'Giao trễ',
  not_delivered: 'Không giao',
  short: 'Giao thiếu',
};

/** Nhãn ngắn + màu cho một tình trạng giao hàng. */
export function deliveryBadge(status: DeliveryStatus, days: number | null): { label: string; tone: Tone } {
  const n = days ?? 0;
  switch (status) {
    case 'waiting':
      return n === 0 ? { label: 'Hẹn hôm nay', tone: 'blue' } : { label: `Còn ${n} ngày`, tone: 'neutral' };
    case 'overdue':
      return { label: `Quá hẹn ${n} ngày`, tone: 'amber' };
    case 'early':
      return { label: `Sớm ${n} ngày`, tone: 'blue' };
    case 'on_time':
      return { label: 'Đúng hẹn', tone: 'green' };
    case 'late':
      return { label: `Trễ ${n} ngày`, tone: 'red' };
    case 'not_delivered':
      return { label: 'Không giao', tone: 'red' };
  }
}

/** Tình trạng giao hàng nếu hàng về ngày {@code deliveredOn} (để xem trước trong hộp thoại nhập kho). */
export function judgeDelivery(deliveredOn: string, dueDate: string): { label: string; tone: Tone } {
  const days = Math.round((Date.parse(deliveredOn) - Date.parse(dueDate)) / 86_400_000);
  return deliveryBadge(days < 0 ? 'early' : days === 0 ? 'on_time' : 'late', Math.abs(days));
}

/**
 * Dòng phụ dưới chip trạng thái ở danh sách phiếu nhập: ngày hẹn, sớm / đúng hẹn / trễ / quá hẹn, giao thiếu,
 * số lần dời hẹn. Bấm (i) xem chi tiết ngày hẹn ban đầu, ngày hàng về, lý do dời.
 */
export function DeliveryInfo({ receipt: r }: { receipt: ReceiptListItem }) {
  const d = r.delivery;
  if (!d) {
    // Phiếu thành phẩm chờ nhập (từ lệnh sản xuất).
    if (r.status !== 'pending') return null;
    return (
      <div className="mt-1 flex items-center gap-1 text-small text-ink-muted">
        {r.expectedDate ? `Về ${date(r.expectedDate)}` : 'Chưa hẹn ngày về'}
        <InfoTip label={`Ghi chú phiếu ${r.code}`}>Đây mới là số dự kiến, chưa cộng vào kho. Khi hàng về, bấm nút “Nhập kho” để ghi số hàng thật.</InfoTip>
      </div>
    );
  }
  const badge = d.status ? deliveryBadge(d.status, d.days) : null;
  const pending = r.status === 'pending';
  const moved = d.rescheduleCount > 0;
  const hasDetail = pending || moved || d.deliveredOn || d.dueDate;
  if (!pending && !badge && !d.shortDelivered) return null;
  return (
    <div className="mt-1 space-y-1 text-small text-ink-muted">
      {pending && <div className="leading-5">{r.expectedDate ? `Hẹn giao ${date(r.expectedDate)}` : 'Chưa hẹn ngày giao'}</div>}
      <div className="flex flex-wrap items-center gap-1">
        {badge && <Chip tone={badge.tone}>{badge.label}</Chip>}
        {d.shortDelivered && <Chip tone="amber">Giao thiếu</Chip>}
        {moved && <span className="leading-5">Dời hẹn {d.rescheduleCount} lần</span>}
        {hasDetail && (
          <InfoTip label={`Giao hàng phiếu ${r.code}`}>
            {d.dueDate && <span className="block">Hẹn giao ban đầu: {date(d.dueDate)}</span>}
            {moved && r.expectedDate && <span className="block">Hẹn mới: {date(r.expectedDate)} (dời {d.rescheduleCount} lần)</span>}
            {moved && d.rescheduleNote && <span className="block">Lý do dời gần nhất: {d.rescheduleNote}</span>}
            {d.deliveredOn && <span className="block">Hàng về: {date(d.deliveredOn)}</span>}
            {d.shortDelivered && <span className="block">Có món nhận ít hơn số đã đặt.</span>}
            {pending && <span className="block">Đây mới là số dự kiến, chưa cộng vào kho. Khi hàng về, bấm “Nhập kho” để ghi số hàng thật.</span>}
            {moved && <span className="block">Sớm / trễ luôn tính theo ngày hẹn ban đầu.</span>}
          </InfoTip>
        )}
      </div>
    </div>
  );
}
