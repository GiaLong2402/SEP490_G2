import { useEffect, useState } from 'react';
import { useAction } from '@/shared/api/useAction';
import type { Delivery, ID } from '@/shared/domain/entities';
import { fulfillmentMeta, type FulfillmentMethod } from '@/shared/domain/enums';
import { num, todayISO } from '@/shared/lib/format';
import { Button, Field, Modal, StatusChip } from '@/shared/ui';
import { deliveriesApi } from '../api';

export interface DeliveryOrderContext {
  id: ID;
  code: string;
  fulfillmentMethod: FulfillmentMethod;
  shipAddressId: ID | null;
  inRadius: boolean;
  distanceKm: number | null;
  legCount: number;
  lines: { id: ID; label: string; qtyKhay: number }[];
  deliveries: Pick<Delivery, 'items' | 'state'>[];
}

/** Một đơn = một lần giao trọn; hình thức lấy từ đơn (không cho đổi). Lịch = hôm nay (không chọn ngày/giờ). */
export function DeliveryFormModal({ open, order, onClose }: { open: boolean; order: DeliveryOrderContext; onClose: () => void }) {
  const method = order.fulfillmentMethod;
  const remaining = (lineId: ID, qtyKhay: number) =>
    qtyKhay
    - order.deliveries
      .filter((d) => d.state !== 'failed')
      .flatMap((d) => d.items ?? [])
      .filter((i) => i.orderLineId === lineId)
      .reduce((sum, i) => sum + i.qtyKhay, 0);

  const [touched, setTouched] = useState(false);

  const activeLegs = order.deliveries.filter((d) => d.state !== 'failed').length;
  const alreadyScheduled = activeLegs > 0;
  const items = order.lines.map((l) => ({ orderLineId: l.id, qtyKhay: remaining(l.id, l.qtyKhay) }));
  const totalQty = items.reduce((sum, i) => sum + i.qtyKhay, 0);
  const qtyValid = !alreadyScheduled && totalQty > 0 && items.every((i) => Number.isInteger(i.qtyKhay) && i.qtyKhay >= 0);
  const legLabel = 'Trọn đơn';

  useEffect(() => {
    if (!open) return;
    setTouched(false);
  }, [open]);

  const create = useAction(
    () =>
      deliveriesApi.create({
        orderId: order.id,
        legLabel,
        scheduledDate: todayISO(),
        timeWindow: null,
        fulfillmentMethod: method,
        addressId: method === 'pickup' ? null : order.shipAddressId,
        inRadius: order.inRadius,
        distanceKm: order.distanceKm,
        items: items.filter((i) => i.qtyKhay > 0),
        note: null,
      }),
    { success: (d) => `Đã tạo giao hàng ${d.legLabel} cho đơn ${order.code}`, onDone: onClose },
  );

  return (
    <Modal
      open={open}
      title={`Tạo giao hàng · ${order.code}`}
      width="lg"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (qtyValid) create.mutate();
      }}
      footer={
        <>
          <Button onClick={onClose}>Hủy bỏ</Button>
          <Button type="submit" variant="primary" loading={create.isPending} disabled={alreadyScheduled}>
            Tạo giao hàng
          </Button>
        </>
      }
    >
      {alreadyScheduled ? (
        <p className="text-body text-ink-muted">Đơn đã có chuyến giao. Mỗi đơn chỉ giao một lần (trọn đơn).</p>
      ) : (
        <>
          <Field label="Cách giao">
            <p className="flex h-[34px] items-center"><StatusChip meta={fulfillmentMeta} value={method} /></p>
          </Field>
          <Field
            className="mt-4"
            label="Hàng giao"
            tip="Mỗi đơn giao một lần, đủ toàn bộ số khay đã đặt (trọn đơn)."
            error={touched && !qtyValid ? 'Không còn khay để giao hoặc đơn đã có chuyến giao.' : undefined}
          >
            <ul className="rounded-md border border-line bg-rowalt/40 px-3 py-2 space-y-1.5">
              {order.lines.map((line) => {
                const qty = remaining(line.id, line.qtyKhay);
                return (
                  <li key={line.id} className="flex items-baseline justify-between gap-3 text-body">
                    <span className="min-w-0 text-ink">{line.label}</span>
                    <span className="num shrink-0 tabular-nums text-ink-muted">{num(qty)} khay</span>
                  </li>
                );
              })}
              {order.lines.length > 1 && (
                <li className="flex items-center justify-between gap-3 border-t border-line pt-1.5 text-body">
                  <span className="font-medium text-ink-muted">Tổng</span>
                  <span className="num shrink-0 font-medium tabular-nums text-ink">{num(totalQty)} khay</span>
                </li>
              )}
            </ul>
          </Field>
        </>
      )}
    </Modal>
  );
}
