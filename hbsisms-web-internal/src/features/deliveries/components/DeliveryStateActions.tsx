import { useEffect, useRef, useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Bike, Bus } from 'lucide-react';
import { PaymentFormModal } from '@/features/payments';
import { returnsApi } from '@/features/returns/api';
import { api } from '@/shared/api/client';
import { useAction } from '@/shared/api/useAction';
import { shippingApi } from '@/shared/api/shipping';
import type { Delivery, DeliveryFailureReason, ID, ShipperType } from '@/shared/domain/entities';
import type { DeliveryState, FulfillmentMethod, OrderState, PaymentMethod, PaymentStatus } from '@/shared/domain/enums';
import { date, num, todayISO } from '@/shared/lib/format';
import { uploadImageToCloudinary } from '@/shared/media/cloudinaryUpload';
import { Button, ConfirmDialog, Field, Input, LinkButton, Modal, Select } from '@/shared/ui';
import { useToast } from '@/shared/ui/Toast';
import { isCollectOnDelivery } from '@/features/orders/cod';
import { deliveriesApi } from '../api';
import {
  DEFAULT_BUS_HANDOFF_KM,
  failureReasonLabels,
  shipperTypeFor,
  shipperTypeLabels,
  type DeliveryUpdate,
} from '../types';

const SHIPPING_ORDER_STATES: OrderState[] = ['to_ship', 'partial'];
const BEFORE_SHIP_STATES: OrderState[] = ['pending', 'confirmed', 'preparing'];
const ROW_BTN = '!h-7 !px-2.5 text-small';
const MAX_PROOF_IMAGES = 5;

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

type NewDriverForm = { name: string; phone: string; licensePlate: string };

const EMPTY_DRIVER: NewDriverForm = { name: '', phone: '', licensePlate: '' };

function isDriverPhone(raw: string) {
  return /^(0|\+84)[3-9]\d{8}$/.test(raw.replace(/[\s.()-]/g, ''));
}

/** 133.16 → «133 km», 7.24 → «7,2 km». */
function kmText(km: number) {
  return `${num(km >= 100 ? Math.round(km) : Math.round(km * 10) / 10)} km`;
}

/** Danh sách chọn một: mỗi dòng là một radio thật nên dùng được phím mũi tên. */
function ChoiceList({
  label,
  action,
  error,
  children,
}: {
  label: string;
  action?: ReactNode;
  error?: string;
  children: ReactNode;
}) {
  return (
    <fieldset className="min-w-0">
      <legend className="sr-only">{label}</legend>
      <div className="mb-1.5 flex items-center justify-between gap-3">
        <span aria-hidden className="text-body font-semibold leading-5 text-ink">{label}</span>
        {action}
      </div>
      {children}
      {error && <p role="alert" className="mt-1.5 text-small leading-5 text-red-fg">{error}</p>}
    </fieldset>
  );
}

const CHOICE_BOX = 'max-h-64 divide-y divide-line overflow-y-auto rounded-md border border-line';

function ChoiceRow({
  name,
  checked,
  invalid,
  onSelect,
  title,
  aside,
  detail,
}: {
  name: string;
  checked: boolean;
  invalid?: boolean;
  onSelect: () => void;
  title: string;
  aside?: ReactNode;
  detail?: string;
}) {
  return (
    <label className={`flex cursor-pointer items-start gap-3 px-3 py-2.5 transition-colors ${checked ? 'bg-rowalt' : 'hover:bg-canvas'}`}>
      <input
        type="radio"
        name={name}
        checked={checked}
        aria-invalid={invalid || undefined}
        onChange={onSelect}
        className="mt-0.5 h-4 w-4 shrink-0 accent-primary"
      />
      <span className="min-w-0 flex-1">
        <span className="flex items-baseline justify-between gap-3 text-body leading-5">
          <span className={`min-w-0 text-ink ${checked ? 'font-semibold' : 'font-medium'}`}>{title}</span>
          {aside && <span className="shrink-0 tabular-nums text-ink-muted">{aside}</span>}
        </span>
        {detail && <span className="mt-0.5 block text-small leading-[18px] text-ink-muted">{detail}</span>}
      </span>
    </label>
  );
}

