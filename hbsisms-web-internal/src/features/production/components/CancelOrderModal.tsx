import { Link } from 'react-router-dom';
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

/** Mã đơn đặt trước (link sang đơn nếu có id) — dùng trong các gợi ý của lệnh gắn đơn. */
function SalesOrderRef({ order }: { order: ProductionOrder }) {
  const code = order.salesOrderCode ?? 'đặt trước';
  if (!order.salesOrderId) return <b>{code}</b>;
  return (
    <Link to={`/orders/${order.salesOrderId}`} className="font-medium text-primary hover:underline">
      {code}
    </Link>
  );
}

/** Gợi ý khi lệnh gắn đơn đã cọc mà thiếu NVL: tránh cảm giác lệnh bị kẹt. */
export function CancelBlockedShortageHint({ order }: { order: ProductionOrder }) {
  if (!order.cancelBlocked) return null;
  return (
    <span className="text-small text-amber-fg">
      Thiếu nguyên liệu: nhập thêm nguyên liệu, hoặc xử lý đơn bán <SalesOrderRef order={order} />.
    </span>
  );
}

/**
 * Nút Hủy lệnh. Khi đơn đặt cọc đang chờ hàng từ lệnh (cancelBlocked) thì hiện nút mờ
 * kèm lý do và link sang đơn, thay vì ẩn hẳn (xem thêm CancelBlockedHint).
 */
export function CancelOrderButton({ order, onClick }: { order: ProductionOrder; onClick: () => void }) {
  if (order.cancelBlocked) {
    return (
      <span className="inline-flex flex-wrap items-center gap-2">
        <Button variant="ghost" disabled title="Lệnh gắn với đơn đã cọc nên không hủy riêng được">
          Hủy lệnh
        </Button>
        <span className="text-small text-ink-muted">
          Lệnh gắn với đơn <SalesOrderRef order={order} /> đã cọc. Muốn dừng, hủy đơn bán.
        </span>
      </span>
    );
  }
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
