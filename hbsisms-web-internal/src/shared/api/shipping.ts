import { api } from './client';

export interface ShippingQuote {
  distanceKm: number | null;
  distanceEstimated: boolean;
  inFreeShipZone: boolean;
  allowed: boolean;
  blockReason: string | null;
  fee: number;
  feeBeforeWaiver: number;
  waived: boolean;
  waivedAmount: number;
  payer: 'customer' | 'shop';
  notice: string | null;
}

export interface DeliveryFeeRule {
  id: number;
  fromKm: number;
  toKm: number | null;
  fee: number;
  perKmOver: number;
  active: boolean;
  sortOrder: number;
}

export const shippingApi = {
  quote(params: { addressId?: number; distanceKm?: number; subtotal?: number }, signal?: AbortSignal) {
    return api.get<ShippingQuote>(
      '/shipping/quote',
      {
        addressId: params.addressId,
        distanceKm: params.distanceKm,
        subtotal: params.subtotal ?? 0,
      },
      signal,
    );
  },
  feeRules(signal?: AbortSignal) {
    return api.get<DeliveryFeeRule[]>('/shipping/fee-rules', undefined, signal);
  },
};
