import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Plus } from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { AddressFormModal, CustomerSearchField, customersApi, emptyAddress, useCustomer, type AddressInput } from '@/features/customers';
import { normalizeVnPhone, validateRequiredPhone } from '@/features/customers/customerValidation';
import { LineItemsEditor, isCompleteLine, newLine, toPricingLines, type EditableLine, usePricing } from '@/features/pricing';
import { useVariantOptions } from '@/features/products';
import { useAction } from '@/shared/api/useAction';
import { geoApi } from '@/shared/api/geo';
import { shippingApi } from '@/shared/api/shipping';
import { fulfillmentSelectMeta, paymentMethodLabels, saleChannelLabels, staffSaleChannelLabels, staffSaleChannels, type FulfillmentMethod, type PaymentMethod, type SaleChannel } from '@/shared/domain/enums';
import { AdminUnitFields } from '@/shared/geo/AdminUnitFields';
import { formatThousands, money, parseThousands } from '@/shared/lib/format';
import { Alert, Button, Card, Chip, Field, Input, PageHeader, Select, Textarea, enumOptions } from '@/shared/ui';
import { ordersApi } from '../api';
import { PaymentQrDialog, orderInfoFromDetail, pendingPayosFromOrder } from '../components/PaymentQrDialog';
import { useOrder } from '../hooks';
import type { OrderDetail, ShipAddressInput } from '../types';

const GEOCODE_DEBOUNCE_MS = 700;
const DEFAULT_RADIUS_KM = 8;

/** Không bán nợ / không COD — chỉ tiền mặt / chuyển khoản trên form Sales.
 *  CK + kênh điện thoại/Zalo/Facebook → backend tạo PayOS QR để sale gửi khách. */
const SALES_PAYMENT_OPTIONS = Object.entries(paymentMethodLabels).filter(
  ([key]) => key === 'cash' || key === 'bank_transfer',
);

function toSalesPaymentMethod(method: PaymentMethod): PaymentMethod {
  if (method === 'credit_net' || method === 'cod') return 'cash';
  if (method === 'payos') return 'bank_transfer';
  return method;
}

const emptyWalkInAddress = (): ShipAddressInput => ({
  recipientName: '',
  phone: '',
  line1: '',
  ward: '',
  district: '',
  province: '',
  latitude: null,
  longitude: null,
  distanceKm: null,
});

