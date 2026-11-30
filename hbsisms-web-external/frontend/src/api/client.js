import { API_BASE_URL } from './config'

const TOKEN_KEY = 'hbsisms.external.token'

export class ApiError extends Error {
  /** payload: body JSON lỗi từ server (vd. { message, shortages, fieldErrors }) */
  constructor(status, message, payload = null) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.payload = payload
  }
}

/*
 * "Duy trì đăng nhập":
 * - Có tick  → localStorage: đóng trình duyệt vẫn còn đăng nhập (API cấp phiên 30 ngày, tự gia hạn).
 * - Không tick → cookie phiên (không đặt hạn): các tab dùng chung, đóng trình duyệt là mất.
 * API chỉ đọc header Bearer, không đọc cookie này.
 */
function readSessionCookie() {
  try {
    const hit = document.cookie.split('; ').find((c) => c.startsWith(`${TOKEN_KEY}=`))
    return hit ? decodeURIComponent(hit.slice(TOKEN_KEY.length + 1)) : null
  } catch {
    return null
  }
}

function writeSessionCookie(token) {
  try {
    const secure = window.location.protocol === 'https:' ? '; Secure' : ''
    document.cookie = token
      ? `${TOKEN_KEY}=${encodeURIComponent(token)}; Path=/; SameSite=Strict${secure}`
      : `${TOKEN_KEY}=; Path=/; Max-Age=0; SameSite=Strict${secure}`
  } catch {
    // ignore cookie errors
  }
}

function readPersistent() {
  try {
    return localStorage.getItem(TOKEN_KEY)
  } catch {
    return null
  }
}

function writePersistent(token) {
  try {
    if (token) localStorage.setItem(TOKEN_KEY, token)
    else localStorage.removeItem(TOKEN_KEY)
  } catch {
    // ignore storage errors
  }
}

export const tokenStore = {
  get() {
    return readPersistent() || readSessionCookie()
  },
  /** Token đang lưu kiểu "Duy trì đăng nhập" (còn sau khi đóng trình duyệt)? */
  isPersistent() {
    return Boolean(readPersistent())
  },
  /** set(token, { persist }) — persist=true khi khách tick "Duy trì đăng nhập"; set(null) xóa cả hai. */
  set(token, { persist = false } = {}) {
    if (!token) {
      writePersistent(null)
      writeSessionCookie(null)
      return
    }
    writePersistent(persist ? token : null)
    writeSessionCookie(persist ? null : token)
  },
}

let onUnauthorized = () => {}

export function setUnauthorizedHandler(handler) {
  onUnauthorized = handler
}

/** Hỗ trợ cả `{ headers }` (cart) lẫn map header thẳng (checkout Idempotency-Key). */
function asRequestOpts(headersOrOpts) {
  if (!headersOrOpts) return {}
  if (
    Object.prototype.hasOwnProperty.call(headersOrOpts, 'headers') ||
    Object.prototype.hasOwnProperty.call(headersOrOpts, 'signal') ||
    Object.prototype.hasOwnProperty.call(headersOrOpts, 'query')
  ) {
    return headersOrOpts
  }
  return { headers: headersOrOpts }
}

export async function apiRequest(method, path, { body, query, signal, headers } = {}) {
  // Dev: VITE_USE_MOCK=true → các endpoint phía khách (/me, /checkout, /payments) trả dữ liệu giả.
  // Bản build thật không có đoạn này (điều kiện là hằng số lúc build).
  if (import.meta.env.VITE_USE_MOCK === 'true') {
    const { mockRequest, NOT_MOCKED } = await import('./mock')
    const result = await mockRequest(method, path, { body, query, headers })
    if (result !== NOT_MOCKED) return result
  }

  const url = new URL(
    `${API_BASE_URL.replace(/\/$/, '')}${path.startsWith('/') ? path : `/${path}`}`,
    window.location.origin,
  )
  Object.entries(query || {}).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      url.searchParams.set(key, String(value))
    }
  })

  const token = tokenStore.get()
  const res = await fetch(url, {
    method,
    signal,
    headers: {
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(headers || {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  })

  if (!res.ok) {
    const payload = await res.json().catch(() => null)
    const error = new ApiError(res.status, payload?.message || `Lỗi máy chủ (${res.status})`, payload)
    if (res.status === 401) onUnauthorized()
    throw error
  }

  if (res.status === 204) return undefined
  return res.json()
}

export const api = {
  get: (path, query, signal) => apiRequest('GET', path, { query, signal }),
  post: (path, body, headersOrOpts) =>
    apiRequest('POST', path, { body, ...asRequestOpts(headersOrOpts) }),
  put: (path, body, headersOrOpts) =>
    apiRequest('PUT', path, { body, ...asRequestOpts(headersOrOpts) }),
  patch: (path, body, headersOrOpts) =>
    apiRequest('PATCH', path, { body, ...asRequestOpts(headersOrOpts) }),
  delete: (path, headersOrOpts) => apiRequest('DELETE', path, { ...asRequestOpts(headersOrOpts) }),
  request: apiRequest,
}
