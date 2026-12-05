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

export const shipperTypeLabels: Record<'staff' | 'carrier', string> = {
  staff: 'Nhân viên',
  carrier: 'Đơn vị vận chuyển',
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
  actualCost?: number | null;
  failureReason?:
    | 'shop_fault'
    | 'customer_unavailable'
    | 'wrong_address'
    | 'customer_refused'
    | 'other'
    | null;
}
