import { API_BASE_URL, USE_MOCK } from './config'
import { tokenStore } from './client'

export const REALTIME_EVENT = 'hbsisms:realtime'

/**
 * SSE qua fetch + Bearer. Trả về hàm hủy.
 * @param {string} path
 * @param {(event: { type: string, id?: number|null, orderId?: number|null, userId?: number|null }) => void} onEvent
 */
export function connectRealtimeStream(path, onEvent) {
  if (USE_MOCK) return () => {}

  const controller = new AbortController()
  let closed = false
  let attempt = 0

  const run = async () => {
    while (!closed) {
      const token = tokenStore.get()
      if (!token) {
        await sleep(2000)
        continue
      }
      try {
        const res = await fetch(`${API_BASE_URL}${path}`, {
          method: 'GET',
          headers: {
            Accept: 'text/event-stream',
            Authorization: `Bearer ${token}`,
          },
          signal: controller.signal,
        })
        if (!res.ok || !res.body) throw new Error(`SSE HTTP ${res.status}`)
        attempt = 0
        await readSse(res.body, onEvent, controller.signal)
      } catch {
        if (closed || controller.signal.aborted) return
        attempt += 1
        const wait = Math.min(30000, 1000 * 2 ** Math.min(attempt, 4))
        await sleep(wait)
      }
    }
  }

  void run()
  return () => {
    closed = true
    controller.abort()
  }
}

async function readSse(body, onEvent, signal) {
  const reader = body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let dataLines = []
  let eventName = 'message'

  while (!signal.aborted) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    const parts = buffer.split(/\r?\n/)
    buffer = parts.pop() ?? ''

    for (const line of parts) {
      if (line === '') {
        if (dataLines.length) {
          const raw = dataLines.join('\n')
          dataLines = []
          const name = eventName
          eventName = 'message'
          if (name === 'realtime' || name === 'message') {
            try {
              const parsed = JSON.parse(raw)
              if (parsed?.type) onEvent(parsed)
            } catch {
              // ignore
            }
          }
        } else {
          eventName = 'message'
        }
        continue
      }
      if (line.startsWith(':')) continue
      if (line.startsWith('event:')) {
        eventName = line.slice(6).trim() || 'message'
        continue
      }
      if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).trimStart())
      }
    }
  }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}
