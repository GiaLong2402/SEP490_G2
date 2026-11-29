import { API_BASE_URL } from './config';
import { tokenStore } from './client';

export type RealtimeEventType =
  | 'ORDER_UPDATED'
  | 'PAYMENT_UPDATED'
  | 'NOTIFICATION'
  | 'DELIVERY_UPDATED'
  | 'PRODUCTION_UPDATED';

export interface RealtimeEvent {
  type: RealtimeEventType;
  id?: number | null;
  orderId?: number | null;
  userId?: number | null;
}

export type RealtimeHandler = (event: RealtimeEvent) => void;

/**
 * SSE qua fetch + Bearer (EventSource không gửi Authorization).
 * Trả về hàm hủy kết nối.
 */
export function connectRealtimeStream(path: string, onEvent: RealtimeHandler): () => void {
  const controller = new AbortController();
  let closed = false;
  let attempt = 0;

  const run = async () => {
    while (!closed) {
      const token = tokenStore.get();
      if (!token) {
        await sleep(2_000);
        continue;
      }
      try {
        const res = await fetch(`${API_BASE_URL}${path}`, {
          method: 'GET',
          headers: {
            Accept: 'text/event-stream',
            Authorization: `Bearer ${token}`,
          },
          signal: controller.signal,
        });
        if (!res.ok || !res.body) {
          throw new Error(`SSE HTTP ${res.status}`);
        }
        attempt = 0;
        await readSse(res.body, onEvent, controller.signal);
      } catch (err) {
        if (closed || controller.signal.aborted) return;
        attempt += 1;
        const wait = Math.min(30_000, 1_000 * 2 ** Math.min(attempt, 4));
        await sleep(wait);
      }
    }
  };

  void run();

  return () => {
    closed = true;
    controller.abort();
  };
}

async function readSse(
  body: ReadableStream<Uint8Array>,
  onEvent: RealtimeHandler,
  signal: AbortSignal,
) {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let dataLines: string[] = [];
  let eventName = 'message';

  while (!signal.aborted) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    const parts = buffer.split(/\r?\n/);
    buffer = parts.pop() ?? '';

    for (const line of parts) {
      if (line === '') {
        if (dataLines.length) {
          const raw = dataLines.join('\n');
          dataLines = [];
          const name = eventName;
          eventName = 'message';
          if (name === 'realtime' || name === 'message') {
            try {
              const parsed = JSON.parse(raw) as RealtimeEvent;
              if (parsed?.type) onEvent(parsed);
            } catch {
              // ignore malformed
            }
          }
        } else {
          eventName = 'message';
        }
        continue;
      }
      if (line.startsWith(':')) continue;
      if (line.startsWith('event:')) {
        eventName = line.slice(6).trim() || 'message';
        continue;
      }
      if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).trimStart());
      }
    }
  }
}

function sleep(ms: number) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}
