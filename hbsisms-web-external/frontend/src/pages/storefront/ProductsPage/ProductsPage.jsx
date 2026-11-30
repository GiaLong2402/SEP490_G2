import { useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import PageBanner from '@/components/storefront/PageBanner/PageBanner'
import Pagination from '@/components/storefront/Pagination/Pagination'
import ProductCard from '@/components/storefront/ProductCard/ProductCard'
import Button from '@/components/ui/Button'
import { SlidersIcon, SortAscIcon, SortDescIcon } from '@/components/icons/Icons'
import { getListingItemsFromProducts } from '@/api/mappers/product'
import { PRICE_RANGES, SORT_OPTIONS } from '@/constants/categories'
import { ROUTES } from '@/constants/routes'
import { useStoreCatalog } from '@/hooks/useStoreCatalog'
import {
  catId,
  findCategory,
  getCategoryAndDescendantIds,
} from '@/utils/categoryTree'
import FilterSidebar from './components/FilterSidebar'
import { countActiveFilters } from './filters'
import './ProductsPage.css'

const PAGE_SIZE = 6

const DEFAULT_FILTERS = {
  /** Danh mục đang tick (rỗng = tất cả). Tick mục cha đã gồm sẵn id các mục con. */
  categoryIds: [],
  priceRangeId: 'all',
  inStockOnly: false,
  sortId: 'default',
}

function filterAndSortItems(items, filters) {
  let result = [...items]

  if (filters.categoryIds.length > 0) {
    const allowed = new Set(filters.categoryIds.map(catId))
    result = result.filter((item) => allowed.has(catId(item.categoryId)))
  }

  if (filters.priceRangeId !== 'all') {
    const range = PRICE_RANGES.find((r) => r.id === filters.priceRangeId)
    result = result.filter((item) => {
      const packs = item.variants?.length ? item.variants : [item.variant]
      return packs.some((v) => v.price >= range.min && v.price <= range.max)
    })
  }

  if (filters.inStockOnly) {
    result = result.filter((item) => item.inStock)
  }

  const priceOf = (item) =>
    item.minPrice != null ? item.minPrice : Number(item.variant?.price || 0)

  if (filters.sortId === 'price-asc') {
    result.sort((a, b) => priceOf(a) - priceOf(b))
  } else if (filters.sortId === 'price-desc') {
    result.sort((a, b) => priceOf(b) - priceOf(a))
  } else if (filters.sortId === 'newest') {
    result.sort((a, b) => String(b.productId).localeCompare(String(a.productId)))
  }

  return result
}

export default function ProductsPage() {
  const [searchParams] = useSearchParams()
  const categoryFromUrl = searchParams.get('category')
  // Từ khóa từ ô tìm kiếm header (?q=…): API tự tìm, gõ không dấu vẫn ra.
  const keyword = (searchParams.get('q') || '').trim()

  const { products, categories, loading, error } = useStoreCatalog({
    q: keyword || undefined,
    pageSize: 100,
  })

  const [filters, setFilters] = useState(DEFAULT_FILTERS)
  const [page, setPage] = useState(1)
  const [filterOpen, setFilterOpen] = useState(false) // điện thoại: khung trượt
  const [filterCollapsed, setFilterCollapsed] = useState(false) // máy tính: thu gọn

  // Vào từ link danh mục (?category=…) → tick sẵn danh mục đó (gồm mục con).
  useEffect(() => {
    if (!categoryFromUrl) return
    if (!findCategory(categories, categoryFromUrl)) return
    const ids = getCategoryAndDescendantIds(categories, categoryFromUrl)
    setFilters((prev) => ({ ...prev, categoryIds: ids ? [...ids] : [] }))
    setPage(1)
  }, [categoryFromUrl, categories])

  const allItems = useMemo(() => getListingItemsFromProducts(products), [products])
  const filtered = useMemo(() => filterAndSortItems(allItems, filters), [allItems, filters])

  const totalPages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE))
  const currentPage = Math.min(page, totalPages)
  const start = (currentPage - 1) * PAGE_SIZE
  const pageItems = filtered.slice(start, start + PAGE_SIZE)
  const showingFrom = filtered.length === 0 ? 0 : start + 1
  const showingTo = Math.min(start + PAGE_SIZE, filtered.length)

  // Tên danh mục đang chọn: chỉ lấy mục "ngoài cùng" (mục cha đã tick thì không kể mục con).
  const pickedNames = useMemo(() => {
    const picked = new Set(filters.categoryIds.map(catId))
    return categories
      .filter((c) => picked.has(catId(c.id)) && !picked.has(catId(c.parentId)))
      .map((c) => c.name)
  }, [filters.categoryIds, categories])

  const title = keyword
    ? `Kết quả tìm “${keyword}”`
    : pickedNames.length === 0
      ? 'Tất cả sản phẩm'
      : pickedNames.length <= 2
        ? pickedNames.join(' & ')
        : `${pickedNames.slice(0, 2).join(', ')} và ${pickedNames.length - 2} danh mục khác`

  // Đổi bộ lọc là lọc ngay, quay về trang 1.
  function changeFilters(change) {
    setFilters((prev) => ({ ...prev, ...change }))
    setPage(1)
  }

  function clearFilters() {
    setFilters((prev) => ({ ...DEFAULT_FILTERS, sortId: prev.sortId }))
    setPage(1)
  }

  return (
    <div className="products-page">
      <PageBanner
        title="Sản phẩm"
        breadcrumbs={[{ label: 'Trang chủ', to: ROUTES.HOME }, { label: 'Sản phẩm' }]}
      />

      <div className={`container products-layout ${filterCollapsed ? 'is-filter-collapsed' : ''}`}>
        <button
          type="button"
          className="products-filter-toggle"
          aria-label="Mở bộ lọc"
          title="Mở bộ lọc"
          onClick={() => setFilterOpen(true)}
        >
          <SlidersIcon size={20} />
          {countActiveFilters(filters) > 0 ? (
            <span className="products-filter-toggle__badge">{countActiveFilters(filters)}</span>
          ) : null}
        </button>

        <FilterSidebar
          filters={filters}
          categories={categories}
          onChange={changeFilters}
          onClear={clearFilters}
          collapsed={filterCollapsed}
          onToggleCollapsed={() => setFilterCollapsed((v) => !v)}
          isOpen={filterOpen}
          onClose={() => setFilterOpen(false)}
        />

        <section className="products-main">
          <div className="products-main__head">
            <div>
              <h2>{title}</h2>
              <p>
                {loading
                  ? 'Đang tải sản phẩm từ hệ thống…'
                  : error
                    ? `Không tải được dữ liệu: ${error.message}`
                    : `Hiển thị ${showingFrom}–${showingTo} trong ${filtered.length} sản phẩm`}
              </p>
            </div>

            {/* Bấm lại nút đang chọn → về thứ tự mặc định */}
            <div className="products-sort" role="group" aria-label="Sắp xếp theo giá">
              <span className="products-sort__label">Sắp xếp</span>
              {SORT_OPTIONS.map((opt) => {
                const active = filters.sortId === opt.id
                const Icon = opt.id === 'price-asc' ? SortAscIcon : SortDescIcon
                return (
                  <button
                    key={opt.id}
                    type="button"
                    className={`products-sort__btn ${active ? 'is-active' : ''}`}
                    aria-pressed={active}
                    onClick={() => changeFilters({ sortId: active ? 'default' : opt.id })}
                  >
                    <Icon size={16} />
                    {opt.label}
                  </button>
                )
              })}
            </div>
          </div>

          {loading ? (
            <div className="products-empty">
              <p>Đang tải sản phẩm…</p>
            </div>
          ) : !error && pageItems.length === 0 ? (
            <div className="products-empty">
              <p>Không có sản phẩm phù hợp.</p>
              <Button variant="link" onClick={clearFilters}>
                Xóa bộ lọc
              </Button>
            </div>
          ) : (
            <div className="products-grid">
              {pageItems.map((item) => (
                <ProductCard
                  key={item.listingId}
                  product={item}
                  variant={item.variant}
                  cartVariant="icon"
                />
              ))}
            </div>
          )}

          <Pagination page={currentPage} totalPages={totalPages} onChange={setPage} />
        </section>
      </div>
    </div>
  )
}
