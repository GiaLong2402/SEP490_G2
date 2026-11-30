/**
 * Firebase Phone Auth không chấp nhận hostname `localhost` (INVALID_APP_CREDENTIAL).
 * Ép sang 127.0.0.1 — phải có trong Console → Authentication → Authorized domains.
 * @returns {boolean} true nếu đã (hoặc sắp) chuyển hướng
 */
export function ensureFirebasePhoneAuthHost() {
  if (typeof window === 'undefined') return false
  const { protocol, hostname, port, pathname, search, hash } = window.location
  if (hostname !== 'localhost' && hostname !== '[::1]') return false
  const p = port ? `:${port}` : ''
  window.location.replace(`${protocol}//127.0.0.1${p}${pathname}${search}${hash}`)
  return true
}

/** Chặn gửi OTP khi vẫn đang ở localhost (tránh lỗi Firebase khó hiểu). */
export function assertFirebasePhoneAuthHost() {
  if (typeof window === 'undefined') return
  const host = window.location.hostname
  if (host === 'localhost' || host === '[::1]') {
    const port = window.location.port || '5173'
    throw new Error(
      `Firebase OTP không chạy trên localhost. Mở http://127.0.0.1:${port} (và thêm 127.0.0.1 vào Authorized domains trên Firebase Console).`,
    )
  }
}
