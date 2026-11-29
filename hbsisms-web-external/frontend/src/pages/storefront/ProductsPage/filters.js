/** Số điều kiện lọc đang bật (hiện số nhỏ trên nút bộ lọc). */
export function countActiveFilters(filters) {
  return (
    (filters.categoryIds.length > 0 ? 1 : 0) +
    (filters.priceRangeId !== 'all' ? 1 : 0) +
    (filters.inStockOnly ? 1 : 0)
  )
}
