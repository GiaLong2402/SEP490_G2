import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { PaymentFormModal } from '@/features/payments';
import { returnsApi } from '@/features/returns/api';
import { useAction } from '@/shared/api/useAction';
import { shippingApi } from '@/shared/api/shipping';
import type { Delivery, DeliveryFailureReason, ID, ShipperType } from '@/shared/domain/entities';
import type { DeliveryState, FulfillmentMethod, OrderState, PaymentMethod, PaymentStatus } from '@/shared/domain/enums';
import { date, todayISO } from '@/shared/lib/format';
import { Button, ConfirmDialog, Field, Input, LinkButton, Modal, Select } from '@/shared/ui';
import { isCollectOnDelivery } from '@/features/orders/cod';
import { deliveriesApi } from '../api';
import { failureReasonLabels, shipperTypeLabels } from '../types';

const SHIPPING_ORDER_STATES: OrderState[] = ['to_ship', 'partial'];
const BEFORE_SHIP_STATES: OrderState[] = ['pending', 'confirmed', 'preparing'];
const ROW_BTN = '!h-7 !px-2.5 text-small';

type CodCollectContext = {
  paymentMethod: PaymentMethod;
  fulfillmentMethod: FulfillmentMethod;
  paymentStatus: PaymentStatus;
  outstanding: number;
  customerId: ID | null;
  customerName: string | null;
  orderId: ID;
  orderCode: string;
};

