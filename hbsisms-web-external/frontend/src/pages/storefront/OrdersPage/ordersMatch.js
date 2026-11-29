import { matchesText } from '@/utils/text'

/** Đơn khớp từ khóa: mã đơn hoặc tên sản phẩm (không phân biệt dấu). */
export function orderMatches(order, query) {
  return (
    matchesText(order.displayCode || order.code, query) ||
    matchesText(order.code, query) ||
    order.lines.some((l) => matchesText(l.name, query))
  )
}

/** Yêu cầu khớp từ khóa: mã yêu cầu hoặc nội dung (không phân biệt dấu). */
export function requestMatches(req, query) {
  return matchesText(req.code, query) || matchesText(req.summary, query)
}
