import type { Customer, CustomerAddress, Delivery, ID, OrderEvent, Payment, SalesOrder, SalesOrderLine, SalesReturn } from '@/shared/domain/entities';
import type { FulfillmentMethod, OrderState, OrderType, PaymentMethod, SaleChannel } from '@/shared/domain/enums';
import type { PricingLineInput } from '@/features/pricing';

export interface OrderListItem extends SalesOrder {
  customerName: string | null;
  customerType: Customer['customerType'] | null;
  paidAmount?: number;
  /** Σ hoàn SUCCESS — cùng nguồn với báo cáo. */
  refundedAmount?: number;
  /** total − hoàn; đơn refunded = IN − REFUND. */
  recognizedRevenue?: number;
}

/** Đơn hủy / hết hạn — BE đã trả DT = tiền giữ lại, vốn 0, lãi = DT (không scale lại). */
export function isVoidedOrder(o: Pick<OrderListItem, 'state'>): boolean {
  return o.state === 'cancelled' || o.state === 'expired';
}

/** Lãi chỉ ghi nhận khi đơn hoàn tất hoặc đã hủy (giữ tiền) — cùng điều kiện với báo cáo. */
export function isProfitRecognized(o: Pick<OrderListItem, 'state'>): boolean {
  return o.state === 'completed' || isVoidedOrder(o);
}

export function listRecognizedRevenue(o: OrderListItem): number {
  if (typeof o.recognizedRevenue === 'number') return o.recognizedRevenue;
  if (isVoidedOrder(o)) {
    if (o.paymentStatus === 'refund_pending') return 0;
    return Math.max(0, (o.paidAmount ?? 0) - (o.refundedAmount ?? 0));
  }
  if (o.paymentStatus === 'refunded') return Math.max(0, o.paidAmount ?? 0);
  return o.total;
}

export function listRecognizedGross(o: OrderListItem): number {
  if (isVoidedOrder(o)) return listRecognizedRevenue(o);
  const total = o.total ?? 0;
  const revenue = listRecognizedRevenue(o);
  const gross = o.grossProfit ?? 0;
  if (total <= 0) return 0;
  if (revenue >= total - 0.5) return gross;
  return Math.round((gross * revenue) / total);
}

/** Vốn đã scale theo doanh thu nhận diện (cùng báo cáo). */
export function listRecognizedCogs(o: OrderListItem): number {
  if (isVoidedOrder(o)) return 0;
  const total = o.total ?? 0;
  const revenue = listRecognizedRevenue(o);
  const cogs = o.cogs ?? 0;
  if (total <= 0) return 0;
  if (revenue >= total - 0.5) return Math.round(cogs);
  return Math.round((cogs * revenue) / total);
}

export interface OrderLineView extends SalesOrderLine {
  sku: string;
  productName: string;
  packLabel: string;
  deliveredKhay: number;
}

export type OrderDeliveryView = Delivery;

export interface OrderEventView extends OrderEvent {
  actorName: string | null;
}

export interface OrderAuditTrailItem {
  id: number;
  action: string;
  userId: number | null;
  actorName: string | null;
  createdAt: string;
  detail: unknown;
}

export interface OrderDetail extends OrderListItem {
  customer: Customer | null;
  address: CustomerAddress | null;
  lines: OrderLineView[];
  deliveries: OrderDeliveryView[];
  /** SUCCESS + PayOS PENDING + hoàn (Inter 3 dòng 6). */
  payments: Payment[];
  events: OrderEventView[];
  /** Phiếu trả hàng — mảng rỗng nếu chưa có. */
  returns: SalesReturn[];
  /** Ai sửa đơn lúc nào (audit_log). */
  auditTrail: OrderAuditTrailItem[];
  paidAmount: number;
  sourceQuoteCode: string | null;
  placedByName: string | null;
  approvedByName: string | null;
  /** Các trạng thái kế tiếp được phép chuyển bằng tay. */
  nextStates: OrderState[];
  canCancel: boolean;
  /** Số giờ (từ lúc giao) nút «Hoàn hàng» còn hiện trên đơn; 0 = không giới hạn. Cấu hình `quick_return_window_hours`. */
  returnWindowHours?: number;
}

/**
 * Địa chỉ nhập nhanh khi khách vãng lai chọn giao hàng — BE tạo CustomerAddress.
 * Địa giới 2 cấp (sau sáp nhập 2025): xã/phường + tỉnh/thành phố. `district` deprecated.
 */
export interface ShipAddressInput {
  recipientName?: string | null;
  phone?: string | null;
  line1: string;
  ward?: string | null;
  /** @deprecated Bỏ cấp huyện sau sáp nhập 2025. */
  district?: string | null;
  province?: string | null;
  /** Pin từ Goong map — BE tính distanceKm / inDeliveryRadius. */
  latitude?: number | null;
  longitude?: number | null;
  distanceKm?: number | null;
}

export interface OrderInput {
  /** Null = nhập nhanh vãng lai; BE find-or-create B2C từ phone + customerName. */
  customerId: ID | null;
  /** Tên khi khách vãng lai. */
  customerName?: string | null;
  /** SĐT bắt buộc khi customerId null. */
  phone?: string | null;
  orderType: OrderType;
  channel: SaleChannel;
  paymentMethod: PaymentMethod;
  fulfillmentMethod: FulfillmentMethod;
  shipAddressId: ID | null;
  /** Địa chỉ nhập nhanh (thay shipAddressId) khi vãng lai giao hàng. */
  shipAddress?: ShipAddressInput | null;
  shippingFee: number;
  /** Bắt buộc nếu muốn ghi đè phí BE tính. */
  shippingFeeOverrideReason?: string | null;
  discountTotal: number;
  voucherCode: string | null;
  note: string | null;
  lines: PricingLineInput[];
}

/** Tab nhóm đơn quản lý (Inter 3 dòng 5 — khớp BE OrderListGroup). */
export type OrderListGroup =
  | 'awaiting_payment'
  | 'awaiting_prepare'
  | 'preparing'
  | 'ready'
  | 'delivering'
  | 'delivery_failed'
  | 'needs_refund'
  | 'completed'
  | 'cancelled';

export interface OrderCounts {
  awaitingPayment: number;
  awaitingPrepare: number;
  preparing: number;
  ready: number;
  delivering: number;
  deliveryFailed: number;
  needsRefund: number;
  completed: number;
  cancelled: number;
}

/** Việc cần Chủ (Inter 3 dòng 11 — khớp BE OwnerInboxItemResponse). */
export type OwnerInboxType =
  | 'discount_or_limit_approval'
  | 'needs_refund'
  | 'payment_mismatch'
  | 'late_payos_refund'
  | 'delivery_failed_open'
  | 'return_pending_inspect'
  | 'sell_price_review';

export interface OwnerInboxItem {
  type: OwnerInboxType | string;
  title: string;
  orderId: number | null;
  orderCode: string | null;
  refId?: number | null;
  createdAt: string;
  link: string;
}

export interface OwnerInbox {
  items: OwnerInboxItem[];
}

export interface OrderQuery {
  q?: string;
  page?: number;
  pageSize?: number;
  state?: string;
  orderType?: string;
  paymentStatus?: string;
  channel?: string;
  allocationStatus?: string;
  customerId?: string | number;
  placedBy?: string | number;
  variantId?: string | number;
  fulfillmentMethod?: string;
  placedFrom?: string;
  placedTo?: string;
  deliveryFrom?: string;
  deliveryTo?: string;
  timeWindow?: string;
  group?: OrderListGroup | string;
  excludeRefunded?: boolean;
  [key: string]: string | number | boolean | undefined;
}
