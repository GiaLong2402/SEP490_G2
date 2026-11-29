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
