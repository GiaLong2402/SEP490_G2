import { api } from './client';

export type DeliveryFeeHandler = 'shop' | 'bus';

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
  handler: DeliveryFeeHandler | null;
  customerPaysCarrier: boolean;
}

export interface DeliveryFeeRule {
  id: number;
  fromKm: number;
  toKm: number | null;
  fee: number;
  perKmOver: number;
  handler: DeliveryFeeHandler;
  customerPaysCarrier: boolean;
  note: string | null;
  active: boolean;
  sortOrder: number;
}

export type DeliveryFeeRuleInput = {
  fromKm: number;
  toKm: number | null;
  fee: number;
  perKmOver: number;
  handler: DeliveryFeeHandler;
  customerPaysCarrier: boolean;
  note: string | null;
  active: boolean;
  sortOrder: number;
};

export interface ShippingCarrierStop {
  id: number;
  carrierId: number;
  name: string;
  addressText: string;
  latitude: number;
  longitude: number;
  active: boolean;
  sortOrder: number;
}

export type ShippingCarrierStopInput = {
  name: string;
  addressText: string;
  latitude: number;
  longitude: number;
  active: boolean;
  sortOrder: number;
};

/** Tài xế của nhà xe — khách gọi trực tiếp số này để hẹn chỗ nhận. */
export interface ShippingCarrierDriver {
  id: number;
  carrierId: number;
  name: string;
  phone: string;
  licensePlate: string | null;
}

export type ShippingCarrierDriverInput = {
  name: string;
  phone: string;
  licensePlate: string | null;
};

export interface ShippingCarrier {
  id: number;
  name: string;
  route: string | null;
  phone: string | null;
  note: string | null;
  active: boolean;
  sortOrder: number;
  displayName: string;
  stops?: ShippingCarrierStop[];
  drivers?: ShippingCarrierDriver[];
  /** Đã có chuyến giao → chỉ ngừng dùng, không xóa được. */
  hasDeliveries?: boolean;
}

export type ShippingCarrierInput = {
  name: string;
  route: string | null;
  phone: string | null;
  note: string | null;
  active: boolean;
  sortOrder: number;
};

export interface StaffShipperOption {
  id: number;
  fullName: string;
  employeeCode: string | null;
}

/** Gợi ý nhà xe + điểm dừng gần khách nhất. */
export interface CarrierStopSuggest {
  carrierId: number;
  displayName: string;
  phone: string | null;
  stopId: number;
  stopName: string;
  stopAddress: string;
  distanceKm: number;
}

export const shippingApi = {
  quote(
    params: {
      addressId?: number;
      distanceKm?: number;
      latitude?: number;
      longitude?: number;
      subtotal?: number;
    },
    signal?: AbortSignal,
  ) {
    return api.get<ShippingQuote>(
      '/shipping/quote',
      {
        addressId: params.addressId,
        distanceKm: params.distanceKm,
        latitude: params.latitude,
        longitude: params.longitude,
        subtotal: params.subtotal ?? 0,
      },
      signal,
    );
  },
  feeRules(signal?: AbortSignal) {
    return api.get<DeliveryFeeRule[]>('/shipping/fee-rules', undefined, signal);
  },
  /** Bảng phí active — xem trên báo giá / portal (không cần quyền admin). */
  feeRulesReference(signal?: AbortSignal) {
    return api.get<DeliveryFeeRule[]>('/shipping/fee-rules/reference', undefined, signal);
  },
  createFeeRule(body: DeliveryFeeRuleInput) {
    return api.post<DeliveryFeeRule>('/shipping/fee-rules', body);
  },
  updateFeeRule(id: number, body: DeliveryFeeRuleInput) {
    return api.put<DeliveryFeeRule>(`/shipping/fee-rules/${id}`, body);
  },
  deleteFeeRule(id: number) {
    return api.delete<void>(`/shipping/fee-rules/${id}`);
  },
  carriers(activeOnly = true, signal?: AbortSignal) {
    return api.get<ShippingCarrier[]>('/shipping/carriers', { activeOnly }, signal);
  },
  createCarrier(body: ShippingCarrierInput) {
    return api.post<ShippingCarrier>('/shipping/carriers', body);
  },
  updateCarrier(id: number, body: ShippingCarrierInput) {
    return api.put<ShippingCarrier>(`/shipping/carriers/${id}`, body);
  },
  deleteCarrier(id: number) {
    return api.delete<void>(`/shipping/carriers/${id}`);
  },
  listStops(carrierId: number, signal?: AbortSignal) {
    return api.get<ShippingCarrierStop[]>(`/shipping/carriers/${carrierId}/stops`, undefined, signal);
  },
  createStop(carrierId: number, body: ShippingCarrierStopInput) {
    return api.post<ShippingCarrierStop>(`/shipping/carriers/${carrierId}/stops`, body);
  },
  updateStop(carrierId: number, stopId: number, body: ShippingCarrierStopInput) {
    return api.put<ShippingCarrierStop>(`/shipping/carriers/${carrierId}/stops/${stopId}`, body);
  },
  deleteStop(carrierId: number, stopId: number) {
    return api.delete<void>(`/shipping/carriers/${carrierId}/stops/${stopId}`);
  },
  listDrivers(carrierId: number, signal?: AbortSignal) {
    return api.get<ShippingCarrierDriver[]>(`/shipping/carriers/${carrierId}/drivers`, undefined, signal);
  },
  createDriver(carrierId: number, body: ShippingCarrierDriverInput) {
    return api.post<ShippingCarrierDriver>(`/shipping/carriers/${carrierId}/drivers`, body);
  },
  updateDriver(carrierId: number, driverId: number, body: ShippingCarrierDriverInput) {
    return api.put<ShippingCarrierDriver>(`/shipping/carriers/${carrierId}/drivers/${driverId}`, body);
  },
  deleteDriver(carrierId: number, driverId: number) {
    return api.delete<void>(`/shipping/carriers/${carrierId}/drivers/${driverId}`);
  },
  suggestForDelivery(deliveryId: number, signal?: AbortSignal) {
    return api.get<CarrierStopSuggest[]>(
      '/shipping/carriers/suggest-for-delivery',
      { deliveryId },
      signal,
    );
  },
  staffOptions(signal?: AbortSignal) {
    return api.get<StaffShipperOption[]>('/shipping/staff-options', undefined, signal);
  },
};
