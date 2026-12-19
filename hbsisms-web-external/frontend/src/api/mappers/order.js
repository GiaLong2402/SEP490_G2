import { orderUiStatus } from '@/constants/orderStatus'
import { formatAddress } from '@/utils/address'
import { checkDto } from './checkDto'

/** Field giao diện bắt buộc cần (API_CONTRACT.md § 2) */
const REQUIRED = ['id', 'code', 'state', 'paymentStatus', 'fulfillmentMethod', 'total', 'placedAt', 'canCancel', 'lines']
const REQUIRED_LINE = ['productName', 'qtyKhay', 'unitPrice', 'lineTotal']

const num = (v) => (v == null ? 0 : Number(v))

/** Snapshot nhà xe / điểm nhận từ deliveries; fallback parse lịch sử nếu API thiếu field. */
function resolveCarrierPickup(dto) {
  const d = [...(dto.deliveries || [])]
    .reverse()
    .find(
      (x) =>
        x?.shipperName
        || x?.pickupStopName
        || String(x?.shipperType || '').toLowerCase() === 'carrier',
    )
  if (d && (d.shipperName || d.pickupStopName || String(d.shipperType || '').toLowerCase() === 'carrier')) {
    return {
      shipperType: d.shipperType == null ? 'carrier' : String(d.shipperType).toLowerCase(),
      shipperName: d.shipperName || null,
      carrierPhone: d.carrierPhone || null,
      driverName: d.driverName || null,
      driverPhone: d.driverPhone || null,
      driverLicensePlate: d.driverLicensePlate || null,
      pickupStopName: d.pickupStopName || null,
      pickupStopAddressText: d.pickupStopAddressText || null,
      pickupStopDistanceKm:
        d.pickupStopDistanceKm == null ? null : Number(d.pickupStopDistanceKm),
      state: d.state == null ? null : String(d.state).toUpperCase(),
    }
  }
  const ev = [...(dto.events || [])].find((e) => /Nhà xe/i.test(String(e?.description || '')))
  if (!ev) return null
  const m = String(ev.description).match(/Nhà xe\s*[·\-]\s*(.+?)\s*$/i)
  return {
    shipperType: 'carrier',
    shipperName: m ? m[1].trim() : 'Nhà xe',
    carrierPhone: null,
    driverName: null,
    driverPhone: null,
    driverLicensePlate: null,
    pickupStopName: null,
    pickupStopAddressText: null,
    pickupStopDistanceKm: null,
    state: null,
  }
}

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
  const delivery = dto.deliveries?.[0] || null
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
    ),
    isPaid: paymentStatus === 'PAID',
    isDeposited: paymentStatus === 'DEPOSITED',
    isPreorder: Boolean(dto.isPreorder),
    depositAmount: num(dto.depositAmount),
    depositPercent: num(dto.depositPercent),
    depositDueAt: dto.depositDueAt || null,
    canCancel: Boolean(dto.canCancel),
    /** Lý do hủy / hết hạn — chỉ có khi đơn đã hủy. */
    cancelReason: dto.cancelReason || '',
    /** NONE | FORFEIT | REFUND — khi hủy đơn đã cọc (theo duyệt lệnh SX). */
    depositCancelOutcome: String(dto.depositCancelOutcome || 'NONE').toUpperCase(),
    canConfirmReceived: Boolean(dto.canConfirmReceived),
    isDelivery,
    fulfillmentMethod,
    subtotal: num(dto.subtotal),
    shippingFee: num(dto.shippingFee),
    shippingFeeReference: num(dto.shippingFeeReference ?? dto.shippingFee),
    shippingPayOnDelivery: Boolean(dto.shippingPayOnDelivery),
    distanceKm: dto.distanceKm == null ? null : Number(dto.distanceKm),
    distanceEstimated: Boolean(dto.distanceEstimated),
    discount: num(dto.discountTotal),
    total: num(dto.total),
    paidAmount: num(dto.paidAmount),
    holdExpiresAt: dto.holdExpiresAt || dto.depositDueAt || null,
    note: dto.note || '',
    receiver: {
      name: dto.address?.recipientName || dto.customer?.name || dto.customerName || '',
      phone: dto.address?.phone || dto.customer?.phone || '',
      address: isDelivery ? formatAddress(dto.address) : '',
    },
    schedule: delivery
      ? { date: delivery.scheduledDate || null, timeWindow: delivery.timeWindow || '' }
      : { date: null, timeWindow: '' },
    /** Điểm nhận nhà xe — chỉ có sau khi cửa hàng bắt đầu gửi. */
    carrierPickup: resolveCarrierPickup(dto),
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
