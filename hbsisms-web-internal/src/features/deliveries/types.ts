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

/**
 * Người giao theo km, cùng mốc với cách tính phí: từ ngưỡng trở lên gửi nhà xe, gần hơn do nhân viên giao.
 * null = chưa có km hoặc chưa đặt ngưỡng → được tự chọn.
 */
export function shipperTypeFor(distanceKm: number | null | undefined, handoffKm: number): 'staff' | 'carrier' | null {
  if (distanceKm == null || handoffKm <= 0) return null;
  return distanceKm >= handoffKm ? 'carrier' : 'staff';
}

export const shipperTypeLabels: Record<'staff' | 'carrier', string> = {
  staff: 'Nhân viên',
  carrier: 'Nhà xe',
};

/** «Tài xế Anh Hùng · 0912345678 · 15B-123.45»; chuyến cũ chưa có tài xế thì hiện SĐT nhà xe. */
export function carrierContactText(
  d: Pick<Delivery, 'shipperType' | 'carrierPhone' | 'driverName' | 'driverPhone' | 'driverLicensePlate'>,
): string | null {
  if (d.shipperType !== 'carrier') return null;
  if (d.driverName) {
    return [`Tài xế ${d.driverName}`, d.driverPhone, d.driverLicensePlate].filter(Boolean).join(' · ');
  }
  return d.carrierPhone ?? null;
}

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
  /** Bắt buộc khi shipperType=carrier lúc bắt đầu giao. */
  carrierDriverId?: number | null;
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