function ListMessage({ children }: { children: ReactNode }) {
  return <p className="rounded-md border border-line px-3 py-2.5 text-body leading-5 text-ink-muted">{children}</p>;
}

function LoadFailed({ onRetry }: { onRetry: () => void }) {
  return (
    <ListMessage>
      Không tải được danh sách.{' '}
      <button type="button" className={TEXT_BTN} onClick={onRetry}>Thử lại</button>
    </ListMessage>
  );
}

const TEXT_BTN = 'shrink-0 text-small font-medium leading-5 text-primary hover:underline';

type StartableDelivery = Pick<Delivery, 'id' | 'shipperName' | 'shipperType' | 'distanceKm'> & { orderCode?: string };

/** Chọn người giao rồi chuyển chuyến sang Đang giao. Loại người giao do số km quyết định. */
function StartDeliveryModal({ open, delivery, onClose }: { open: boolean; delivery: StartableDelivery; onClose: () => void }) {
  const [pickedType, setPickedType] = useState<ShipperType>('staff');
  const [staffId, setStaffId] = useState<number | null>(null);
  const [stopId, setStopId] = useState<number | null>(null);
  const [driverId, setDriverId] = useState<number | null>(null);
  const [addingDriver, setAddingDriver] = useState(false);
  const [newDriver, setNewDriver] = useState<NewDriverForm>(EMPTY_DRIVER);
  const [touched, setTouched] = useState(false);

  useEffect(() => {
    if (!open) return;
    setPickedType(delivery.shipperType ?? 'staff');
    setStaffId(null);
    setStopId(null);
    setDriverId(null);
    setAddingDriver(false);
    setNewDriver(EMPTY_DRIVER);
    setTouched(false);
  }, [open, delivery.shipperType]);

  const policyQ = useQuery({
    queryKey: ['storefront-policy-settings'],
    queryFn: () => api.get<{ busHandoffKm?: number }>('/storefront/policy-settings'),
    staleTime: 60_000,
    enabled: open,
  });
  const fixedType = shipperTypeFor(delivery.distanceKm, policyQ.data?.busHandoffKm ?? DEFAULT_BUS_HANDOFF_KM);
  const type = fixedType ?? pickedType;
  // Chờ biết ngưỡng km rồi mới hiện danh sách, tránh nháy từ nhân viên sang nhà xe.
  const ready = open && !policyQ.isLoading;

  const staffQ = useQuery({
    queryKey: ['shipping-staff-options'],
    queryFn: ({ signal }) => shippingApi.staffOptions(signal),
    enabled: ready && type === 'staff',
    staleTime: 60_000,
  });
  const carriersQ = useQuery({
    queryKey: ['shipping-carrier-suggest', delivery.id],
    queryFn: ({ signal }) => shippingApi.suggestForDelivery(delivery.id, signal),
    enabled: ready && type === 'carrier',
    staleTime: 30_000,
  });
  const staff = staffQ.data?.find((u) => (staffId != null ? u.id === staffId : u.fullName === delivery.shipperName));
  const carrier = carriersQ.data?.find((s) => s.stopId === stopId);
  const carrierId = carrier?.carrierId ?? null;
  const driversQ = useQuery({
    queryKey: ['shipping-carrier-drivers', carrierId],
    queryFn: ({ signal }) => shippingApi.listDrivers(carrierId!, signal),
    enabled: ready && type === 'carrier' && carrierId != null,
  });
  const noDrivers = driversQ.data?.length === 0;
  const driverForm = addingDriver || noDrivers;

  const start = useAction((body: DeliveryUpdate) => deliveriesApi.update(delivery.id, { ...body, state: 'going' }), {
    success: 'Đã bắt đầu giao',
    onDone: onClose,
  });
  const startCarrier = (carrierDriverId: number) =>
    start.mutate({ shipperType: 'carrier', shipperName: carrier!.displayName, carrierStopId: carrier!.stopId, carrierDriverId });

  // Tài xế mới: lưu vào danh bạ nhà xe trước rồi mới bắt đầu giao.
  const startWithNewDriver = useAction(
    (form: NewDriverForm) =>
      shippingApi.createDriver(carrierId!, {
        name: form.name.trim(),
        phone: form.phone.trim(),
        licensePlate: form.licensePlate.trim() || null,
      }),
    {
      onDone: (driver) => {
        setAddingDriver(false);
        setNewDriver(EMPTY_DRIVER);
        setDriverId(driver.id);
        startCarrier(driver.id);
      },
    },
  );
  const pending = start.isPending || startWithNewDriver.isPending;

  const submit = () => {
    if (!ready || pending) return;
    setTouched(true);
    if (type === 'staff') {
      if (staff) start.mutate({ shipperType: 'staff', shipperName: staff.fullName });
      return;
    }
    if (!carrier) return;
    if (driverForm) {
      if (newDriver.name.trim() && isDriverPhone(newDriver.phone)) startWithNewDriver.mutate(newDriver);
    } else if (driverId != null) {
      startCarrier(driverId);
    }
  };

  const selectCarrier = (next: { carrierId: number; stopId: number }) => {
    setStopId(next.stopId);
    if (next.carrierId === carrierId) return;
    setDriverId(null);
    setAddingDriver(false);
    setNewDriver(EMPTY_DRIVER);
    setTouched(false);
  };

  return (
    <Modal
      open={open}
      title={delivery.orderCode ? `Bắt đầu giao ${delivery.orderCode}` : 'Bắt đầu giao'}
      onClose={onClose}
      onSubmit={submit}
      footer={
        <>
          <Button onClick={onClose}>Hủy</Button>
          <Button type="submit" variant="primary" disabled={!ready} loading={pending}>
            Bắt đầu giao
          </Button>
        </>
      }
    >
      {!ready ? (
        <p className="text-body text-ink-muted">Đang tải…</p>
      ) : (
        <div className="space-y-5 text-left">
          {fixedType ? (
            <div className="flex items-center justify-between gap-3 border-b border-line pb-3 text-[14px] leading-5">
              <span className="flex items-center gap-2 font-semibold text-ink">
                {type === 'carrier' ? <Bus size={17} aria-hidden /> : <Bike size={17} aria-hidden />}
                {type === 'carrier' ? 'Gửi nhà xe' : 'Nhân viên cửa hàng giao'}
              </span>
              <span className="tabular-nums text-ink-muted">{kmText(Number(delivery.distanceKm))}</span>
            </div>
          ) : (
            <ChoiceList label="Cách giao">
              <div className={CHOICE_BOX}>
                {(['staff', 'carrier'] as const).map((value) => (
                  <ChoiceRow
                    key={value}
                    name={`shipper-type-${delivery.id}`}
                    checked={type === value}
                    title={shipperTypeLabels[value]}
                    onSelect={() => {
                      setPickedType(value);
                      setTouched(false);
                    }}
                  />
                ))}
              </div>
            </ChoiceList>
          )}

          {type === 'staff' && (
            <ChoiceList label="Người giao" error={touched && !staff ? 'Vui lòng chọn người giao' : undefined}>
              {staffQ.isLoading ? (
                <ListMessage>Đang tải…</ListMessage>
              ) : staffQ.isError ? (
                <LoadFailed onRetry={() => void staffQ.refetch()} />
              ) : !staffQ.data?.length ? (
                <ListMessage>Chưa có nhân viên đang làm việc</ListMessage>
              ) : (
                <div className={CHOICE_BOX}>
                  {staffQ.data.map((u) => (
                    <ChoiceRow
                      key={u.id}
                      name={`staff-${delivery.id}`}
                      checked={staff?.id === u.id}
                      invalid={touched && !staff}
                      title={u.fullName}
                      aside={u.employeeCode}
                      onSelect={() => setStaffId(u.id)}
                    />
                  ))}
                </div>
              )}
            </ChoiceList>
          )}

          {type === 'carrier' && (
            <ChoiceList label="Nhà xe" error={touched && !carrier ? 'Vui lòng chọn nhà xe' : undefined}>
              {carriersQ.isLoading ? (
                <ListMessage>Đang tải…</ListMessage>
              ) : carriersQ.isError ? (
                <LoadFailed onRetry={() => void carriersQ.refetch()} />
              ) : !carriersQ.data?.length ? (
                <ListMessage>Chưa có nhà xe phù hợp. Kiểm tra vị trí địa chỉ khách và điểm dừng của nhà xe.</ListMessage>
              ) : (
                <div className={CHOICE_BOX}>
                  {carriersQ.data.map((s) => (
                    <ChoiceRow
                      key={s.stopId}
                      name={`carrier-${delivery.id}`}
                      checked={stopId === s.stopId}
                      invalid={touched && !carrier}
                      title={s.displayName}
                      aside={`Cách khách ${kmText(Number(s.distanceKm))}`}
                      detail={s.stopAddress.startsWith(s.stopName) ? s.stopAddress : `${s.stopName}, ${s.stopAddress}`}
                      onSelect={() => selectCarrier(s)}
                    />
                  ))}
                </div>
              )}
            </ChoiceList>
          )}

          {type === 'carrier' && carrier && (
            <ChoiceList
              label={driverForm ? 'Tài xế mới' : 'Tài xế'}
              error={touched && !driverForm && driverId == null && driversQ.data ? 'Vui lòng chọn tài xế' : undefined}
              action={
                noDrivers || !driversQ.data ? undefined : (
                  <button
                    type="button"
                    className={TEXT_BTN}
                    onClick={() => {
                      setAddingDriver(!addingDriver);
                      setDriverId(null);
                      setTouched(false);
                    }}
                  >
                    {addingDriver ? 'Chọn tài xế có sẵn' : 'Thêm tài xế'}
                  </button>
                )
              }
            >
              {driversQ.isLoading ? (
                <ListMessage>Đang tải…</ListMessage>
              ) : driversQ.isError ? (
                <LoadFailed onRetry={() => void driversQ.refetch()} />
              ) : driverForm ? (
                <div className="grid gap-x-4 gap-y-3 sm:grid-cols-2">
                  <Field
                    label="Họ tên"
                    required
                    className="sm:col-span-2"
                    error={touched && !newDriver.name.trim() ? 'Vui lòng nhập tên tài xế' : undefined}
                  >
                    <Input value={newDriver.name} maxLength={120} onChange={(e) => setNewDriver({ ...newDriver, name: e.target.value })} />
                  </Field>
                  <Field
                    label="Số điện thoại"
                    required
                    error={touched && !isDriverPhone(newDriver.phone) ? 'Nhập số di động 10 số' : undefined}
                  >
                    <Input type="tel" value={newDriver.phone} maxLength={20} onChange={(e) => setNewDriver({ ...newDriver, phone: e.target.value })} />
                  </Field>
                  <Field label="Biển số xe">
                    <Input value={newDriver.licensePlate} maxLength={20} onChange={(e) => setNewDriver({ ...newDriver, licensePlate: e.target.value })} />
                  </Field>
                </div>
              ) : (
                <div className={CHOICE_BOX}>
                  {driversQ.data?.map((d) => (
                    <ChoiceRow
                      key={d.id}
                      name={`driver-${delivery.id}`}
                      checked={driverId === d.id}
                      invalid={touched && driverId == null}
                      title={d.name}
                      aside={d.phone}
                      detail={d.licensePlate ?? undefined}
                      onSelect={() => setDriverId(d.id)}
                    />
                  ))}
                </div>
              )}
            </ChoiceList>
          )}
        </div>
      )}
    </Modal>
  );
}

