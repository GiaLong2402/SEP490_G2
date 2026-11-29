import { ChevronLeftIcon, ChevronRightIcon } from '@/components/icons/Icons'
import './Pagination.css'

/** Ít trang (≤ 7) thì hiện hết; nhiều trang thì rút gọn bằng "…". */
const MAX_FULL = 7

/**
 * Danh sách ô cần hiện: luôn có trang đầu, trang cuối, trang đang xem ± 1; chỗ bị bỏ qua là "…".
 * Số ô giữ cố định (7) để thanh phân trang không co giãn khi chuyển trang.
 *   trang 1/25  → 1 2 3 4 5 … 25
 *   trang 12/25 → 1 … 11 12 13 … 25
 *   trang 25/25 → 1 … 21 22 23 24 25
 */
function pageList(page, totalPages) {
  if (totalPages <= MAX_FULL) return Array.from({ length: totalPages }, (_, i) => i + 1)
  let start = Math.max(2, page - 1)
  let end = Math.min(totalPages - 1, page + 1)
  if (page <= 4) {
    start = 2
    end = 5
  } else if (page >= totalPages - 3) {
    start = totalPages - 4
    end = totalPages - 1
  }
  const list = [1]
  if (start > 2) list.push('gap-left')
  for (let p = start; p <= end; p += 1) list.push(p)
  if (end < totalPages - 1) list.push('gap-right')
  list.push(totalPages)
  return list
}

export default function Pagination({ page, totalPages, onChange }) {
  const total = Math.max(1, totalPages)
  const current = Math.min(Math.max(1, page), total)

  return (
    <nav className="pagination" aria-label="Phân trang">
      <button
        type="button"
        className="pagination__arrow"
        disabled={current <= 1}
        aria-label="Trang trước"
        onClick={() => onChange(current - 1)}
      >
        <ChevronLeftIcon />
      </button>

      {pageList(current, total).map((p) =>
        typeof p === 'number' ? (
          <button
            key={p}
            type="button"
            className={`pagination__page ${p === current ? 'is-active' : ''}`}
            aria-current={p === current ? 'page' : undefined}
            aria-label={`Trang ${p}`}
            onClick={() => p !== current && onChange(p)}
          >
            {p}
          </button>
        ) : (
          <span key={p} className="pagination__gap" aria-hidden="true">
            …
          </span>
        ),
      )}

      <button
        type="button"
        className="pagination__arrow"
        disabled={current >= total}
        aria-label="Trang sau"
        onClick={() => onChange(current + 1)}
      >
        <ChevronRightIcon />
      </button>
    </nav>
  )
}
