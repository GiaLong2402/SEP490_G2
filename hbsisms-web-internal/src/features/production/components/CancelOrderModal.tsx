import { Button, InfoTip } from '@/shared/ui';
import { CANCEL_REASONS } from '../cancelReasons';
import type { ProductionOrder } from '../types';
import { ReasonModal } from './ReasonModal';

/** Ghi chú cạnh "Đơn đặt trước" ở Tổng quan lệnh: vì sao lệnh không có nút Hủy. */
export function CancelBlockedHint({ order }: { order: ProductionOrder }) {
  if (!order.cancelBlocked) return null;
  return (
    <InfoTip label="Vì sao không hủy được lệnh">
      <p>Khách đã đặt cọc và đang chờ hàng từ lệnh này nên không hủy lệnh được.</p>
      <p>Nếu khách không lấy nữa, hủy đơn {order.salesOrderCode} thì lệnh tự hủy theo.</p>
    </InfoTip>
  );
}

/** Nút Hủy lệnh; ẩn khi đơn đặt cọc đang chờ hàng từ lệnh (xem CancelBlockedHint). */
export function CancelOrderButton({ order, onClick }: { order: ProductionOrder; onClick: () => void }) {
  if (order.cancelBlocked) return null;
  return (
    <Button variant="ghost" className="!text-red-fg" onClick={onClick}>
      Hủy lệnh
    </Button>
  );
}

/** Hủy lệnh sản xuất: kho hay Chủ hủy đều phải chọn lý do và ghi chú. */
export function CancelOrderModal({
  order,
  open,
  message,
  loading,
  onConfirm,
  onClose,
}: {
  order: ProductionOrder;
  open: boolean;
  message: string;
  loading: boolean;
  onConfirm: (reason: string) => void;
  onClose: () => void;
}) {
  return (
    <ReasonModal
      open={open}
      title={`Hủy lệnh ${order.code}`}
      message={message}
      reasonLabel="Lý do hủy"
      reasons={CANCEL_REASONS}
      stacked
      noteMissing="Vui lòng ghi chú thêm về lý do hủy"
      confirmLabel="Hủy lệnh"
      closeLabel="Không hủy"
      loading={loading}
      onConfirm={onConfirm}
      onClose={onClose}
    />
  );
}
