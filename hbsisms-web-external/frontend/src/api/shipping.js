import { api } from './client'

/** GET /shipping/quote — phí theo bậc km + miễn phí. */
export const shippingApi = {
  quote({ addressId, distanceKm, latitude, longitude, subtotal }, signal) {
    return api.get(
      '/shipping/quote',
      {
        addressId,
        distanceKm,
        latitude,
        longitude,
        subtotal: subtotal ?? 0,
      },
      signal,
    )
  },
}
