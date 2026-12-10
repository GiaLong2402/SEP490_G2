const WEEKDAYS_FULL = ['Chủ nhật', 'Thứ Hai', 'Thứ Ba', 'Thứ Tư', 'Thứ Năm', 'Thứ Sáu', 'Thứ Bảy']

/** Cùng ngày (bỏ qua giờ) */
export const sameDay = (a, b) =>
  a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate()

/** "Thứ Tư, 11/11/2026" */
export function formatFullDate(d) {
  const dd = String(d.getDate()).padStart(2, '0')
  const mm = String(d.getMonth() + 1).padStart(2, '0')
  return `${WEEKDAYS_FULL[d.getDay()]}, ${dd}/${mm}/${d.getFullYear()}`
}

const pad = (n) => String(n).padStart(2, '0')

/** Múi giờ cửa hàng — hiển thị Instant từ API theo giờ Việt Nam. */
export const VN_TZ = 'Asia/Ho_Chi_Minh'

function vnParts(value, options) {
  const d = value instanceof Date ? value : new Date(value)
  const map = {}
  for (const p of new Intl.DateTimeFormat('en-GB', { timeZone: VN_TZ, ...options }).formatToParts(d)) {
    if (p.type !== 'literal') map[p.type] = p.value
  }
  return map
}

/** Date → "YYYY-MM-DD" theo giờ Việt Nam (gửi lên API, tránh lệch toISOString/UTC) */
export function toIsoDate(d) {
  const p = vnParts(d, { day: '2-digit', month: '2-digit', year: 'numeric' })
  return `${p.year}-${p.month}-${p.day}`
}

/** "2026-11-13" hoặc ISO datetime → "13/11/2026" (giờ VN) */
export function formatDate(value) {
  if (!value) return ''
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    const [y, m, d] = value.split('-')
    return `${d}/${m}/${y}`
  }
  const p = vnParts(value, { day: '2-digit', month: '2-digit', year: 'numeric' })
  return `${p.day}/${p.month}/${p.year}`
}

/** ISO datetime → "09:20 · 22/10/2026" (giờ Việt Nam) */
export function formatDateTime(value) {
  if (!value) return ''
  const p = vnParts(value, {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  })
  return `${p.hour}:${p.minute} · ${p.day}/${p.month}/${p.year}`
}

/** "Ngày D tháng M năm YYYY" theo giờ Việt Nam (biên lai). */
export function receiptDateText(value) {
  const p = vnParts(value || new Date(), { day: 'numeric', month: 'numeric', year: 'numeric' })
  return `Ngày ${Number(p.day)} tháng ${Number(p.month)} năm ${p.year}`
}

/** "10:00-12:00" → "10:00 – 12:00" */
export function formatTimeWindow(win) {
  return win ? win.replace(/\s*-\s*/, ' – ') : ''
}

/** { date: "2026-11-13", timeWindow: "10:00-12:00" } → "13/11/2026 · 10:00 – 12:00" */
export function formatSchedule(schedule) {
  if (!schedule?.date) return ''
  return [formatDate(schedule.date), formatTimeWindow(schedule.timeWindow)].filter(Boolean).join(' · ')
}
