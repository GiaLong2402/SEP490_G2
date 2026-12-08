import { useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { CheckCircle2, ClipboardList, CreditCard, Pencil, Printer, QrCode, RotateCcw, Truck, XCircle } from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { approvalsApi } from '@/features/approvals/api';
import { useAuth } from '@/features/auth';
import { DeliveryFormModal, DeliveryStateActions } from '@/features/deliveries';
import { canRedeliverAfterFailure, failureReasonLabels, maxDeliveryAttempts } from '@/features/deliveries/types';
import { PaymentFormModal } from '@/features/payments';
import { PickingSlipDialog, pickingApi } from '@/features/picking';
import type { OrderPickingSlip } from '@/features/picking';
import { ReceiptDialog } from '@/features/pos/components/ReceiptDialog';
import type { Receipt } from '@/features/pos/types';
import { useAction } from '@/shared/api/useAction';
import { allocationStatusMeta, deliveryStateMeta, fulfillmentLabels, isCustomerPortalChannel, isStaffRemotePayosChannel, orderStateMeta, payDirectionLabels, paymentMethodLabels, paymentStatusMeta, payTxnStatusMeta, priceBasisMeta, saleChannelLabels, type OrderState } from '@/shared/domain/enums';
import { date, dateTime, formatThousands, money, num, parseThousands } from '@/shared/lib/format';
import { Alert, Button, Card, Chip, ConfirmDialog, DataTable, ErrorState, Field, InfoList, Input, LinkButton, Meter, PageHeader, PageLoading, StatusChip, type Column } from '@/shared/ui';
import { ordersApi } from '../api';
import { isCollectOnDelivery } from '../cod';
import { OrderProgress } from '../components/OrderProgress';
import { PaymentQrDialog, orderInfoFromDetail, pendingPayosFromOrder, type PayosQrInfo } from '../components/PaymentQrDialog';
import { useOrder } from '../hooks';
import type { OrderDeliveryView, OrderLineView } from '../types';

const NEXT_LABEL: Partial<Record<OrderState, string>> = { confirmed: 'Xác nhận đơn', preparing: 'Bắt đầu chuẩn bị', to_ship: 'Sẵn sàng giao', completed: 'Hoàn tất đơn' };

/** "Khay 0,5 kg" / "Khay 1 kg" → "0,5 kg" / "1 kg". */
function packWeightOnly(packLabel: string | null | undefined) {
  const t = (packLabel ?? '').trim();
  if (!t) return '—';
  const m = t.match(/(\d+[.,]?\d*)\s*(kg|g)\b/i);
  if (m) {
    const n = m[1].replace('.', ',');
    const unit = m[2].toLowerCase() === 'g' ? 'g' : 'kg';
    return `${n} ${unit}`;
  }
  return t.replace(/^khay\s+/i, '').trim() || t;
}

export default function OrderDetailPage() {
  const id = Number(useParams().id);
  const navigate = useNavigate();
  const { can } = useAuth();
  const { data: order, isLoading, error, refetch } = useOrder(id);
  const [cancelling, setCancelling] = useState(false);
  const [deliveryOpen, setDeliveryOpen] = useState(false);
  const [paymentOpen, setPaymentOpen] = useState(false);
  const [receipt, setReceipt] = useState<Receipt | null>(null);
  const [pickingOpen, setPickingOpen] = useState(false);
  const [pickingSlip, setPickingSlip] = useState<OrderPickingSlip | null>(null);
  const [deciding, setDeciding] = useState<'approved' | 'rejected' | null>(null);
  const [payosOpen, setPayosOpen] = useState(false);
  const [payosOverride, setPayosOverride] = useState<PayosQrInfo | null>(null);
  const [shippingFeeInput, setShippingFeeInput] = useState('');

  const needsOrderApproval = !!order && order.isOverLimit && !order.approvedBy && order.state !== 'cancelled' && order.state !== 'expired';
  const pendingApproval = useQuery({
    queryKey: ['approvals', 'pending-for-order', id],
    queryFn: ({ signal }) => approvalsApi.list({ status: 'pending', pageSize: 50 }, signal),
    enabled: can('approve') && needsOrderApproval,
    select: (page) => page.items.find((a) => a.refType === 'sales_order' && a.refId === id),
  });

  const transition = useAction((state: OrderState) => ordersApi.transition(id, state), { success: 'Đã cập nhật trạng thái đơn' });
  const cancel = useAction((reason: string) => ordersApi.cancel(id, reason), { success: 'Đã hủy đơn, hàng giữ đã được nhả', onDone: () => setCancelling(false) });
  const completeCounter = useAction(() => ordersApi.completeAtCounter(id), { success: 'Đã hoàn tất bàn giao tại quầy' });
  const printReceipt = useAction(() => ordersApi.receipt(id), { success: 'Đã tải biên lai', onDone: (r) => setReceipt(r) });
  const printPicking = useAction(() => pickingApi.orderSlip(id), {
    success: 'Đã tải phiếu soạn',
    onDone: (slip) => setPickingSlip(slip),
  });
  const decideApproval = useAction(
    (note: string) => approvalsApi.decide(pendingApproval.data!.id, { decision: deciding!, note }),
    {
      success: deciding === 'approved' ? 'Đã duyệt đơn vượt hạn mức' : 'Đã từ chối đơn vượt hạn mức',
      onDone: () => setDeciding(null),
    },
  );
  const refreshPayos = useAction(() => ordersApi.payosLink(id), {
    success: 'Đã lấy QR PayOS',
    onDone: (link) => {
      setPayosOverride({
        payosOrderCode: link.payosOrderCode,
        amount: link.amount,
        checkoutUrl: link.checkoutUrl,
        qrCode: link.qrCode,
        expiresAt: link.expiresAt,
      });
      setPayosOpen(true);
      void refetch();
    },
  });
  const simulatePayos = useAction(() => ordersApi.simulatePayosPaid(id), {
    success: 'Đã giả lập thanh toán — đơn được coi như khách đã trả',
    onDone: () => {
      setPayosOpen(false);
      setPayosOverride(null);
      void refetch();
    },
  });
  const sendShippingQuote = useAction(
    (fee: number) => ordersApi.sendShippingQuote(id, fee),
    {
      success: 'Đã gửi báo giá cước cho khách',
      onDone: () => {
        setShippingFeeInput('');
        void refetch();
      },
    },
  );

  if (isLoading) return <PageLoading />;
  if (error || !order) return <ErrorState error={error} onRetry={refetch} />;

  const orderedKhay = order.lines.reduce((s, l) => s + l.qtyKhay, 0);
  // Đợt "Trọn đơn" (checkout web) có items rỗng = đã xếp lịch cả đơn.
  const scheduledKhay = order.deliveries.filter((d) => d.state !== 'failed').reduce((s, d) => s + ((d.items ?? []).length === 0 ? orderedKhay : (d.items ?? []).reduce((a, i) => a + i.qtyKhay, 0)), 0);
  // Đã có phiếu nhận hàng về (TH gắn delivery, chưa hủy) → không tạo giao lại.
  const hasReceiveBack = (order.returns ?? []).some((r) => r.deliveryId != null && r.status !== 'rejected');
  const distanceKm = order.distanceKm ?? order.address?.distanceKm ?? null;
  const attemptLimit = maxDeliveryAttempts(distanceKm);
  const latestFailed = [...order.deliveries].filter((d) => d.state === 'failed').at(-1) ?? null;
  const latestFailedId = latestFailed?.id ?? null;
  // Nhà xe thất bại → chỉ nhận về; giao lại chỉ cho nhân viên tự giao trong ngưỡng km.
  const canDeliver =
    ['to_ship', 'partial'].includes(order.state)
    && scheduledKhay < orderedKhay
    && !hasReceiveBack
    && canRedeliverAfterFailure(latestFailed?.shipperType)
    && order.deliveries.length < attemptLimit;
  const hasActiveDelivery = order.deliveries.some((d) => d.state === 'ready' || d.state === 'going');
  const outstanding = order.total - order.paidAmount;
  // Inter 3 dòng 8: thu = orders|debt; chặn khi đang có link PayOS chờ thanh toán.
  const hasPendingPayos =
    order.payments.some((p) => p.method === 'payos' && p.status === 'pending')
    || (order.paymentMethod === 'payos' && order.paymentStatus === 'waiting');
  const payosInfo = pendingPayosFromOrder(order);
  // Chỉ kênh Sale từ xa (ĐT/Zalo/FB) — đơn Website khách tự thanh toán trên portal.
  const canShowPayosQr =
    isStaffRemotePayosChannel(order.channel)
    && hasPendingPayos
    && order.state !== 'cancelled'
    && order.state !== 'expired'
    && !!order.holdExpiresAt
    && Date.parse(order.holdExpiresAt) > Date.now();
  const canPay =
    (can('orders') || can('debt'))
    && order.state !== 'cancelled'
    && order.state !== 'expired'
    && order.state !== 'awaiting_shipping_quote'
    && order.state !== 'shipping_quoted'
    && outstanding > 0
    && !(order.paymentMethod === 'credit_net' && order.state === 'pending')
    && !hasPendingPayos;
  const canReturn = ['delivered', 'completed', 'partial'].includes(order.state);
  const canCompleteCounter =
    order.fulfillmentMethod === 'pickup'
    && order.state !== 'completed'
    && order.state !== 'cancelled'
    && order.state !== 'expired'
    && order.state !== 'pending'
    && order.paymentStatus === 'paid';
  // Đơn khách portal: không sửa khi đang chờ PayOS / sau khi đã chốt trên web.
  const canEdit =
    !isCustomerPortalChannel(order.channel)
    && ['pending', 'confirmed'].includes(order.state)
    && !['paid', 'partial'].includes(order.paymentStatus);
  const staffNextStates = order.nextStates.filter(
    (state) => !(state === 'confirmed' && isCustomerPortalChannel(order.channel) && hasPendingPayos),
  );
  const canPrintReceipt = order.paymentStatus === 'paid';
  const canPrintPicking =
    order.state !== 'cancelled'
    && order.state !== 'expired'
    && order.state !== 'pending'
    && order.state !== 'awaiting_shipping_quote'
    && order.state !== 'shipping_quoted'
    && (order.allocationStatus === 'full' || order.allocationStatus === 'held');
  const collectOnDelivery = isCollectOnDelivery(order.paymentMethod, order.fulfillmentMethod);
  const waitingForPrepare = order.state === 'confirmed' && !order.nextStates.includes('preparing');
  const prepareBlockReason =
    !collectOnDelivery && order.paymentStatus !== 'paid'
      ? 'Cần thanh toán đủ trước khi chuẩn bị hàng.'
      : order.allocationStatus !== 'full'
        ? 'Chưa phân bổ đủ hàng — không thể chuẩn bị.'
        : null;
  const showCodHint =
    collectOnDelivery
    && order.paymentStatus !== 'paid'
    && !['cancelled', 'expired', 'completed'].includes(order.state)
    && outstanding > 0;
  const canSendShippingQuote =
    can('orders')
    && (order.state === 'awaiting_shipping_quote' || order.state === 'shipping_quoted');
  const shippingFeeValue = shippingFeeInput.trim() === '' ? null : Number(parseThousands(shippingFeeInput));
  const shippingFeeValid =
    shippingFeeValue != null
    && Number.isFinite(shippingFeeValue)
    && shippingFeeValue >= 0;

  const lineColumns: Column<OrderLineView>[] = [
    {
      key: 'product',
      header: 'Sản phẩm',
      cell: (l) => (
        <div className="min-w-0">
          <div className="font-medium leading-snug">{l.productName}</div>
          <div className="num text-ink-faint">{l.sku} · {l.packLabel}</div>
          <div className="mt-0.5 text-micro text-ink-faint xl:hidden">
            Đã giao {num(l.deliveredKhay)}
            {l.unitCost != null || l.finalUnitCost != null
              ? ` · Vốn ${l.finalUnitCost != null ? money(l.finalUnitCost) : money(l.unitCost!)}`
              : ''}
          </div>
        </div>
      ),
    },
    {
      key: 'qty',
      header: 'SL',
      align: 'right',
      width: '88px',
      cell: (l) => (
        <div className="text-right">
          <div className="num whitespace-nowrap">{num(l.qty)} Khay</div>
          <div className="num text-micro text-ink-faint whitespace-nowrap">{packWeightOnly(l.packLabel)}</div>
        </div>
      ),
    },
    {
      key: 'shipped',
      header: 'Đã giao',
      align: 'right',
      width: '72px',
      hideBelow: 'xl',
      cell: (l) => <span className="num">{num(l.deliveredKhay)}</span>,
    },
    {
      key: 'price',
      header: 'Giá bán',
      align: 'right',
      width: '104px',
      cell: (l) => <span className="num whitespace-nowrap">{money(l.unitPrice)}</span>,
    },
    {
      key: 'cogs',
      header: 'Vốn',
      align: 'right',
      width: '104px',
      hideBelow: 'xl',
      cell: (l) => (
        <div className="text-right" title="Vốn tạm (xuất) / vốn chốt (khóa sổ)">
          <div className="num text-ink-muted whitespace-nowrap">{l.unitCost == null ? '—' : money(l.unitCost)}</div>
          <div className={`num text-micro whitespace-nowrap ${l.finalUnitCost != null ? 'text-ink' : 'text-ink-faint'}`}>
            {l.finalUnitCost == null ? 'chưa chốt' : money(l.finalUnitCost)}
          </div>
        </div>
      ),
    },
    {
      key: 'basis',
      header: 'Nguồn giá',
      width: '110px',
      hideBelow: 'xl',
      cell: (l) => <StatusChip meta={priceBasisMeta} value={l.priceBasis} />,
    },
    {
      key: 'total',
      header: 'Thành tiền',
      align: 'right',
      width: '112px',
      cell: (l) => <span className="num font-medium whitespace-nowrap">{money(l.lineTotal)}</span>,
    },
  ];
  const deliveryColumns: Column<OrderDeliveryView>[] = [
    {
      key: 'leg',
      header: 'Giao hàng',
      cell: (d) => {
        const qty = d.items?.length ? d.items.reduce((s, i) => s + i.qtyKhay, 0) : orderedKhay;
        return (
          <div className="min-w-0">
            <div className="font-medium">{d.legLabel ?? 'Trọn đơn'}</div>
            <div className="num text-ink-faint">{d.code}</div>
            <div className="text-micro text-ink-faint">{num(qty)} Khay · {fulfillmentLabels[d.fulfillmentMethod] ?? d.fulfillmentMethod}</div>
          </div>
        );
      },
    },
    {
      key: 'shipper',
      header: 'Người giao',
      cell: (d) => {
        const name = d.recipientName ?? order.recipientName;
        const phone = d.recipientPhone ?? order.recipientPhone;
        return (
          <div className="min-w-0 max-w-[160px]">
            {d.shipperName ? (
              <>
                <div className="leading-snug">{d.shipperName}</div>
                <div className="text-micro text-ink-faint">
                  {d.shipperType === 'carrier' ? 'Nhà xe' : d.shipperType === 'staff' ? 'Nhân viên' : null}
                </div>
              </>
            ) : (
              <span className="text-ink-faint">—</span>
            )}
            <div className="mt-0.5 text-micro text-ink-muted xl:hidden">
              {name ?? '—'}
              {phone ? ` · ${phone}` : ''}
            </div>
          </div>
        );
      },
    },
    {
      key: 'recipient',
      header: 'Người nhận',
      hideBelow: 'xl',
      cell: (d) => (
        <div className="min-w-0">
          <div>{d.recipientName ?? order.recipientName ?? '—'}</div>
          {(d.recipientPhone ?? order.recipientPhone) && (
            <a href={`tel:${d.recipientPhone ?? order.recipientPhone}`} className="text-primary hover:underline">
              {d.recipientPhone ?? order.recipientPhone}
            </a>
          )}
        </div>
      ),
    },
    {
      key: 'when',
      header: 'Lịch giao',
      cell: (d) => (
        <div className="text-small">
          <div className="whitespace-nowrap">{date(d.scheduledDate)}</div>
          {d.timeWindow && <div className="text-micro text-ink-faint whitespace-nowrap">{d.timeWindow}</div>}
        </div>
      ),
    },
    {
      key: 'state',
      header: 'Trạng thái',
      cell: (d) => {
        const reason = d.failureReason ? failureReasonLabels[d.failureReason] : null;
        const text = [reason, d.note].filter(Boolean).join(' — ');
        return (
          <div className="min-w-0 max-w-[180px]">
            <StatusChip meta={deliveryStateMeta} value={d.state} />
            {text ? <div className={`mt-0.5 text-micro leading-snug ${d.state === 'failed' ? 'text-coral' : 'text-ink-muted'}`}>{text}</div> : null}
            {d.actualCost != null && <div className="text-micro text-ink-faint">Chi phí: {money(d.actualCost)}</div>}
            {d.redeliveryFee != null && d.redeliveryFee > 0 && (
              <div className="text-micro text-ink-faint">Phí giao lại: {money(d.redeliveryFee)}</div>
            )}
          </div>
        );
      },
    },
    {
      key: 'actions',
      header: '',
      align: 'right',
      cell: (d) => (
        <DeliveryStateActions
          delivery={d}
          orderState={order.state}
          receiveBackSuperseded={
            d.state === 'failed'
            && (hasActiveDelivery || (latestFailedId != null && d.id !== latestFailedId))
          }
          codCollect={{
            paymentMethod: order.paymentMethod,
            fulfillmentMethod: order.fulfillmentMethod,
            paymentStatus: order.paymentStatus,
            outstanding,
            customerId: order.customerId,
            customerName: order.customerName,
            orderId: order.id,
            orderCode: order.code,
          }}
        />
      ),
    },
  ];

  return (
    <>
      <PageHeader
        breadcrumb={<><Link to="/orders" className="hover:underline">Đơn hàng</Link> / {order.code}</>}
        title={
          <span className="flex flex-wrap items-center gap-2">
            <span className="font-mono">{order.code}</span>
            <StatusChip meta={orderStateMeta} value={order.state} />
            <StatusChip meta={paymentStatusMeta} value={order.paymentStatus} />
            {order.state !== 'cancelled' && order.state !== 'expired' && <StatusChip meta={allocationStatusMeta} value={order.allocationStatus} />}
          </span>
        }
        actions={
          <>
            {canEdit && <LinkButton to={`/orders/${order.id}/edit`} icon={<Pencil size={14} />}>Sửa</LinkButton>}
            {canShowPayosQr && (
              <Button
                variant="primary"
                icon={<QrCode size={14} />}
                loading={refreshPayos.isPending}
                onClick={() => {
                  if (payosInfo?.checkoutUrl || payosInfo?.qrCode) {
                    setPayosOverride(null);
                    setPayosOpen(true);
                  } else {
                    refreshPayos.mutate();
                  }
                }}
              >
                Hiện QR thanh toán
              </Button>
            )}
            {canPrintReceipt && (
              <Button icon={<Printer size={14} />} loading={printReceipt.isPending} onClick={() => printReceipt.mutate()}>
                In biên lai
              </Button>
            )}
            {canPrintPicking && (
              <Button
                icon={<ClipboardList size={14} />}
                loading={printPicking.isPending}
                onClick={() => {
                  setPickingSlip(null);
                  setPickingOpen(true);
                  printPicking.mutate();
                }}
              >
                In phiếu soạn
              </Button>
            )}
            {order.canCancel && <Button variant="danger" icon={<XCircle size={14} />} onClick={() => setCancelling(true)}>Hủy đơn</Button>}
            {canReturn && <LinkButton to={`/returns?orderId=${order.id}`} icon={<RotateCcw size={14} />}>Trả hàng</LinkButton>}
            {canPay && <Button icon={<CreditCard size={14} />} onClick={() => setPaymentOpen(true)}>Ghi nhận thanh toán</Button>}
            {canDeliver && (
              <Button variant="primary" icon={<Truck size={14} />} onClick={() => setDeliveryOpen(true)}>
                {latestFailed ? 'Giao lại' : 'Tạo giao hàng'}
              </Button>
            )}
            {canCompleteCounter && (
              <Button variant="primary" icon={<CheckCircle2 size={14} />} loading={completeCounter.isPending} onClick={() => completeCounter.mutate()}>
                Hoàn tất quầy
              </Button>
            )}
            {staffNextStates.map((state) => (
              <Button key={state} variant="primary" loading={transition.isPending} onClick={() => transition.mutate(state)}>{NEXT_LABEL[state] ?? state}</Button>
            ))}
          </>
        }
      />
      {needsOrderApproval && (
        <div className="mb-4">
          <Alert tone="danger" title={`Vượt hạn mức ${money(order.overLimitAmount)}, đơn đang chờ duyệt`}>
            Chưa giữ hàng cho đến khi được duyệt.
            {can('approve') && pendingApproval.data ? (
              <span className="ml-2 inline-flex flex-wrap gap-2">
                <Button variant="primary" onClick={() => setDeciding('approved')}>Duyệt</Button>
                <Button variant="danger" onClick={() => setDeciding('rejected')}>Từ chối</Button>
              </span>
            ) : can('approve') ? (
              <>{' '}<Link to="/approvals" className="font-semibold underline">Đi tới Phê duyệt</Link></>
            ) : null}
          </Alert>
        </div>
      )}
      {waitingForPrepare && prepareBlockReason && (
        <div className="mb-4">
          <Alert tone="warning" title="Chưa thể chuyển sang Chuẩn bị">
            {prepareBlockReason} {!collectOnDelivery && order.paymentStatus !== 'paid' && canPay && 'Hãy ghi nhận thanh toán đủ trước.'}
          </Alert>
        </div>
      )}
      {showCodHint && (
        <div className="mb-4">
          <Alert tone="info" title="Đơn COD — thu tiền khi giao">
            Có thể chuẩn bị và giao khi chưa thu. Ghi nhận thanh toán đủ trước khi xác nhận Đã giao.
          </Alert>
        </div>
      )}
      {canShowPayosQr && (
        <div className="mb-4">
          <Alert tone="info" title="Đang chờ khách thanh toán PayOS">
            Gửi QR / link cho khách qua Zalo hoặc Facebook. Hạn giữ hàng:{' '}
            <span className="font-semibold">{order.holdExpiresAt ? dateTime(order.holdExpiresAt) : '—'}</span>.
            {!(payosInfo?.checkoutUrl || payosInfo?.qrCode) ? (
              <>
                {' '}
                <button type="button" className="font-semibold underline" onClick={() => refreshPayos.mutate()}>
                  Lấy lại QR
                </button>
              </>
            ) : null}
          </Alert>
        </div>
      )}
      {isCustomerPortalChannel(order.channel) && hasPendingPayos && order.state !== 'cancelled' && order.state !== 'expired' && (
        <div className="mb-4">
          <Alert tone="info" title="Đang chờ khách thanh toán trên website">
            Khách tự thanh toán PayOS sau khi đồng ý cước / đặt đơn. Hạn giữ hàng:{' '}
            <span className="font-semibold">{order.holdExpiresAt ? dateTime(order.holdExpiresAt) : '—'}</span>.
          </Alert>
        </div>
      )}
      {canSendShippingQuote && (
        <div className="mb-4">
          <Card title={order.state === 'shipping_quoted' ? 'Gửi lại báo giá cước nhà xe' : 'Báo giá cước nhà xe'}>
            <form
              className="grid items-end gap-3 sm:grid-cols-[minmax(0,240px)_minmax(0,1fr)_auto]"
              onSubmit={(event) => {
                event.preventDefault();
                if (shippingFeeValid && shippingFeeValue != null) sendShippingQuote.mutate(shippingFeeValue);
              }}
            >
              <Field
                label="Phí giao hàng (₫)"
                required
                error={shippingFeeInput !== '' && !shippingFeeValid ? 'Phí giao hàng phải từ 0 ₫' : undefined}
              >
                <Input
                  type="text"
                  inputMode="numeric"
                  autoComplete="off"
                  className="text-right"
                  placeholder={formatThousands(String(order.shippingFee || 0)) || '0'}
                  value={formatThousands(shippingFeeInput)}
                  disabled={sendShippingQuote.isPending}
                  onChange={(event) => setShippingFeeInput(parseThousands(event.target.value))}
                />
              </Field>
              <div className="rounded-md border border-line bg-field px-3 py-2 text-small">
                <div className="flex justify-between gap-4 text-ink-muted">
                  <span>Tiền hàng</span>
                  <span className="num">{money(order.subtotal)}</span>
                </div>
                <div className="mt-1 flex justify-between gap-4 font-semibold text-ink">
                  <span>Tổng sau báo giá</span>
                  <span className="num">{money(order.subtotal + (shippingFeeValid ? (shippingFeeValue ?? 0) : 0))}</span>
                </div>
                {order.state === 'shipping_quoted' && order.shippingQuoteExpiresAt && (
                  <div className="mt-1 text-ink-faint">Báo giá hiện tại hết hạn: {dateTime(order.shippingQuoteExpiresAt)}</div>
                )}
              </div>
              <Button
                type="submit"
                variant="primary"
                loading={sendShippingQuote.isPending}
                disabled={!shippingFeeValid}
              >
                Gửi báo giá
              </Button>
            </form>
          </Card>
        </div>
      )}
      <OrderProgress state={order.state} />

      <div className="grid items-start gap-4 xl:grid-cols-[minmax(0,1fr)_300px]">
        <div className="min-w-0 space-y-4">
          <Card title="Chi tiết đơn hàng" flush>
            <DataTable columns={lineColumns} rows={order.lines} rowKey={(l) => l.id} />
            {/* Tổng ngoài <table>: tránh colSpan lệch vì cột hideBelow vẫn có trong DOM. */}
            <div className="space-y-1 border-t border-line px-3 py-2.5 text-small">
              {([['Tạm tính', order.subtotal], ['Chiết khấu', order.discountTotal ? -order.discountTotal : 0], ['Phí giao', order.shippingFee]] as const).map(([label, value]) => (
                <div key={label} className="flex items-center justify-end gap-6 text-ink-muted">
                  <span>{label}</span>
                  <span className="num w-[7.5rem] text-right">{money(value)}</span>
                </div>
              ))}
              <div className="flex items-center justify-end gap-6 border-t border-line pt-2 text-h2 text-ink">
                <span>Tổng cộng</span>
                <span className="tabular-nums w-[7.5rem] text-right">{money(order.total)}</span>
              </div>
            </div>
          </Card>
          <Card title="Giao hàng" flush>
            <DataTable columns={deliveryColumns} rows={order.deliveries} rowKey={(d) => d.id} emptyText="Chưa tạo giao hàng (một lần, trọn đơn)" />
          </Card>
          <Card title="Thanh toán / hoàn tiền" flush actions={<span className="text-small text-ink-muted">Đã thu <span className="num text-ink">{money(order.paidAmount)}</span> / {money(order.total)}</span>}>
            {order.payments.length === 0 ? (
              <p className="p-4 text-center text-ink-muted">Chưa có giao dịch thanh toán</p>
            ) : (
              <ul>
                {order.payments.map((p) => (
                  <li key={p.id} className="flex flex-wrap items-center justify-between gap-2 border-t border-line px-4 py-2 first:border-t-0">
                    <span className="min-w-0">
                      <span className="num">{p.code}</span> · {paymentMethodLabels[p.method]}
                      {p.paidAt ? ` · ${dateTime(p.paidAt)}` : ''}
                      {p.note ? <span className="mt-0.5 block text-small text-ink-faint">{p.note}</span> : null}
                    </span>
                    <span className="flex flex-wrap items-center gap-2">
                      <StatusChip meta={payTxnStatusMeta} value={p.status} />
                      <Chip tone={p.direction === 'in' ? 'green' : 'amber'}>{payDirectionLabels[p.direction]}</Chip>
                      <span className="num font-medium">{money(p.amount)}</span>
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>

        <aside className="space-y-4">
          <Card title="Khách hàng" actions={order.customer && <button type="button" className="text-small text-primary hover:underline" onClick={() => navigate(`/customers/${order.customer!.id}`)}>Xem hồ sơ</button>}>
            <InfoList items={[
              ['Tên', order.customerName],
              ['Điện thoại', order.customer?.phone],
              ...(order.recipientName || order.recipientPhone
                ? ([
                    ['Người nhận', order.recipientName],
                    [
                      'SĐT nhận',
                      order.recipientPhone ? (
                        <a href={`tel:${order.recipientPhone}`} className="text-primary hover:underline">
                          {order.recipientPhone}
                        </a>
                      ) : null,
                    ],
                  ] as [string, ReactNode][])
                : []),
              ['Kênh', order.channel ? saleChannelLabels[order.channel] : null],
              ['Thanh toán', paymentMethodLabels[order.paymentMethod]],
              ...(order.paymentTermDays ? ([['Kỳ hạn', `NET ${order.paymentTermDays} ngày`]] as [string, ReactNode][]) : []),
            ]} />
            {order.customer?.customerType === 'b2b' && (
              <div className="mt-3 border-t border-line pt-3">
                <div className="mb-1.5 flex justify-between text-small"><span className="text-ink-muted">Nợ / hạn mức</span><span className="num">{money(order.customer.currentDebt)} / {money(order.customer.creditLimit)}</span></div>
                <Meter value={order.customer.currentDebt} max={order.customer.creditLimit} label="Tỷ lệ sử dụng hạn mức" />
              </div>
            )}
          </Card>
          <Card title="Giao nhận">
            <InfoList items={[
              ['Hình thức', fulfillmentLabels[order.fulfillmentMethod]],
              ['Khoảng cách', (order.distanceKm ?? order.address?.distanceKm) != null
                ? `${order.distanceKm ?? order.address?.distanceKm} km${order.distanceEstimated ? ' (ước tính)' : ''}`
                : null],
              ...(order.shippingFeeWaived
                ? ([['Miễn phí (cửa hàng chịu)', money(order.shippingFeeWaived)]] as [string, string][])
                : []),
            ]} />
            {(order.shipAddressText || order.address) && (
              <p className="mt-2 border-t border-line pt-2 text-ink-muted">
                {order.shipAddressText
                  ?? [order.address?.line1, order.address?.ward, order.address?.province || order.address?.district].filter(Boolean).join(', ')}
              </p>
            )}
          </Card>
          {order.note && <Card title="Ghi chú"><p className="text-ink-muted">{order.note}</p></Card>}
          <Card title="Dòng thời gian">
            {(order.events ?? []).length === 0 ? (
              <p className="text-ink-muted">Chưa có sự kiện</p>
            ) : (
              <ol className="space-y-3">
                {order.events.map((e, i) => (
                  <li key={e.id} className="relative pl-5">
                    <span className={`absolute left-0 top-1 h-2 w-2 rounded-full ${i === 0 ? 'bg-primary' : 'bg-field'}`} aria-hidden />
                    {i < order.events.length - 1 && <span className="absolute left-[3px] top-3 h-full w-px bg-line" aria-hidden />}
                    <div>{e.description}</div>
                    <div className="text-small text-ink-faint">{dateTime(e.createdAt)}{e.actorName ? ` · ${e.actorName}` : ''}</div>
                  </li>
                ))}
              </ol>
            )}
          </Card>
        </aside>
      </div>

      <ConfirmDialog
        open={cancelling}
        danger
        title={`Hủy đơn ${order.code}?`}
        message={
          order.paymentStatus === 'paid' || order.paymentStatus === 'partial'
            ? 'Hàng đang giữ sẽ được nhả. Đơn đã thu tiền sẽ chuyển sang Chờ hoàn tiền.'
            : order.paymentStatus === 'deposited'
              ? 'Hàng đang giữ sẽ trả kho để bán lại. Tiền cọc khách đã trả sẽ không hoàn (mất cọc). Lý do hủy là bắt buộc.'
              : 'Hàng đang giữ sẽ được nhả. Lý do hủy là bắt buộc.'
        }
        withNote
        noteRequired
        noteLabel="Lý do hủy"
        confirmLabel={order.paymentStatus === 'deposited' ? 'Hủy và giữ cọc' : 'Hủy đơn'}
        loading={cancel.isPending}
        onConfirm={(reason) => cancel.mutate(reason)}
        onClose={() => setCancelling(false)}
      />
      <ConfirmDialog
        open={deciding != null}
        danger={deciding === 'rejected'}
        title={deciding === 'approved' ? `Duyệt đơn ${order.code}?` : `Từ chối đơn ${order.code}?`}
        message={deciding === 'approved' ? 'Đơn vượt hạn mức sẽ được duyệt và giữ hàng (nếu còn đủ).' : 'Đơn sẽ bị từ chối / hủy theo quy trình phê duyệt.'}
        withNote
        noteLabel="Ghi chú"
        confirmLabel={deciding === 'approved' ? 'Duyệt' : 'Từ chối'}
        loading={decideApproval.isPending}
        onConfirm={(note) => decideApproval.mutate(note)}
        onClose={() => setDeciding(null)}
      />
      <DeliveryFormModal open={deliveryOpen} onClose={() => setDeliveryOpen(false)} order={{ id: order.id, code: order.code, fulfillmentMethod: order.fulfillmentMethod, shipAddressId: order.shipAddressId, inRadius: order.address?.inDeliveryRadius ?? false, distanceKm: order.address?.distanceKm ?? null, legCount: order.deliveries.filter((d) => d.state !== 'failed').length, lines: order.lines.map((l) => ({ id: l.id, label: `${l.productName} · ${l.packLabel}`, qtyKhay: l.qtyKhay })), deliveries: order.deliveries }} />
      <PaymentFormModal
        open={paymentOpen}
        onClose={() => setPaymentOpen(false)}
        customerId={order.customerId}
        customerName={order.customerName}
        order={{ id: order.id, code: order.code, outstanding }}
        fulfillmentMethod={order.fulfillmentMethod}
        defaultMethod={
          order.fulfillmentMethod === 'pickup'
            ? (order.paymentMethod === 'bank_transfer' ? 'bank_transfer' : 'cash')
            : 'bank_transfer'
        }
      />
      <ReceiptDialog receipt={receipt} onClose={() => setReceipt(null)} />
      <PickingSlipDialog
        open={pickingOpen}
        slip={pickingSlip}
        loading={printPicking.isPending}
        error={printPicking.error}
        onClose={() => {
          setPickingOpen(false);
          setPickingSlip(null);
        }}
        onRetry={() => printPicking.mutate()}
      />
      <PaymentQrDialog
        open={payosOpen}
        orderCode={order.code}
        orderInfo={orderInfoFromDetail(order)}
        payos={payosOverride ?? payosInfo}
        simulating={simulatePayos.isPending}
        onSimulatePaid={() => simulatePayos.mutate()}
        onClose={() => {
          setPayosOpen(false);
          setPayosOverride(null);
        }}
      />
    </>
  );
}