/** Nút chuyển trạng thái giao hàng, dùng ở cả danh sách giao hàng và chi tiết đơn. */
export function DeliveryStateActions({
  delivery,
  orderState,
  orderPaymentStatus,
  codCollect,
  receiveBackSuperseded = false,
}: {
  delivery: Pick<
    Delivery,
    | 'id'
    | 'orderId'
    | 'state'
    | 'legLabel'
    | 'fulfillmentMethod'
    | 'scheduledDate'
    | 'shipperName'
    | 'shipperType'
    | 'proofImageUrls'
    | 'distanceKm'
    | 'startedAt'
  > & {
    orderCode?: string;
  };
  orderState?: OrderState | null;
  /** Dùng khi đơn hủy / chờ hoàn — đổi «Nhận về» thành «Hoàn tiền». */
  orderPaymentStatus?: PaymentStatus | null;
  codCollect?: CodCollectContext | null;
  /** Đã có chuyến giao lại / không phải fail mới nhất → ẩn «Nhận về». */
  receiveBackSuperseded?: boolean;
}) {
  const toast = useToast();
  const proofInputRef = useRef<HTMLInputElement>(null);
  const [starting, setStarting] = useState(false);
  const [failing, setFailing] = useState(false);
  const [delivering, setDelivering] = useState(false);
  const [viewingProof, setViewingProof] = useState(false);
  const [paymentOpen, setPaymentOpen] = useState(false);
  const [failureReason, setFailureReason] = useState<DeliveryFailureReason>('customer_unavailable');
  const [failNote, setFailNote] = useState('');
  const [touched, setTouched] = useState(false);
  const [proofUrls, setProofUrls] = useState<string[]>([]);
  const [uploadingProof, setUploadingProof] = useState(false);

  useEffect(() => {
    if (failing) {
      setFailureReason('customer_unavailable');
      setFailNote('');
      setTouched(false);
    }
  }, [failing]);

  useEffect(() => {
    if (delivering) {
      setProofUrls([]);
      setTouched(false);
      setUploadingProof(false);
      if (proofInputRef.current) proofInputRef.current.value = '';
    }
  }, [delivering]);

  const update = useAction(
    (body: {
      state?: DeliveryState;
      note?: string;
      failureReason?: DeliveryFailureReason;
      proofImageUrls?: string[];
    }) => deliveriesApi.update(delivery.id, body),
    {
      success: 'Đã cập nhật giao hàng',
      onDone: () => {
        setFailing(false);
        setDelivering(false);
        setPaymentOpen(false);
      },
    },
  );

  const receiveHref = `/returns?orderId=${delivery.orderId}&deliveryId=${delivery.id}`;
  const failed = delivery.state === 'failed';
  /** Hủy trước khi đi giao (PayOS/cọc chờ hoàn) → hoàn tiền ở Tài chính, không nhận về. */
  const cancelBeforeShip =
    failed
    && !delivery.startedAt
    && (orderState === 'cancelled'
      || orderPaymentStatus === 'refund_pending'
      || orderPaymentStatus === 'refunded');
  const refundPaymentsHref = delivery.orderCode
    ? `/payments?q=${encodeURIComponent(delivery.orderCode)}`
    : '/payments';
  const { data: returnable, isLoading: returnableLoading } = useQuery({
    queryKey: ['returnable-delivery', delivery.id],
    queryFn: () => returnsApi.returnableOrders(undefined, delivery.id),
    enabled: failed && !receiveBackSuperseded && !cancelBeforeShip,
    staleTime: 15_000,
  });
  const canCreateReceiveBack = !receiveBackSuperseded && !cancelBeforeShip && (returnable?.length ?? 0) > 0;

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
    enabled: failed && !receiveBackSuperseded && !cancelBeforeShip && !returnableLoading && !canCreateReceiveBack,
    staleTime: 15_000,
  });

  const pickup = delivery.fulfillmentMethod === 'pickup';
  const proofRequired = !pickup && proofUrls.length === 0;
  const savedProofs = delivery.proofImageUrls?.filter(Boolean) ?? [];

  // Đã giao: xem lại ảnh bằng chứng (nếu có).
  if (delivery.state === 'delivered') {
    return (
      <>
        <div className="flex justify-end gap-1.5">
          <Button
            className={ROW_BTN}
            variant={savedProofs.length ? 'secondary' : 'ghost'}
            onClick={() => setViewingProof(true)}
            title={savedProofs.length ? 'Xem ảnh bằng chứng giao hàng' : 'Chưa có ảnh bằng chứng'}
          >
            {savedProofs.length ? `Bằng chứng (${savedProofs.length})` : 'Bằng chứng'}
          </Button>
        </div>
        <Modal
          open={viewingProof}
          title={`Bằng chứng giao hàng — ${delivery.legLabel ?? delivery.orderCode ?? ''}`}
          onClose={() => setViewingProof(false)}
          footer={<Button onClick={() => setViewingProof(false)}>Đóng</Button>}
        >
          {savedProofs.length === 0 ? (
            <p className="text-small text-ink-muted">Chuyến này chưa có ảnh bằng chứng đính kèm.</p>
          ) : (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              {savedProofs.map((url) => (
                <a
                  key={url}
                  href={url}
                  target="_blank"
                  rel="noreferrer"
                  className="block overflow-hidden rounded-md border border-line"
                >
                  <img src={url} alt="Bằng chứng giao hàng" className="max-h-72 w-full object-contain bg-surface-2" />
                </a>
              ))}
            </div>
          )}
        </Modal>
      </>
    );
  }

  if (failed) {
    if (receiveBackSuperseded) {
      return <span className="whitespace-nowrap text-small text-ink-faint">Đã giao lại</span>;
    }
    if (cancelBeforeShip) {
      if (orderPaymentStatus === 'refunded') {
        return <span className="whitespace-nowrap text-small text-ink-faint">Đã hoàn tiền</span>;
      }
      const needsRefund =
        orderPaymentStatus == null
        || orderPaymentStatus === 'refund_pending'
        || orderPaymentStatus === 'paid'
        || orderPaymentStatus === 'partial'
        || orderPaymentStatus === 'deposited';
      if (needsRefund) {
        return (
          <div className="flex justify-end gap-1.5">
            <LinkButton
              className={ROW_BTN}
              to={refundPaymentsHref}
              variant="primary"
              title="Hoàn tiền tại Tài chính → Thanh toán"
            >
              Hoàn tiền
            </LinkButton>
          </div>
        );
      }
      return <span className="whitespace-nowrap text-small text-ink-faint">Đơn đã hủy</span>;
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
    setDelivering(true);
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

  const confirmDeliver = () => {
    setTouched(true);
    if (proofRequired || uploadingProof) return;
    update.mutate({ state: 'delivered', proofImageUrls: proofUrls.length ? proofUrls : undefined });
  };

  async function handleProofFiles(files: FileList | null) {
    if (!files?.length) return;
    const remaining = MAX_PROOF_IMAGES - proofUrls.length;
    if (remaining <= 0) {
      toast.error(`Tối đa ${MAX_PROOF_IMAGES} ảnh bằng chứng`);
      return;
    }
    const batch = Array.from(files).slice(0, remaining);
    setUploadingProof(true);
    try {
      const uploaded: string[] = [];
      for (const file of batch) {
        const result = await uploadImageToCloudinary(file, { folder: 'delivery-proofs' });
        uploaded.push(result.secureUrl);
      }
      setProofUrls((prev) => [...prev, ...uploaded].slice(0, MAX_PROOF_IMAGES));
    } catch (err) {
      toast.error(err);
    } finally {
      setUploadingProof(false);
      if (proofInputRef.current) proofInputRef.current.value = '';
    }
  }

  const proofMissing = touched && proofRequired;

  return (
    <div className="flex justify-end gap-1.5">
      {delivery.state === 'ready' && !pickup && (
        <Button
          className={ROW_BTN}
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

      <StartDeliveryModal open={starting} delivery={delivery} onClose={() => setStarting(false)} />

      <Modal
        open={delivering}
        title={pickup ? `Khách đã nhận: ${delivery.legLabel ?? ''}` : `Đã giao: ${delivery.legLabel ?? ''}`}
        onClose={() => setDelivering(false)}
        onSubmit={confirmDeliver}
        footer={
          <>
            <Button onClick={() => setDelivering(false)}>Hủy bỏ</Button>
            <Button
              type="submit"
              variant="primary"
              loading={update.isPending}
              disabled={uploadingProof || proofRequired}
            >
              {pickup ? 'Xác nhận đã nhận' : 'Xác nhận đã giao'}
            </Button>
          </>
        }
      >
        <div className="space-y-3">
          <p className="text-small text-ink-muted">
            {pickup
              ? `Khách nhận tại quầy — xác nhận xong đơn sẽ hoàn tất. Ảnh bằng chứng không bắt buộc (tối đa ${MAX_PROOF_IMAGES} ảnh).`
              : `Tải ảnh bằng chứng lên Cloudinary (tối đa ${MAX_PROOF_IMAGES} ảnh). Bắt buộc trước khi xác nhận.`}
          </p>
          <Field
            label="Ảnh bằng chứng"
            required={!pickup}
            error={proofMissing ? 'Vui lòng tải ít nhất một ảnh bằng chứng' : undefined}
          >
            <input
              ref={proofInputRef}
              type="file"
              accept="image/*"
              multiple
              className="block w-full text-small file:mr-3 file:rounded-md file:border-0 file:bg-surface-2 file:px-3 file:py-1.5 file:text-small file:font-medium"
              disabled={uploadingProof || update.isPending || proofUrls.length >= MAX_PROOF_IMAGES}
              onChange={(e) => void handleProofFiles(e.target.files)}
            />
          </Field>
          {uploadingProof && <p className="text-small text-ink-muted">Đang tải lên Cloudinary…</p>}
          {proofUrls.length > 0 && (
            <div className="grid grid-cols-2 gap-2">
              {proofUrls.map((url) => (
                <div key={url} className="relative overflow-hidden rounded-md border border-line">
                  <img src={url} alt="Bằng chứng" className="max-h-40 w-full object-contain bg-surface-2" />
                  <button
                    type="button"
                    className="absolute right-1 top-1 rounded bg-ink/70 px-1.5 py-0.5 text-micro text-card"
                    onClick={() => setProofUrls((prev) => prev.filter((u) => u !== url))}
                  >
                    Xóa
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>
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
            {failureReason === 'shop_fault' && 'Lỗi cửa hàng → giao lại miễn phí (trong bán kính).'}
            {failureReason === 'customer_unavailable' && 'Lỗi khách → vẫn giao lại miễn phí; sau nhận về có thể hoàn theo mức cấu hình.'}
            {failureReason === 'wrong_address' && 'Lỗi khách → giao lại miễn phí; cập nhật địa chỉ trên chuyến mới nếu cần.'}
            {failureReason === 'customer_refused' && 'Nhập hàng về kho / xử lý trả hàng.'}
            {failureReason === 'other' && 'Ghi chú bắt buộc. Giao lại miễn phí.'}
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
          onSuccess={() => {
            setPaymentOpen(false);
            setDelivering(true);
          }}
        />
      )}
    </div>
  );
}
