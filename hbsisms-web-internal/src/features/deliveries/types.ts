import type { Delivery, DeliveryItem, ID } from '@/shared/domain/entities';
import type { DeliveryState, FulfillmentMethod, OrderState } from '@/shared/domain/enums';

export interface DeliveryListItem extends Delivery {
  orderCode: string;
  /** Trạng thái đơn — nút đổi trạng thái chỉ hiện khi Chờ giao / Giao một phần. */
  orderState: OrderState;
  customerName: string | null;
  recipientName: string | null;
  recipientPhone: string | null;
  addressText: string | null;
  totalKhay: number;
}

/** Ngưỡng gửi nhà xe — khớp `bus_handoff_km` mặc định backend. */
export const DEFAULT_BUS_HANDOFF_KM = 30;

/**
 * ≤ ngưỡng → tối đa 2 chuyến (1 + 1 giao lại); &gt; ngưỡng → 1 chuyến.
 * Thiếu km → cho phép 2 (vd. lấy tại quầy).
 */
export function maxDeliveryAttempts(
  distanceKm: number | null | undefined,
  handoffKm: number = DEFAULT_BUS_HANDOFF_KM,
): number {
  if (distanceKm != null && handoffKm > 0 && distanceKm > handoffKm) return 1;
  return 2;
}

/** Trên ngưỡng nhà xe (hoặc đơn đã gắn trả cước nhà xe) → chỉ giao bằng nhà xe. */
export function requiresCarrierShipper(
  distanceKm: number | null | undefined,
  handoffKm: number = DEFAULT_BUS_HANDOFF_KM,
  shippingPayOnDelivery?: boolean | null,
): boolean {
  if (shippingPayOnDelivery) return true;
  return distanceKm != null && handoffKm > 0 && distanceKm > handoffKm;
}

export const shipperTypeLabels: Record<'staff' | 'carrier', string> = {
  staff: 'Nhân viên',
  carrier: 'Nhà xe',
};

export const failureReasonLabels: Record<
  'shop_fault' | 'customer_unavailable' | 'wrong_address' | 'customer_refused' | 'other',
  string
> = {
  shop_fault: 'Giao trễ / sai hàng / hàng hỏng',
  customer_unavailable: 'Khách không nghe máy / không có nhà',
  wrong_address: 'Sai địa chỉ do khách',
  customer_refused: 'Khách từ chối nhận',
  other: 'Lý do khác',
};

export interface DeliveryInput {
  orderId: ID;
  legLabel: string;
  scheduledDate: string;
  timeWindow: string | null;
  fulfillmentMethod: FulfillmentMethod;
  addressId: ID | null;
  inRadius: boolean;
  distanceKm: number | null;
  items: DeliveryItem[];
  note: string | null;
}

export interface DeliveryUpdate {
  state?: DeliveryState;
  note?: string;
  shipperType?: 'staff' | 'carrier' | null;
  shipperName?: string | null;
  /** Bắt buộc khi shipperType=carrier lúc bắt đầu giao. */
  carrierStopId?: number | null;
  actualCost?: number | null;
  failureReason?:
    | 'shop_fault'
    | 'customer_unavailable'
    | 'wrong_address'
    | 'customer_refused'
    | 'other'
    | null;
  /** URL ảnh bằng chứng (Cloudinary) — bắt buộc khi state=delivered. */
  proofImageUrls?: string[] | null;
}
