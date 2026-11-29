import { useEffect } from 'react'
import { connectRealtimeStream, REALTIME_EVENT } from '@/api/sse'
import { useAuth } from '@/context/AuthContext'

/** Khi đã login: mở /me/events/stream và phát CustomEvent cho trang/chuông. */
export function useCustomerRealtime() {
  const { isLoggedIn } = useAuth()

  useEffect(() => {
    if (!isLoggedIn) return undefined
    return connectRealtimeStream('/me/events/stream', (event) => {
      window.dispatchEvent(new CustomEvent(REALTIME_EVENT, { detail: event }))
    })
  }, [isLoggedIn])
}

/**
 * Lắng nghe SSE đã fan-out; gọi `onEvent` khi type khớp.
 * @param {string|string[]} types
 * @param {(event: object) => void} onEvent
 */
export function useRealtimeSubscription(types, onEvent) {
  const typeKey = Array.isArray(types) ? types.join('|') : String(types)
  useEffect(() => {
    const wanted = new Set(typeKey.split('|').filter(Boolean))
    const handler = (e) => {
      const event = e.detail
      if (event?.type && wanted.has(event.type)) onEvent(event)
    }
    window.addEventListener(REALTIME_EVENT, handler)
    return () => window.removeEventListener(REALTIME_EVENT, handler)
  }, [typeKey, onEvent])
}