export default function OrderFormPage() {
  const navigate = useNavigate();
  const params = useParams();
  const editId = params.id ? Number(params.id) : null;
  const isEdit = editId != null && Number.isFinite(editId);
  const existing = useOrder(editId ?? 0, isEdit);
  const variants = useVariantOptions();
  const [walkIn, setWalkIn] = useState(false);
  const [customerId, setCustomerId] = useState<number | null>(null);
  const [walkInName, setWalkInName] = useState('');
  const [walkInPhone, setWalkInPhone] = useState('');
  const [walkInAddress, setWalkInAddress] = useState<ShipAddressInput>(emptyWalkInAddress);
  const customer = useCustomer(customerId).data;
  const addresses = useQuery({ queryKey: ['addresses', customerId], queryFn: () => customersApi.addresses(customerId!), enabled: !!customerId }).data;

  const [channel, setChannel] = useState<SaleChannel>('phone');
  const [paymentMethod, setPaymentMethod] = useState<PaymentMethod>('bank_transfer');
  const [fulfillment, setFulfillment] = useState<FulfillmentMethod>('shop_delivery');
  const [addressId, setAddressId] = useState<number | null>(null);
  const [addressModalOpen, setAddressModalOpen] = useState(false);
  const [addressInitial, setAddressInitial] = useState<AddressInput | null>(null);
  const [shippingFee, setShippingFee] = useState('0');
  const [shippingOverride, setShippingOverride] = useState(false);
  const [shippingOverrideReason, setShippingOverrideReason] = useState('');
  const [shippingNotice, setShippingNotice] = useState<string | null>(null);
  const [shippingBlock, setShippingBlock] = useState<string | null>(null);
  /** ≥ ngưỡng nhà xe (~30 km): Sale nhập cước, không khóa ô phí. */
  const [requiresManualQuote, setRequiresManualQuote] = useState(false);
  /** Km từ /shipping/quote (ưu tiên đường Goong) — khớp kiểm tra giới hạn giao. */
  const [quoteDistanceKm, setQuoteDistanceKm] = useState<number | null>(null);
  const [quoteDistanceEstimated, setQuoteDistanceEstimated] = useState(false);
  const [quoteInFreeZone, setQuoteInFreeZone] = useState<boolean | null>(null);
  const [note, setNote] = useState('');
  const [lines, setLines] = useState<EditableLine[]>([newLine()]);
  const [touched, setTouched] = useState(false);
  const [hydrated, setHydrated] = useState(!isEdit);
  const [radiusKm, setRadiusKm] = useState(DEFAULT_RADIUS_KM);
  const [locating, setLocating] = useState(false);
  const [locateError, setLocateError] = useState<string | null>(null);
  const [payosOrder, setPayosOrder] = useState<OrderDetail | null>(null);
  const lastQueryRef = useRef('');
  const wasManualQuoteRef = useRef(false);

  const isB2b = !walkIn && customer?.customerType === 'b2b';
  const channelLabels = staffSaleChannels.includes(channel)
    ? staffSaleChannelLabels
    : { ...staffSaleChannelLabels, [channel]: saleChannelLabels[channel] };

  useEffect(() => {
    if (!isEdit || !existing.data || hydrated) return;
    const o = existing.data;
    if (!['pending', 'confirmed'].includes(o.state)) {
      navigate(`/orders/${o.id}`, { replace: true });
      return;
    }
    const isWalkIn = o.customerId == null;
    setWalkIn(isWalkIn);
    setCustomerId(o.customerId);
    setWalkInName(o.customerName ?? 'Khách vãng lai');
    setWalkInPhone(o.customer?.phone ?? '');
    if (o.address && isWalkIn) {
      setWalkInAddress({
        recipientName: o.address.recipientName ?? '',
        phone: o.address.phone ?? '',
        line1: o.address.line1,
        ward: o.address.ward ?? '',
        district: o.address.district ?? '',
        province: o.address.province ?? '',
        latitude: o.address.latitude,
        longitude: o.address.longitude,
        distanceKm: o.address.distanceKm,
      });
    }
    setChannel(o.channel ?? 'phone');
    setPaymentMethod(toSalesPaymentMethod(o.paymentMethod));
    setFulfillment(o.fulfillmentMethod === 'partner_delivery' ? 'shop_delivery' : o.fulfillmentMethod);
    setAddressId(o.shipAddressId);
    setShippingFee(String(o.shippingFee ?? 0));
    setNote(o.note ?? '');
    setLines(o.lines.length
      ? o.lines.map((l) => ({ ...newLine(l.variantId, String(l.qtyKhay ?? l.qty)), unit: 'pack' as const }))
      : [newLine()]);
    setHydrated(true);
  }, [isEdit, existing.data, hydrated, navigate]);

  useEffect(() => {
    if (isEdit && !hydrated) return;
    if (walkIn) return;
    if (addressId != null && addresses?.some((a) => a.id === addressId)) return;
    setAddressId(addresses?.find((a) => a.isDefault)?.id ?? addresses?.[0]?.id ?? null);
  }, [addresses, isEdit, hydrated, addressId, walkIn]);

  const openAddAddress = () => {
    if (!customerId) return;
    const isFirst = !addresses?.length;
    setAddressInitial({
      ...emptyAddress,
      recipientName: customer?.name ?? '',
      phone: customer?.phone ?? '',
      isDefault: isFirst,
    });
    setAddressModalOpen(true);
  };

  useEffect(() => {
    if (walkIn) {
      setCustomerId(null);
      setAddressId(null);
      if (paymentMethod === 'credit_net') setPaymentMethod('cash');
    }
  }, [walkIn]); // eslint-disable-line react-hooks/exhaustive-deps

  // Shop tự giao / Đối tác giao: chỉ chuyển khoản (trả trước). Pickup: tiền mặt + CK.
  useEffect(() => {
    if (fulfillment !== 'pickup' && paymentMethod === 'cash') {
      setPaymentMethod('bank_transfer');
    }
  }, [fulfillment, paymentMethod]);

  useEffect(() => {
    let cancelled = false;
    geoApi
      .shop()
      .then((s) => {
        if (cancelled) return;
        setRadiusKm(Number(s.deliveryRadiusKm) || DEFAULT_RADIUS_KM);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, []);

  const walkInAddressQuery = useMemo(
    () => [walkInAddress.line1, walkInAddress.ward, walkInAddress.province].filter((p) => p && String(p).trim()).join(', '),
    [walkInAddress.line1, walkInAddress.ward, walkInAddress.province],
  );

  // Gõ đủ địa chỉ + tỉnh → geocode để lấy km / tọa độ.
  useEffect(() => {
    if (!walkIn || fulfillment === 'pickup') return;
    if (!walkInAddress.line1?.trim() || !walkInAddress.province?.trim()) return;
    if (lastQueryRef.current === walkInAddressQuery) return;

    const t = window.setTimeout(async () => {
      if (lastQueryRef.current === walkInAddressQuery) return;
      setLocating(true);
      setLocateError(null);
      try {
        const hit = await geoApi.geocode(walkInAddressQuery);
        lastQueryRef.current = walkInAddressQuery;
        setWalkInAddress((prev) => ({
          ...prev,
          latitude: Number(hit.latitude),
          longitude: Number(hit.longitude),
          distanceKm: Number(hit.distanceKm),
        }));
      } catch (err) {
        setLocateError(err instanceof Error ? err.message : 'Chưa định vị được địa chỉ');
      } finally {
        setLocating(false);
      }
    }, GEOCODE_DEBOUNCE_MS);

    return () => window.clearTimeout(t);
  }, [walkIn, fulfillment, walkInAddressQuery, walkInAddress.line1, walkInAddress.province]);

  const selectedAddress = addresses?.find((a) => a.id === addressId);
  const fallbackDistanceKm = walkIn ? walkInAddress.distanceKm : selectedAddress?.distanceKm ?? null;
  const displayDistanceKm = quoteDistanceKm ?? fallbackDistanceKm;
  const displayInFreeZone =
    quoteInFreeZone ??
    (walkIn
      ? walkInAddress.distanceKm != null && walkInAddress.distanceKm <= radiusKm
      : selectedAddress?.inDeliveryRadius ?? false);
  const pricingLines = useMemo(() => toPricingLines(lines), [lines]);
  const subtotalForQuote = pricingLines.reduce((sum, l) => sum + (Number(l.qty) || 0) * (Number(l.manualPrice) || 0), 0);
  const pricedSubtotal = usePricing({
    customerId: walkIn ? null : customerId,
    paymentMethod,
    shippingFee: 0,
    discountTotal: 0,
    lines: toPricingLines(lines.filter(isCompleteLine)),
  });

  useEffect(() => {
    if (fulfillment === 'pickup') {
      if (!shippingOverride) setShippingFee('0');
      setShippingNotice(null);
      setShippingBlock(null);
      setRequiresManualQuote(false);
      wasManualQuoteRef.current = false;
      setQuoteDistanceKm(null);
      setQuoteDistanceEstimated(false);
      setQuoteInFreeZone(null);
      return;
    }
    const addressIdParam = !walkIn && addressId ? addressId : undefined;
    const walkInLat = walkInAddress.latitude ?? undefined;
    const walkInLng = walkInAddress.longitude ?? undefined;
    const distanceParam = walkIn ? walkInAddress.distanceKm ?? undefined : selectedAddress?.distanceKm ?? undefined;
    const canQuote =
      addressIdParam != null
      || (walkInLat != null && walkInLng != null)
      || distanceParam != null;
    if (!canQuote) {
      if (!shippingOverride) setShippingFee('0');
      setShippingNotice(null);
      setShippingBlock(null);
      setRequiresManualQuote(false);
      wasManualQuoteRef.current = false;
      setQuoteDistanceKm(null);
      setQuoteDistanceEstimated(false);
      setQuoteInFreeZone(null);
      return;
    }
    // Tránh hiện km cũ trong lúc chờ quote mới.
    setQuoteDistanceKm(null);
    setQuoteDistanceEstimated(false);
    setQuoteInFreeZone(null);
    const subtotal = pricedSubtotal.data?.subtotal ?? subtotalForQuote;
    const ac = new AbortController();
    shippingApi
      .quote(
        {
          addressId: addressIdParam,
          latitude: addressIdParam == null ? walkInLat : undefined,
          longitude: addressIdParam == null ? walkInLng : undefined,
          distanceKm: addressIdParam == null ? distanceParam : undefined,
          subtotal,
        },
        ac.signal,
      )
      .then((q) => {
        setQuoteDistanceKm(q.distanceKm != null ? Number(q.distanceKm) : null);
        setQuoteDistanceEstimated(Boolean(q.distanceEstimated));
        setQuoteInFreeZone(q.inFreeShipZone);
        if (!q.allowed) {
          setShippingBlock(q.blockReason);
          setRequiresManualQuote(false);
          wasManualQuoteRef.current = false;
          if (!shippingOverride) setShippingFee('0');
          setShippingNotice(null);
          return;
        }
        setShippingBlock(null);
        const manual = Boolean(q.requiresManualQuote);
        setRequiresManualQuote(manual);
        setShippingNotice(
          q.waived
            ? `Miễn phí — cửa hàng chịu ${money(q.waivedAmount)}`
            : manual
              ? (q.notice || 'Đơn giao xa — nhập cước nhà xe vào ô Phí giao.')
              : q.notice,
        );
        if (manual) {
          // Vừa chuyển sang giao xa: xóa phí bảng km cũ; giữ số Sale đã nhập nếu vẫn là giao xa.
          if (!wasManualQuoteRef.current && !shippingOverride) setShippingFee('');
          wasManualQuoteRef.current = true;
          return;
        }
        wasManualQuoteRef.current = false;
        if (!shippingOverride) setShippingFee(String(q.fee ?? 0));
      })
      .catch(() => {
        /* giữ fee hiện tại khi quote lỗi */
      });
    return () => ac.abort();
  }, [
    fulfillment,
    walkIn,
    addressId,
    walkInAddress.distanceKm,
    walkInAddress.latitude,
    walkInAddress.longitude,
    selectedAddress?.distanceKm,
    pricedSubtotal.data?.subtotal,
    subtotalForQuote,
    shippingOverride,
  ]);

  const pricing = usePricing({
    customerId: walkIn ? null : customerId,
    paymentMethod,
    shippingFee: Number(shippingFee) || 0,
    discountTotal: 0,
    lines: toPricingLines(lines.filter(isCompleteLine)),
  });
  const linesValid = lines.every(isCompleteLine);
  const needsAddress = fulfillment !== 'pickup';
  const shortage = pricing.data?.lines.some((l) => l.shortfall > 0);
  const shippingAmount = Number(shippingFee) || 0;
  const shippingFeeEditable = shippingOverride || requiresManualQuote;
  const shippingFeeParsed = shippingFee.trim() === '' ? null : Number(parseThousands(shippingFee));
  const shippingFeeValid =
    !requiresManualQuote
    || (shippingFeeParsed != null && Number.isFinite(shippingFeeParsed) && shippingFeeParsed >= 0);
  const phoneError = walkIn ? validateRequiredPhone(walkInPhone, 'Số điện thoại') : undefined;
  const customerOk = walkIn
    ? walkInName.trim().length > 0 && !phoneError
    : !!customerId;
  const walkInAddressOk = !!walkInAddress.line1.trim() && !!walkInAddress.province?.trim();
  const addressOk = !needsAddress || (walkIn ? walkInAddressOk : (!!customerId && !!addressId));

  const body = () => ({
    customerId: walkIn ? null : customerId,
    customerName: walkIn ? walkInName.trim() || 'Khách vãng lai' : null,
    phone: walkIn ? normalizeVnPhone(walkInPhone) : null,
    orderType: (isB2b ? 'b2b' : 'retail') as 'b2b' | 'retail',
    channel,
    paymentMethod,
    fulfillmentMethod: fulfillment,
    shipAddressId: walkIn || !needsAddress ? null : addressId,
    shipAddress: walkIn && needsAddress
      ? {
          recipientName: walkInAddress.recipientName?.trim() || walkInName.trim() || null,
          phone: normalizeVnPhone(walkInAddress.phone) || normalizeVnPhone(walkInPhone),
          line1: walkInAddress.line1.trim(),
          ward: walkInAddress.ward?.trim() || null,
          district: null,
          province: walkInAddress.province?.trim() || null,
          latitude: walkInAddress.latitude ?? null,
          longitude: walkInAddress.longitude ?? null,
          distanceKm: walkInAddress.distanceKm ?? null,
        }
      : null,
    shippingFee: requiresManualQuote
      ? (shippingFeeParsed ?? 0)
      : Number(shippingFee) || 0,
    // Giao xa: không gửi lý do ghi đè — BE nhận phí Sale nhập qua requiresManualQuote.
    shippingFeeOverrideReason:
      !requiresManualQuote && shippingOverride ? (shippingOverrideReason.trim() || null) : null,
    discountTotal: 0,
    voucherCode: null,
    note: note.trim() || null,
    lines: pricingLines,
  });

  const simulatePayos = useAction((orderId: number) => ordersApi.simulatePayosPaid(orderId), {
    success: 'Đã giả lập thanh toán — đơn được coi như khách đã trả',
    onDone: () => {
      const id = payosOrder?.id;
      setPayosOrder(null);
      if (id != null) navigate(`/orders/${id}`);
    },
  });
  const create = useAction(
    () => ordersApi.create(body()),
    {
      success: (o) => `Đã tạo đơn ${o.code}`,
      onDone: (o) => {
        if (pendingPayosFromOrder(o)) {
          setPayosOrder(o);
          return;
        }
        navigate(`/orders/${o.id}`);
      },
    },
  );
  const update = useAction(
    () => ordersApi.update(editId!, body()),
    {
      success: (o) => `Đã cập nhật đơn ${o.code}`,
      onDone: (o) => {
        if (pendingPayosFromOrder(o)) {
          setPayosOrder(o);
          return;
        }
        navigate(`/orders/${o.id}`);
      },
    },
  );

  const submit = () => {
    setTouched(true);
    if (customerOk && linesValid && addressOk && shippingFeeValid) {
      if (isEdit) update.mutate();
      else create.mutate();
    }
  };

  const saving = create.isPending || update.isPending;
  const title = isEdit ? 'Sửa đơn hàng' : 'Tạo đơn hàng';
  const crumb = isEdit
    ? <><Link to="/orders" className="hover:underline">Đơn hàng</Link> / <Link to={`/orders/${editId}`} className="hover:underline">{existing.data?.code ?? `#${editId}`}</Link> / Sửa</>
    : <><Link to="/orders" className="hover:underline">Đơn hàng</Link> / Tạo đơn</>;

  if (isEdit && existing.isLoading) return null;

  return (
    <>
      <PageHeader breadcrumb={crumb} title={title} />
      <div className="grid items-start gap-4 min-[1500px]:grid-cols-[1fr_320px]">
        <div className="min-w-0 space-y-4">
          <Card title="Khách hàng và giao nhận">
            <div className="mb-3 flex flex-wrap gap-2">
              <Chip tone={!walkIn ? 'blue' : 'neutral'}>
                <button type="button" className="bg-transparent" onClick={() => setWalkIn(false)}>Khách có sẵn</button>
              </Chip>
              <Chip tone={walkIn ? 'blue' : 'neutral'}>
                <button type="button" className="bg-transparent" onClick={() => setWalkIn(true)}>Khách vãng lai</button>
              </Chip>
            </div>
            <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
              {walkIn ? (
                <>
                  <Field label="Tên khách" required error={touched && !walkInName.trim() ? 'Nhập tên khách vãng lai' : undefined} className="md:col-span-2 xl:col-span-1">
                    <Input value={walkInName} onChange={(e) => setWalkInName(e.target.value)} placeholder="Nhập tên khách" />
                  </Field>
                  <Field label="Số điện thoại" required error={touched ? phoneError : undefined}>
                    <Input value={walkInPhone} onChange={(e) => setWalkInPhone(e.target.value)} placeholder="09xxxxxxxx" inputMode="tel" />
                  </Field>
                </>
              ) : (
                <Field label="Khách hàng" required error={touched && !customerId ? 'Vui lòng chọn khách' : undefined} className="md:col-span-2 xl:col-span-3">
                  <CustomerSearchField value={customerId} onChange={setCustomerId} />
                </Field>
              )}
              <Field label="Kênh bán" required className="xl:col-span-1">
                <Select value={channel} onChange={(e) => setChannel(e.target.value as SaleChannel)}>{enumOptions(channelLabels)}</Select>
              </Field>
              <Field label="Hình thức giao" required className="xl:col-span-1">
                <Select
                  value={fulfillment === 'partner_delivery' ? 'shop_delivery' : fulfillment}
                  onChange={(e) => setFulfillment(e.target.value as FulfillmentMethod)}
                >
                  {enumOptions(fulfillmentSelectMeta)}
                </Select>
              </Field>
              {needsAddress && walkIn && (
                <>
                  <Field
                    label="Địa chỉ giao"
                    required
                    className="md:col-span-2 xl:col-span-3"
                    error={touched && !walkInAddress.line1.trim() ? 'Nhập địa chỉ giao hàng' : undefined}
                  >
                    <Input
                      value={walkInAddress.line1}
                      onChange={(e) => setWalkInAddress((a) => ({ ...a, line1: e.target.value }))}
                      placeholder="Số nhà, đường…"
                    />
                  </Field>
                  <AdminUnitFields
                    province={walkInAddress.province ?? null}
                    ward={walkInAddress.ward ?? null}
                    onChange={(next) => {
                      setWalkInAddress((a) => ({ ...a, ...next, district: null }));
                    }}
                  />
                  {touched && !walkInAddress.province?.trim() && (
                    <p className="md:col-span-2 xl:col-span-3 text-small text-red-fg">Chọn tỉnh/thành</p>
                  )}
                  <Field label="Người nhận">
                    <Input
                      value={walkInAddress.recipientName ?? ''}
                      onChange={(e) => setWalkInAddress((a) => ({ ...a, recipientName: e.target.value }))}
                      placeholder={walkInName || 'Người nhận'}
                    />
                  </Field>
                  <Field label="SĐT người nhận">
                    <Input
                      value={walkInAddress.phone ?? ''}
                      onChange={(e) => setWalkInAddress((a) => ({ ...a, phone: e.target.value }))}
                      placeholder={walkInPhone || '09xxxxxxxx'}
                      inputMode="tel"
                    />
                  </Field>
                </>
              )}
              {needsAddress && !walkIn && (
                <Field
                  label="Địa chỉ giao"
                  required
                  className="md:col-span-2 xl:col-span-3"
                  error={touched && !addressOk
                    ? 'Khách chưa có địa chỉ — hãy thêm địa chỉ hoặc chọn "Khách đến lấy"'
                    : undefined}
                >
                  {customerId && !addresses?.length ? (
                    <div className="flex flex-wrap items-center gap-2 rounded-md border border-dashed border-line bg-card px-3 py-2.5">
                      <p className="min-w-0 flex-1 text-small text-ink-muted">Khách chưa có địa chỉ giao hàng.</p>
                      <Button type="button" icon={<Plus size={14} />} onClick={openAddAddress}>
                        Thêm địa chỉ
                      </Button>
                    </div>
                  ) : (
                    <div className="flex flex-wrap gap-2">
                      <Select
                        className="min-w-0 flex-1"
                        disabled={!customerId}
                        value={addressId ?? ''}
                        onChange={(e) => setAddressId(Number(e.target.value))}
                      >
                        {!customerId && <option value="">Chọn khách trước</option>}
                        {addresses?.map((a) => (
                          <option key={a.id} value={a.id}>{[a.line1, a.ward, a.province || a.district].filter(Boolean).join(', ')}</option>
                        ))}
                      </Select>
                      <Button type="button" icon={<Plus size={14} />} disabled={!customerId} onClick={openAddAddress}>
                        Thêm địa chỉ
                      </Button>
                    </div>
                  )}
                </Field>
              )}
            </div>
            {needsAddress && !walkIn && selectedAddress && (
              <div className="mt-2 flex items-center gap-2">
                <Chip tone={displayInFreeZone ? 'green' : 'amber'}>
                  {displayInFreeZone
                    ? 'Trong vùng miễn phí (nếu đủ ngưỡng)'
                    : requiresManualQuote
                      ? 'Giao xa — nhập cước nhà xe'
                      : 'Ngoài vùng miễn phí — phí theo km'}
                </Chip>
                {displayDistanceKm != null && (
                  <span className="text-small text-ink-muted">
                    {displayDistanceKm} km
                    {quoteDistanceEstimated ? ' (ước tính)' : quoteDistanceKm != null ? ' (đường đi)' : ''}
                  </span>
                )}
              </div>
            )}
            {needsAddress && walkIn && (
              <div className="mt-2 space-y-1">
                {locating && <p className="text-small text-ink-muted">Đang định vị…</p>}
                {locateError && <p className="text-small text-red-600">{locateError}</p>}
                {displayDistanceKm != null && (
                  <div className="flex items-center gap-2">
                    <Chip tone={displayInFreeZone ? 'green' : 'amber'}>
                      {displayInFreeZone
                        ? 'Trong vùng miễn phí (nếu đủ ngưỡng)'
                        : requiresManualQuote
                          ? 'Giao xa — nhập cước nhà xe'
                          : 'Ngoài vùng miễn phí — phí theo km'}
                    </Chip>
                    <span className="text-small text-ink-muted">
                      {displayDistanceKm} km
                      {quoteDistanceEstimated ? ' (ước tính)' : quoteDistanceKm != null ? ' (đường đi)' : ''}
                      {' · '}vùng miễn phí ≤ {radiusKm} km
                    </span>
                  </div>
                )}
              </div>
            )}
            {shippingBlock && <p className="mt-2 text-small text-red-fg">{shippingBlock}</p>}
            {shippingNotice && !shippingBlock && <p className="mt-2 text-small text-ink-muted">{shippingNotice}</p>}
          </Card>
          <Card title="Dòng hàng" flush>
            <LineItemsEditor
              lines={lines}
              onChange={setLines}
              variants={variants.data ?? []}
              priced={pricing.data?.lines}
              unitLockedToPack
            />
            {touched && !linesValid && <p className="px-3 pb-3 text-small text-red-fg">Mỗi dòng cần chọn sản phẩm và số lượng là số nguyên dương.</p>}
          </Card>
        </div>

        <aside className="grid items-start gap-4 md:grid-cols-2 min-[1500px]:sticky min-[1500px]:top-0 min-[1500px]:grid-cols-1">
          <Card title="Tóm tắt đơn">
            <div className="space-y-3">
              <Field label="Thanh toán" required>
                <Select
                  value={
                    fulfillment === 'pickup'
                      ? (paymentMethod === 'cash' || paymentMethod === 'bank_transfer' ? paymentMethod : 'cash')
                      : 'bank_transfer'
                  }
                  onChange={(e) => setPaymentMethod(e.target.value as PaymentMethod)}
                >
                  {(fulfillment === 'pickup'
                    ? SALES_PAYMENT_OPTIONS
                    : SALES_PAYMENT_OPTIONS.filter(([key]) => key === 'bank_transfer')
                  ).map(([key, label]) => (
                    <option key={key} value={key}>{label}</option>
                  ))}
                </Select>
              </Field>
              <div>
                <Field
                  label="Phí giao (₫)"
                  required={requiresManualQuote}
                  error={
                    touched && requiresManualQuote && !shippingFeeValid
                      ? 'Nhập phí giao hàng (từ 0 ₫)'
                      : undefined
                  }
                >
                  <Input
                    type="text"
                    inputMode="numeric"
                    autoComplete="off"
                    className="text-right"
                    placeholder={requiresManualQuote ? 'Nhập cước nhà xe' : undefined}
                    value={formatThousands(shippingFee)}
                    readOnly={!shippingFeeEditable}
                    onChange={(e) => setShippingFee(parseThousands(e.target.value))}
                  />
                </Field>
                {requiresManualQuote ? (
                  <p className="mt-1 text-small text-ink-muted">Giao xa — nhập cước nhà xe (không cần lý do sửa phí).</p>
                ) : (
                  <>
                    <label className="mt-1 flex items-center gap-2 text-small text-ink-muted">
                      <input
                        type="checkbox"
                        checked={shippingOverride}
                        onChange={(e) => setShippingOverride(e.target.checked)}
                      />
                      Sửa phí (bắt buộc lý do)
                    </label>
                    {shippingOverride && (
                      <Input
                        className="mt-1"
                        placeholder="Lý do sửa phí giao"
                        value={shippingOverrideReason}
                        onChange={(e) => setShippingOverrideReason(e.target.value)}
                      />
                    )}
                  </>
                )}
              </div>
              <Field label="Ghi chú"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
              <dl className="space-y-1.5 border-t border-line pt-3">
                <div className="flex justify-between">
                  <dt className="text-ink-muted">Tạm tính</dt>
                  <dd className="num">{money(pricing.data?.subtotal ?? 0)}</dd>
                </div>
                <div className="flex justify-between">
                  <dt className="text-ink-muted">Phí giao</dt>
                  <dd className="num">{money(shippingAmount)}</dd>
                </div>
                <div className="flex justify-between text-h2">
                  <dt>Tổng cộng</dt>
                  <dd className="tabular-nums">{money(pricing.data?.total ?? 0)}</dd>
                </div>
              </dl>
              {shortage && <Alert tone="warning" title="Không đủ hàng khả dụng">Đơn Sales thường phải giữ đủ hàng; hệ thống sẽ từ chối nếu tồn không đủ khi xác nhận.</Alert>}
              {pricing.error && <Alert tone="danger">{pricing.error.message}</Alert>}
              <Button variant="primary" className="w-full" loading={saving} onClick={submit}>
                {isEdit ? 'Lưu thay đổi' : 'Tạo đơn'}
              </Button>
            </div>
          </Card>
        </aside>
      </div>

      {customerId != null && (
        <AddressFormModal
          open={addressModalOpen}
          customerId={customerId}
          initial={addressInitial}
          onClose={() => {
            setAddressModalOpen(false);
            setAddressInitial(null);
          }}
          onSaved={(saved) => setAddressId(saved.id)}
        />
      )}

      <PaymentQrDialog
        open={!!payosOrder}
        orderCode={payosOrder?.code ?? ''}
        orderInfo={orderInfoFromDetail(payosOrder)}
        payos={pendingPayosFromOrder(payosOrder)}
        simulating={simulatePayos.isPending}
        onSimulatePaid={payosOrder ? () => simulatePayos.mutate(payosOrder.id) : undefined}
        onClose={() => {
          const id = payosOrder?.id;
          setPayosOrder(null);
          if (id != null) navigate(`/orders/${id}`);
        }}
        onViewOrder={() => {
          const id = payosOrder?.id;
          setPayosOrder(null);
          if (id != null) navigate(`/orders/${id}`);
        }}
      />
    </>
  );
}