/** Nút chuyển trạng thái giao hàng, dùng ở cả danh sách giao hàng và chi tiết đơn. */
export function DeliveryStateActions({
  delivery,
  orderState,
  codCollect,
  receiveBackSuperseded = false,
}: {
  delivery: Pick<Delivery, 'id' | 'orderId' | 'state' | 'legLabel' | 'fulfillmentMethod' | 'scheduledDate' | 'shipperName' | 'shipperType'> & {
    orderCode?: string;
  };
  orderState?: OrderState | null;
  codCollect?: CodCollectContext | null;
  /** Đã có chuyến giao lại / không phải fail mới nhất → ẩn «Nhận về». */
  receiveBackSuperseded?: boolean;
}) {
  const [starting, setStarting] = useState(false);
  const [delivering, setDelivering] = useState(false);
  const [failing, setFailing] = useState(false);
  const [paymentOpen, setPaymentOpen] = useState(false);
  const [shipperType, setShipperType] = useState<ShipperType>('staff');
  const [shipperName, setShipperName] = useState('');
  const [actualCost, setActualCost] = useState('');
  const [failureReason, setFailureReason] = useState<DeliveryFailureReason>('customer_unavailable');
  const [failNote, setFailNote] = useState('');
  const [touched, setTouched] = useState(false);

  useEffect(() => {
    if (starting) {
      setShipperType(delivery.shipperType ?? 'staff');
      setShipperName(delivery.shipperName ?? '');
      setTouched(false);
    }
  }, [starting, delivery.shipperName, delivery.shipperType]);

  useEffect(() => {
    if (delivering) {
      setActualCost('');
      setTouched(false);
    }
  }, [delivering]);

  useEffect(() => {
    if (failing) {
      setFailureReason('customer_unavailable');
      setFailNote('');
      setTouched(false);
    }
  }, [failing]);

  const update = useAction(
    (body: {
      state?: DeliveryState;
      note?: string;
      shipperType?: ShipperType;
      shipperName?: string;
      actualCost?: number | null;
      failureReason?: DeliveryFailureReason;
    }) => deliveriesApi.update(delivery.id, body),
    {
      success: 'Đã cập nhật giao hàng',
      onDone: () => {
        setStarting(false);
        setDelivering(false);
        setFailing(false);
        setPaymentOpen(false);
      },
    },
  );

  const receiveHref = `/returns?orderId=${delivery.orderId}&deliveryId=${delivery.id}`;
  const failed = delivery.state === 'failed';
  const { data: returnable, isLoading: returnableLoading } = useQuery({
    queryKey: ['returnable-delivery', delivery.id],
    queryFn: () => returnsApi.returnableOrders(undefined, delivery.id),
    enabled: failed && !receiveBackSuperseded,
    staleTime: 15_000,
  });
  const canCreateReceiveBack = !receiveBackSuperseded && (returnable?.length ?? 0) > 0;

  const orderCodeHint = delivery.orderCode ?? codCollect?.orderCode;
  const { data: existingReceive, isLoading: pendingLoading } = useQuery({
    queryKey: ['existing-receive-delivery', delivery.id, orderCodeHint ?? ''],
    queryFn: async () => {
      // Ưu tiên pending (còn «Kiểm nhận về»); received / discarded / refunded → coi như đã xử lý, ẩn «Nhận về».
      const statuses = ['pending', 'received', 'discarded', 'refunded'] as const;
      for (const status of statuses) {
        const page = await returnsApi.list({
          page: 1,
          pageSize: 50,
          status,
          ...(orderCodeHint ? { q: orderCodeHint } : {}),
        });
        const hit = page.items.find((r) => r.deliveryId === delivery.id);
        if (hit) return hit;
      }
      return null;
    },
    enabled: failed && !receiveBackSuperseded && !returnableLoading && !canCreateReceiveBack,
    staleTime: 15_000,
  });

  const { data: staffOptions = [], isLoading: staffLoading } = useQuery({
    queryKey: ['shipping-staff-options'],
    queryFn: ({ signal }) => shippingApi.staffOptions(signal),
    enabled: starting && shipperType === 'staff',
    staleTime: 60_000,
  });

  const { data: carrierOptions = [], isLoading: carriersLoading } = useQuery({
    queryKey: ['shipping-carriers-active'],
    queryFn: ({ signal }) => shippingApi.carriers(true, signal),
    enabled: starting && shipperType === 'carrier',
    staleTime: 60_000,
  });

  // Đã giao: người giao đã nhập lúc «Bắt đầu giao» — không còn hành động trên dòng.
  if (delivery.state === 'delivered') return null;

  if (failed) {
    if (receiveBackSuperseded) {
      return <span className="whitespace-nowrap text-small text-ink-faint">Đã giao lại</span>;
    }
    const loading = returnableLoading || (!canCreateReceiveBack && pendingLoading);
    if (loading) {
      return <span className="whitespace-nowrap text-small text-ink-faint">…</span>;
    }
    if (canCreateReceiveBack) {
      return (
        <div className="flex justify-end gap-1.5">
          <LinkButton className={ROW_BTN} to={receiveHref} variant="primary" title="Tạo phiếu nhận hàng về">
            Nhận về
          </LinkButton>
        </div>
      );
    }
    if (existingReceive?.status === 'pending') {
      return (
        <div className="flex justify-end gap-1.5">
          <LinkButton
            className={ROW_BTN}
            to={receiveHref}
            variant="primary"
            title={`Kiểm / nhận hàng phiếu ${existingReceive.code}`}
          >
            Kiểm nhận về
          </LinkButton>
        </div>
      );
    }
    if (existingReceive) {
      return <span className="whitespace-nowrap text-small text-ink-faint">Đã nhận về</span>;
    }
    // Chuyến fail chưa có phiếu: luôn cho «Nhận về» (kể cả đợt Trọn đơn items rỗng —
    // BE fallback dòng đơn; form /returns sẽ load lại returnable).
    return (
      <div className="flex justify-end gap-1.5">
        <LinkButton className={ROW_BTN} to={receiveHref} variant="primary" title="Tạo phiếu nhận hàng về">
          Nhận về
        </LinkButton>
      </div>
    );
  }

  if (orderState != null && !SHIPPING_ORDER_STATES.includes(orderState)) {
    if (!BEFORE_SHIP_STATES.includes(orderState)) return null;
    return <span className="whitespace-nowrap text-small text-ink-faint">Chờ đơn sang Chờ giao</span>;
  }

  const pickup = delivery.fulfillmentMethod === 'pickup';
  const scheduled = delivery.scheduledDate?.slice(0, 10) ?? null;
  const beforeSchedule = !!scheduled && scheduled > todayISO();

  const needsCodPayment =
    !!codCollect
    && isCollectOnDelivery(codCollect.paymentMethod, codCollect.fulfillmentMethod)
    && codCollect.paymentStatus !== 'paid'
    && codCollect.outstanding > 0;

  const openDeliver = () => {
    if (needsCodPayment) {
      setPaymentOpen(true);
      return;
    }
    if (pickup) {
      update.mutate({ state: 'delivered' });
      return;
    }
    setDelivering(true);
  };

  const confirmStart = () => {
    setTouched(true);
    if (!shipperName.trim()) return;
    update.mutate({
      state: 'going',
      shipperType,
      shipperName: shipperName.trim(),
    });
  };

  const confirmDeliver = () => {
    const cost = actualCost.trim() === '' ? null : Number(actualCost.replace(/\D/g, ''));
    update.mutate({
      state: 'delivered',
      actualCost: cost != null && Number.isFinite(cost) ? cost : null,
    });
  };

  const confirmFail = () => {
    setTouched(true);
    if (failureReason === 'other' && !failNote.trim()) return;
    update.mutate({
      state: 'failed',
      failureReason,
      note: failNote.trim() || undefined,
    });
  };

  return (
    <div className="flex justify-end gap-1.5">
      {delivery.state === 'ready' && !pickup && (
        <Button
          className={ROW_BTN}
          loading={update.isPending}
          disabled={beforeSchedule}
          title={beforeSchedule ? `Chưa đến ngày giao (${date(scheduled)})` : undefined}
          onClick={() => setStarting(true)}
        >
          Bắt đầu giao
        </Button>
      )}
      {delivery.state === 'ready' && !pickup && beforeSchedule && (
        <span className="self-center whitespace-nowrap text-small text-ink-faint">Chờ lịch {date(scheduled)}</span>
      )}
      {(delivery.state === 'going' || (pickup && delivery.state === 'ready')) && (
        <>
          <Button variant="ghost" className={ROW_BTN} onClick={() => setFailing(true)}>
            {pickup ? 'Không đến' : 'Thất bại'}
          </Button>
          <Button variant="primary" className={ROW_BTN} loading={update.isPending} onClick={openDeliver}>
            {pickup ? 'Đã nhận' : 'Đã giao'}
          </Button>
        </>
      )}

      <Modal
        open={starting}
        title={`Bắt đầu giao: ${delivery.legLabel ?? ''}`}
        onClose={() => setStarting(false)}
        onSubmit={confirmStart}
        footer={
          <>
            <Button onClick={() => setStarting(false)}>Hủy bỏ</Button>
            <Button type="submit" variant="primary" loading={update.isPending}>
              Bắt đầu giao
            </Button>
          </>
        }
      >
        <div className="space-y-3">
          <Field label="Loại người giao" required>
            <div
              className="grid grid-cols-2 overflow-hidden rounded-lg border border-line bg-card"
              role="radiogroup"
              aria-label="Loại người giao"
            >
              {([
                ['staff', shipperTypeLabels.staff],
                ['carrier', shipperTypeLabels.carrier],
              ] as const).map(([value, label], idx) => {
                const active = shipperType === value;
                return (
                  <button
                    key={value}
                    type="button"
                    role="radio"
                    aria-checked={active}
                    className={[
                      'px-3 py-2.5 text-small font-semibold transition-colors',
                      idx === 0 ? 'border-r border-line' : '',
                      active
                        ? 'bg-primary text-card'
                        : 'bg-card text-ink-muted hover:bg-rowalt hover:text-ink',
                    ].join(' ')}
                    onClick={() => {
                      if (value === shipperType) return;
                      setShipperType(value);
                      setShipperName('');
                    }}
                  >
                    {label}
                  </button>
                );
              })}
            </div>
          </Field>
          {shipperType === 'staff' ? (
            <Field
              label="Tên nhân viên"
              required
              error={touched && !shipperName.trim() ? 'Vui lòng chọn nhân viên' : undefined}
            >
              {staffLoading ? (
                <p className="text-small text-ink-muted">Đang tải danh sách nhân viên…</p>
              ) : staffOptions.length === 0 ? (
                <p className="text-small text-ink-muted">Chưa có nhân viên đang hoạt động.</p>
              ) : (
                <div className="flex flex-wrap gap-2" role="listbox" aria-label="Chọn nhân viên">
                  {staffOptions.map((u) => {
                    const label = u.employeeCode ? `${u.fullName} (${u.employeeCode})` : u.fullName;
                    const active = shipperName === u.fullName;
                    return (
                      <button
                        key={u.id}
                        type="button"
                        role="option"
                        aria-selected={active}
                        className={[
                          'rounded-full border px-3 py-1.5 text-small font-medium transition-colors',
                          active
                            ? 'border-primary bg-primary text-card'
                            : 'border-line bg-card text-ink-muted hover:border-primary/40 hover:text-ink',
                        ].join(' ')}
                        onClick={() => setShipperName(u.fullName)}
                      >
                        {label}
                      </button>
                    );
                  })}
                  {shipperName && !staffOptions.some((u) => u.fullName === shipperName) && (
                    <button
                      type="button"
                      role="option"
                      aria-selected
                      className="rounded-full border border-primary bg-primary px-3 py-1.5 text-small font-medium text-card"
                    >
                      {shipperName}
                    </button>
                  )}
                </div>
              )}
            </Field>
          ) : (
            <Field
              label="Nhà xe"
              required
              error={touched && !shipperName.trim() ? 'Vui lòng chọn nhà xe' : undefined}
            >
              {carriersLoading ? (
                <p className="text-small text-ink-muted">Đang tải danh bạ nhà xe…</p>
              ) : carrierOptions.length === 0 ? (
                <p className="text-small text-ink-muted">
                  Chưa có nhà xe — thêm ở Cài đặt giao hàng.
                </p>
              ) : (
                <div className="flex flex-wrap gap-2" role="listbox" aria-label="Chọn nhà xe">
                  {carrierOptions.map((c) => {
                    const active = shipperName === c.displayName;
                    return (
                      <button
                        key={c.id}
                        type="button"
                        role="option"
                        aria-selected={active}
                        className={[
                          'rounded-full border px-3 py-1.5 text-small font-medium transition-colors',
                          active
                            ? 'border-primary bg-primary text-card'
                            : 'border-line bg-card text-ink-muted hover:border-primary/40 hover:text-ink',
                        ].join(' ')}
                        onClick={() => setShipperName(c.displayName)}
                      >
                        {c.displayName}
                      </button>
                    );
                  })}
                  {shipperName && !carrierOptions.some((c) => c.displayName === shipperName) && (
                    <button
                      type="button"
                      role="option"
                      aria-selected
                      className="rounded-full border border-primary bg-primary px-3 py-1.5 text-small font-medium text-card"
                    >
                      {shipperName}
                    </button>
                  )}
                </div>
              )}
            </Field>
          )}
        </div>
      </Modal>

      <Modal
        open={delivering}
        title={`Đã giao: ${delivery.legLabel ?? ''}`}
        onClose={() => setDelivering(false)}
        onSubmit={confirmDeliver}
        footer={
          <>
            <Button onClick={() => setDelivering(false)}>Hủy bỏ</Button>
            <Button type="submit" variant="primary" loading={update.isPending}>
              Xác nhận đã giao
            </Button>
          </>
        }
      >
        <Field label="Chi phí giao thực tế (₫)">
          <Input
            inputMode="numeric"
            value={actualCost}
            onChange={(e) => setActualCost(e.target.value.replace(/[^\d]/g, ''))}
            placeholder="Không bắt buộc — tiền xăng / trả đơn vị vận chuyển"
          />
        </Field>
      </Modal>

      <Modal
        open={failing && !pickup}
        title={`Giao thất bại: ${delivery.legLabel ?? ''}`}
        onClose={() => setFailing(false)}
        onSubmit={confirmFail}
        footer={
          <>
            <Button onClick={() => setFailing(false)}>Hủy bỏ</Button>
            <Button type="submit" variant="danger" loading={update.isPending}>
              Xác nhận thất bại
            </Button>
          </>
        }
      >
        <div className="space-y-3">
          <Field label="Lý do thất bại" required>
            <Select
              value={failureReason}
              onChange={(e) => setFailureReason(e.target.value as DeliveryFailureReason)}
            >
              {Object.entries(failureReasonLabels).map(([k, label]) => (
                <option key={k} value={k}>{label}</option>
              ))}
            </Select>
          </Field>
          <p className="text-small text-ink-muted">
            {failureReason === 'shop_fault' && 'Lỗi cửa hàng → giao lại miễn phí.'}
            {failureReason === 'customer_unavailable' && 'Lỗi khách → thu thêm phí giao lại.'}
            {failureReason === 'wrong_address' && 'Lỗi khách → thu phí theo địa chỉ mới.'}
            {failureReason === 'customer_refused' && 'Nhập hàng về kho / xử lý trả hàng.'}
            {failureReason === 'other' && 'Ghi chú bắt buộc. Miễn phí giao lại cần nêu rõ trong ghi chú.'}
          </p>
          <Field
            label="Ghi chú"
            required={failureReason === 'other'}
            error={touched && failureReason === 'other' && !failNote.trim() ? 'Vui lòng nhập ghi chú' : undefined}
          >
            <Input value={failNote} onChange={(e) => setFailNote(e.target.value)} placeholder="Chi tiết (tuỳ chọn)" />
          </Field>
        </div>
      </Modal>

      <ConfirmDialog
        open={failing && pickup}
        danger
        title={`Khách không đến lấy: ${delivery.legLabel}`}
        withNote
        noteRequired
        noteLabel="Lý do"
        confirmLabel="Xác nhận thất bại"
        loading={update.isPending}
        onConfirm={(note) => update.mutate({ state: 'failed', note, failureReason: 'customer_unavailable' })}
        onClose={() => setFailing(false)}
      />

      {codCollect && (
        <PaymentFormModal
          open={paymentOpen}
          onClose={() => setPaymentOpen(false)}
          customerId={codCollect.customerId}
          customerName={codCollect.customerName}
          order={{ id: codCollect.orderId, code: codCollect.orderCode, outstanding: codCollect.outstanding }}
          fulfillmentMethod={codCollect.fulfillmentMethod}
          defaultMethod={
            codCollect.fulfillmentMethod === 'pickup'
              ? 'cash'
              : 'bank_transfer'
          }
          onSuccess={() => update.mutate({ state: 'delivered' })}
        />
      )}
    </div>
  );
}
