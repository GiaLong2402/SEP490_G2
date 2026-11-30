import type { FulfillmentMethod, PaymentMethod } from '@/shared/domain/enums';

/**
 * Đơn sale mới: không COD — không map cash + shop_delivery → COD.
 * Chỉ đổi COD + pickup → tiền mặt khi đọc/sửa đơn legacy.
 */
export function normalizePaymentForFulfillment(
  method: PaymentMethod,
  fulfillment: FulfillmentMethod,
): PaymentMethod {
  if (method === 'cod' && fulfillment === 'pickup') return 'cash';
  return method;
}

/** Đơn COD legacy (paymentMethod = cod, không phải pickup). Đơn cash + shop mới = trả trước, không COD. */
export function isCollectOnDelivery(
  method: PaymentMethod,
  fulfillment: FulfillmentMethod,
): boolean {
  return method === 'cod' && fulfillment !== 'pickup';
}
