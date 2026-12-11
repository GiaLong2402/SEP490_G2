import { useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { PaymentFormModal } from '@/features/payments';
import { returnsApi } from '@/features/returns/api';
import { api } from '@/shared/api/client';
import { useAction } from '@/shared/api/useAction';
import { shippingApi } from '@/shared/api/shipping';
import type { Delivery, DeliveryFailureReason, ID, ShipperType } from '@/shared/domain/entities';
import type { DeliveryState, FulfillmentMethod, OrderState, PaymentMethod, PaymentStatus } from '@/shared/domain/enums';
import { date, todayISO } from '@/shared/lib/format';
import { uploadImageToCloudinary } from '@/shared/media/cloudinaryUpload';
import { Button, ConfirmDialog, Field, Input, LinkButton, Modal, Select } from '@/shared/ui';
import { useToast } from '@/shared/ui/Toast';
import { isCollectOnDelivery } from '@/features/orders/cod';
import { deliveriesApi } from '../api';
import {
  DEFAULT_BUS_HANDOFF_KM,
  failureReasonLabels,
  requiresCarrierShipper,
  shipperTypeLabels,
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

/** Nút chuyển trạng thái giao hàng, dùng ở cả danh sách giao hàng và chi tiết đơn. */
export function DeliveryStateActions({
  delivery,
  orderState,
  codCollect,
  receiveBackSuperseded = false,
  shippingPayOnDelivery = false,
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
  > & {
    orderCode?: string;
  };
  orderState?: OrderState | null;
  codCollect?: CodCollectContext | null;
  /** Đã có chuyến giao lại / không phải fail mới nhất → ẩn «Nhận về». */
  receiveBackSuperseded?: boolean;
  /** Đơn đã gắn trả cước nhà xe ngoài — khóa loại người giao = nhà xe. */
  shippingPayOnDelivery?: boolean;
}) {
  const toast = useToast();
  const proofInputRef = useRef<HTMLInputElement>(null);
  const [starting, setStarting] = useState(false);
  const [failing, setFailing] = useState(false);
  const [delivering, setDelivering] = useState(false);
  const [viewingProof, setViewingProof] = useState(false);
  const [paymentOpen, setPaymentOpen] = useState(false);
  const [shipperType, setShipperType] = useState<ShipperType>('staff');
  const [shipperName, setShipperName] = useState('');
  const [carrierStopId, setCarrierStopId] = useState<number | null>(null);
  const [failureReason, setFailureReason] = useState<DeliveryFailureReason>('customer_unavailable');
  const [failNote, setFailNote] = useState('');
  const [touched, setTouched] = useState(false);
  const [proofUrls, setProofUrls] = useState<string[]>([]);
  const [uploadingProof, setUploadingProof] = useState(false);

  const { data: policySettings } = useQuery({
    queryKey: ['storefront-policy-settings'],
    queryFn: () => api.get<{ busHandoffKm?: number }>('/storefront/policy-settings'),
    staleTime: 60_000,
    enabled: starting,
  });
  const handoffKm = policySettings?.busHandoffKm ?? DEFAULT_BUS_HANDOFF_KM;
  const carrierOnly = requiresCarrierShipper(delivery.distanceKm, handoffKm, shippingPayOnDelivery);

  useEffect(() => {
    if (starting) {
      const initialType: ShipperType =
        carrierOnly || delivery.shipperType === 'carrier' ? 'carrier' : (delivery.shipperType ?? 'staff');
      setShipperType(initialType);
      setShipperName(delivery.shipperName ?? '');
      setCarrierStopId(null);
      setTouched(false);
    }
  }, [starting, delivery.shipperName, delivery.shipperType, carrierOnly]);

  useEffect(() => {
    if (starting && carrierOnly && shipperType !== 'carrier') {
      setShipperType('carrier');
      setShipperName('');
      setCarrierStopId(null);
    }
  }, [starting, carrierOnly, shipperType]);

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
      shipperType?: ShipperType;
      shipperName?: string;
      carrierStopId?: number | null;
      failureReason?: DeliveryFailureReason;
      proofImageUrls?: string[];
    }) => deliveriesApi.update(delivery.id, body),
    {
      success: 'Đã cập nhật giao hàng',
      onDone: () => {
        setStarting(false);
        setFailing(false);
        setDelivering(false);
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

  const { data: carrierSuggestions = [], isLoading: carriersLoading } = useQuery({
    queryKey: ['shipping-carrier-suggest', delivery.id],
    queryFn: ({ signal }) => shippingApi.suggestForDelivery(delivery.id, signal),
    enabled: starting && shipperType === 'carrier',
    staleTime: 30_000,
  });

  const pickup = delivery.fulfillmentMethod === 'pickup';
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

  const confirmStart = () => {
    setTouched(true);
    if (!shipperName.trim()) return;
    const type: ShipperType = carrierOnly ? 'carrier' : shipperType;
    if (type === 'carrier' && carrierStopId == null) return;
    update.mutate({
      state: 'going',
      shipperType: type,
      shipperName: shipperName.trim(),
      ...(type === 'carrier' ? { carrierStopId } : {}),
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

  const confirmDeliver = () => {
    setTouched(true);
    if (proofUrls.length === 0 || uploadingProof) return;
    update.mutate({ state: 'delivered', proofImageUrls: proofUrls });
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

  const proofMissing = touched && proofUrls.length === 0;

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
          <Field
            label="Loại người giao"
            required
            hint={
              carrierOnly
                ? `Khoảng cách ${delivery.distanceKm != null ? `${delivery.distanceKm} km` : ''} vượt ngưỡng nhà xe (${handoffKm} km) — chỉ chọn nhà xe.`
                : undefined
            }
          >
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
                const locked = carrierOnly && value === 'staff';
                return (
                  <button
                    key={value}
                    type="button"
                    role="radio"
                    aria-checked={active}
                    aria-disabled={locked || undefined}
                    disabled={locked}
                    title={
                      locked
                        ? `Đơn trên ${handoffKm} km — chỉ giao bằng nhà xe`
                        : undefined
                    }
                    className={[
                      'px-3 py-2.5 text-small font-semibold transition-colors',
                      idx === 0 ? 'border-r border-line' : '',
                      locked
                        ? 'cursor-not-allowed bg-rowalt text-ink-faint'
                        : active
                          ? 'bg-primary text-card'
                          : 'bg-card text-ink-muted hover:bg-rowalt hover:text-ink',
                    ].join(' ')}
                    onClick={() => {
                      if (locked || value === shipperType) return;
                      setShipperType(value);
                      setShipperName('');
                      setCarrierStopId(null);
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
                        onClick={() => {
                          setShipperName(u.fullName);
                          setCarrierStopId(null);
                        }}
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
              label="Nhà xe · điểm nhận gần khách"
              required
              hint="Sắp xếp theo khoảng cách khách → điểm dừng gần nhất của từng nhà xe."
              error={
                touched && (!shipperName.trim() || carrierStopId == null)
                  ? 'Vui lòng chọn nhà xe / điểm dừng'
                  : undefined
              }
            >
              {carriersLoading ? (
                <p className="text-small text-ink-muted">Đang tải gợi ý nhà xe…</p>
              ) : carrierSuggestions.length === 0 ? (
                <p className="text-small text-ink-muted">
                  Chưa có điểm dừng có tọa độ trong danh bạ — thêm ở Cài đặt giao hàng.
                </p>
              ) : (
                <div className="flex flex-col gap-2" role="listbox" aria-label="Chọn nhà xe và điểm dừng">
                  {carrierSuggestions.map((s) => {
                    const active = carrierStopId === s.stopId;
                    return (
                      <button
                        key={`${s.carrierId}-${s.stopId}`}
                        type="button"
                        role="option"
                        aria-selected={active}
                        className={[
                          'rounded-lg border px-3 py-2 text-left text-small transition-colors',
                          active
                            ? 'border-primary bg-primary/10 text-ink'
                            : 'border-line bg-card text-ink-muted hover:border-primary/40 hover:text-ink',
                        ].join(' ')}
                        onClick={() => {
                          setShipperName(s.displayName);
                          setCarrierStopId(s.stopId);
                        }}
                      >
                        <div className="font-semibold text-ink">{s.displayName}</div>
                        <div className="mt-0.5">
                          {s.stopName} · {s.stopAddress}
                        </div>
                        <div className="mt-0.5 text-micro text-ink-faint">
                          Cách khách ~{Number(s.distanceKm).toFixed(1)} km
                        </div>
                      </button>
                    );
                  })}
                </div>
              )}
            </Field>
          )}
        </div>
      </Modal>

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
              disabled={uploadingProof || proofUrls.length === 0}
            >
              {pickup ? 'Xác nhận đã nhận' : 'Xác nhận đã giao'}
            </Button>
          </>
        }
      >
        <div className="space-y-3">
          <p className="text-small text-ink-muted">
            Tải ảnh bằng chứng lên Cloudinary (tối đa {MAX_PROOF_IMAGES} ảnh). Bắt buộc trước khi xác nhận.
          </p>
          <Field
            label="Ảnh bằng chứng"
            required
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
