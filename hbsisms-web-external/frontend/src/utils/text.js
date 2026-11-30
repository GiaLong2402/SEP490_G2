/**
 * Bỏ dấu + chữ thường từng ký tự, GIỮ NGUYÊN độ dài chuỗi (để tô đúng vị trí trên chuỗi gốc).
 *   plainText('Mực Lá') → 'muc la'
 */
export function plainText(text) {
  return Array.from(String(text ?? ''), (ch) =>
    ch.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[đĐ]/g, 'd').toLowerCase().charAt(0) || ch,
  ).join('')
}

/** Chuỗi có chứa từ khóa không — không phân biệt hoa thường, có dấu hay không. */
export function matchesText(text, query) {
  const q = plainText(String(query ?? '').trim())
  return q === '' || plainText(text).includes(q)
}

/**
 * Tách summary yêu cầu portal thành từng dòng:
 * SP · quy cách × N khay / SĐT / Địa chỉ / Ghi chú.
 * Hỗ trợ cả bản cũ nối bằng " — ".
 */
export function formatRequestSummary(summary) {
  const raw = String(summary ?? '').trim()
  if (!raw) return ''
  return raw
    .split(/\n+/)
    .flatMap((line) =>
      line.split(/\s*[—–]\s*(?=SĐT liên hệ:|Địa chỉ nhận:|Ghi chú:)/i),
    )
    .map((s) => s.trim())
    .filter(Boolean)
    .join('\n')
}
