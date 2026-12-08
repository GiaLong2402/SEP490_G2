import { orderUiStatus } from '@/constants/orderStatus'
import { formatAddress } from '@/utils/address'
import { checkDto } from './checkDto'

/** Field giao diện bắt buộc cần (API_CONTRACT.md § 2) */
const REQUIRED = ['id', 'code', 'state', 'paymentStatus', 'fulfillmentMethod', 'total', 'placedAt', 'canCancel', 'lines']
const REQUIRED_LINE = ['productName', 'qtyKhay', 'unitPrice', 'lineTotal']

const num = (v) => (v == null ? 0 : Number(v))

/**
 * OrderDetailResponse / OrderListItemResponse (backend) → đơn dùng trên giao diện.
 * Field nào backend chưa trả thì để mặc định, trang không bị vỡ.
 */
export function fromOrderDto(dto) {
  checkDto(dto, REQUIRED, 'Order (OrderDetailResponse)', '2. Đơn hàng')
  if (dto?.lines?.[0]) checkDto(dto.lines[0], REQUIRED_LINE, 'Order.lines[]', '2. Đơn hàng')
  const state = dto.state == null ? dto.state : String(dto.state).toUpperCase()
  const paymentStatus = dto.paymentStatus == null ? dto.paymentStatus : String(dto.paymentStatus).toUpperCase()
  const fulfillmentMethod =
    dto.fulfillmentMethod == null ? dto.fulfillmentMethod : String(dto.fulfillmentMethod).toUpperCase()
  const isDelivery = fulfillmentMethod !== 'PICKUP'
  const deliveries = dto.deliveries || []
  const delivery = deliveries[0] || null
  const deliveryStates = deliveries.map((d) => String(d.state || '').toUpperCase())
  // Có fail và chưa có chuyến giao lại (READY/GOING) → khách thấy «Giao thất bại».
  const deliveryFailedOpen =
    deliveryStates.includes('FAILED')
    && !deliveryStates.includes('READY')
    && !deliveryStates.includes('GOING')
  const latestFailed = [...deliveries].reverse().find((d) => String(d.state || '').toUpperCase() === 'FAILED')
  const payment = [...(dto.payments || [])].reverse().find((p) => String(p.direction || '').toUpperCase() !== 'OUT') || null

  return {
    id: dto.id,
    code: dto.code,
    displayCode: `#${dto.code}`,
    placedAt: dto.placedAt || dto.createdAt || null,
    state,
    paymentStatus,
    uiStatus: orderUiStatus(
      state,
      paymentStatus,
      dto.holdExpiresAt || null,
      (dto.events || []).some((e) => String(e.eventType || '').toLowerCase() === 'expired'),
      deliveryFailedOpen,
    ),
    deliveryFailedOpen,
    failureReason: latestFailed?.failureReason
      ? String(latestFailed.failureReason).toUpperCase()
      : null,
    isPaid: paymentStatus === 'PAID',
    isDeposited: paymentStatus === 'DEPOSITED',
    isPreorder: Boolean(dto.isPreorder),
    depositAmount: num(dto.depositAmount),
    depositPercent: num(dto.depositPercent),
    depositDueAt: dto.depositDueAt || null,
    canCancel: Boolean(dto.canCancel),
    isDelivery,
    fulfillmentMethod,
    subtotal: num(dto.subtotal),
    shippingFee: num(dto.shippingFee),
    discount: num(dto.discountTotal),
    total: num(dto.total),
    paidAmount: num(dto.paidAmount),
    holdExpiresAt: dto.holdExpiresAt || dto.depositDueAt || null,
    shippingQuoteExpiresAt: dto.shippingQuoteExpiresAt || null,
    deliveryHandler: dto.deliveryHandler
      ? String(dto.deliveryHandler).toUpperCase()
      : null,
    requiresShippingQuoteAccept: Boolean(dto.requiresShippingQuoteAccept),
    note: dto.note || '',
    receiver: {
      name: dto.address?.recipientName || dto.customer?.name || dto.customerName || '',
      phone: dto.address?.phone || dto.customer?.phone || '',
      address: isDelivery ? formatAddress(dto.address) : '',
    },
    schedule: delivery
      ? { date: delivery.scheduledDate || null, timeWindow: delivery.timeWindow || '' }
      : { date: null, timeWindow: '' },
    lines: (dto.lines || []).map((l) => ({
      id: l.id,
      variantId: l.variantId,
      name: l.productName || l.sku || 'Sản phẩm',
      packLabel: l.packLabel || '',
      qty: l.qtyKhay ?? l.qty ?? 0,
      unitPrice: num(l.unitPrice),
      lineTotal: num(l.lineTotal),
      imageUrl: l.imageUrl || '/images/demo-products/product-tom-su.png',
    })),
    events: [...(dto.events || [])]
      .sort((a, b) => new Date(b.createdAt) - new Date(a.createdAt))
      .map((e) => ({ id: e.id, at: e.createdAt, title: e.description || e.eventType })),
    payment: payment
      ? {
          method: payment.method == null ? payment.method : String(payment.method).toUpperCase(),
          status: payment.status == null ? payment.status : String(payment.status).toUpperCase(),
          paidAt: payment.paidAt || null,
          checkoutUrl: payment.checkoutUrl || null,
          payosOrderCode: payment.payosOrderCode ?? null,
        }
      : null,
  }
}
