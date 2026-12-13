import { api } from './client';

export interface GeoShop {
  latitude: number;
  longitude: number;
  deliveryRadiusKm: number;
}

export interface GeoLocate {
  latitude: number;
  longitude: number;
  distanceKm: number;
  inDeliveryRadius: boolean;
  /** true khi Direction lỗi / fallback chim bay. */
  distanceEstimated?: boolean;
}

export interface GeoReverse {
  latitude: number;
  longitude: number;
  distanceKm: number;
  inDeliveryRadius: boolean;
  /** true khi Direction lỗi / fallback chim bay. */
  distanceEstimated?: boolean;
  line1: string | null;
  ward: string | null;
  district: string | null;
  province: string | null;
  formattedAddress: string | null;
}

export interface GeoPlaceSuggestion {
  placeId: string;
  description: string;
  mainText: string | null;
  secondaryText: string | null;
}

export interface GeoPlaceDetail {
  placeId: string;
  name: string | null;
  formattedAddress: string | null;
  latitude: number;
  longitude: number;
}

export const geoApi = {
  shop: (signal?: AbortSignal) => api.get<GeoShop>('/geo/shop', undefined, signal),
  geocode: (address: string, signal?: AbortSignal) =>
    api.get<GeoLocate>('/geo/geocode', { address }, signal),
  reverse: (lat: number, lng: number, signal?: AbortSignal) =>
    api.get<GeoReverse>('/geo/reverse', { lat, lng }, signal),
  autocomplete: (
    input: string,
    bias?: { latitude?: number; longitude?: number },
    signal?: AbortSignal,
  ) =>
    api.get<GeoPlaceSuggestion[]>(
      '/geo/autocomplete',
      {
        input,
        latitude: bias?.latitude,
        longitude: bias?.longitude,
      },
      signal,
    ),
  placeDetail: (placeId: string, signal?: AbortSignal) =>
    api.get<GeoPlaceDetail>('/geo/place-detail', { placeId }, signal),
};
