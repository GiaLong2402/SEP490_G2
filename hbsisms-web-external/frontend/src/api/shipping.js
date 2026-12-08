import { api } from './client'

/** GET /shipping/quote — phí theo bậc km + miễn phí. */
export const shippingApi = {
  async quote({ addressId, distanceKm, latitude, longitude, subtotal }, signal) {
    const data = await api.get(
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
    return {
      ...data,
      requiresManualQuote: Boolean(data?.requiresManualQuote),
    }
  },
}
