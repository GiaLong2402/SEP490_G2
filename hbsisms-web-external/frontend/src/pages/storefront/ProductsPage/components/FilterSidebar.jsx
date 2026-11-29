import { useEffect, useMemo, useState } from 'react'
import { ChevronDownIcon, CloseIcon, RefreshIcon, SlidersIcon } from '@/components/icons/Icons'
import { PRICE_RANGES } from '@/constants/categories'
import {
  buildChildrenMap,
  catId,
  getAncestorIds,
  getCategoryAndDescendantIds,
  getRootCategories,
} from '@/utils/categoryTree'
import { countActiveFilters } from '../filters'
import './FilterSidebar.css'

/**
 * Bộ lọc trang Sản phẩm — đổi là lọc ngay, không cần bấm "Áp dụng".
 * Danh mục chọn nhiều (ô vuông): chọn mục cha = chọn luôn các mục con.
 * Nút biểu tượng bên trái "Danh mục sản phẩm" thu gọn / mở khung lọc (máy tính);
 * trên điện thoại khung trượt từ trái ra.
 */
export default function FilterSidebar({
  filters,
  categories = [],
  onChange,
  onClear,
  collapsed,
  onToggleCollapsed,
  isOpen,
  onClose,
}) {
  const childrenByParent = useMemo(() => buildChildrenMap(categories), [categories])
  const roots = useMemo(() => getRootCategories(categories), [categories])
  const selected = useMemo(() => new Set(filters.categoryIds.map(catId)), [filters.categoryIds])
  const activeCount = countActiveFilters(filters)

  const [expandedIds, setExpandedIds] = useState(() => new Set())

  // Mở sẵn nhánh cha của các mục đang chọn (vd. vào từ link ?category=…).
  useEffect(() => {
    if (filters.categoryIds.length === 0) return
    setExpandedIds((prev) => {
      const next = new Set(prev)
      filters.categoryIds.forEach((id) => getAncestorIds(categories, id).forEach((a) => next.add(a)))
      return next
    })
  }, [filters.categoryIds, categories])

  function descendantsOf(id) {
    return getCategoryAndDescendantIds(categories, id) || new Set([catId(id)])
  }

  function toggleCategory(id) {
    const key = catId(id)
    const next = new Set(selected)
    if (next.has(key)) {
      // Bỏ chọn: bỏ cả mục con và các mục cha (cha không còn "chọn hết").
      descendantsOf(key).forEach((d) => next.delete(d))
      getAncestorIds(categories, key).forEach((a) => next.delete(a))
    } else {
      descendantsOf(key).forEach((d) => next.add(d))
      // Chọn đủ hết mục con thì tự tick luôn mục cha.
      for (const parent of [...getAncestorIds(categories, key)].reverse()) {
        const kids = childrenByParent.get(catId(parent)) || []
        if (kids.length > 0 && kids.every((k) => next.has(catId(k.id)))) next.add(catId(parent))
      }
      if ((childrenByParent.get(key) || []).length > 0) {
        setExpandedIds((prev) => new Set(prev).add(key))
      }
    }
    onChange({ categoryIds: [...next] })
  }

  function toggleExpand(id) {
    const key = catId(id)
    setExpandedIds((prev) => {
      const next = new Set(prev)
      if (next.has(key)) next.delete(key)
      else next.add(key)
      return next
    })
  }

  function renderNode(node) {
    const id = catId(node.id)
    const kids = childrenByParent.get(id) || []
    const hasKids = kids.length > 0
    const expanded = expandedIds.has(id)
    const checked = selected.has(id)
    // Chọn một phần mục con → ô của mục cha hiện dấu "−".
    const partial = !checked && hasKids && [...descendantsOf(id)].some((d) => selected.has(d))

    return (
      <div key={id} className="filter-sidebar__node">
        <div
          className={`filter-sidebar__option filter-sidebar__option--tree ${checked ? 'is-selected' : ''}`}
        >
          <label className="filter-sidebar__option-main">
            <input
              type="checkbox"
              className="filter-check"
              checked={checked}
              ref={(el) => {
                if (el) el.indeterminate = partial
              }}
              onChange={() => toggleCategory(id)}
            />
            <span>{node.name}</span>
          </label>
          {hasKids && (
            <button
              type="button"
              className={`filter-sidebar__expand ${expanded ? 'is-open' : ''}`}
              aria-expanded={expanded}
              aria-label={expanded ? `Thu gọn ${node.name}` : `Xem mục con của ${node.name}`}
              onClick={() => toggleExpand(id)}
            >
              <ChevronDownIcon size={16} />
            </button>
          )}
        </div>
        {hasKids && expanded && (
          <div className="filter-sidebar__children">{kids.map((child) => renderNode(child))}</div>
        )}
      </div>
    )
  }

  return (
    <>
      <aside className={`filter-sidebar ${isOpen ? 'is-open' : ''} ${collapsed ? 'is-collapsed' : ''}`}>
        <div className="filter-sidebar__head">
          <button
            type="button"
            className="filter-sidebar__toggle"
            aria-expanded={!collapsed}
            aria-label={collapsed ? 'Mở bộ lọc' : 'Thu gọn bộ lọc'}
            title={collapsed ? 'Mở bộ lọc' : 'Thu gọn bộ lọc'}
            onClick={onToggleCollapsed}
          >
            <SlidersIcon size={22} />
            {collapsed && activeCount > 0 ? (
              <span className="filter-sidebar__badge">{activeCount}</span>
            ) : null}
          </button>
          <h2 className="filter-sidebar__title">Danh mục sản phẩm</h2>
          <button type="button" className="filter-sidebar__close" aria-label="Đóng" onClick={onClose}>
            <CloseIcon />
          </button>
        </div>

        <div className="filter-sidebar__body">
          <div className="filter-sidebar__group" role="group" aria-label="Danh mục sản phẩm">
            <div
              className={`filter-sidebar__option filter-sidebar__option--tree ${
                selected.size === 0 ? 'is-selected' : ''
              }`}
            >
              <label className="filter-sidebar__option-main">
                <input
                  type="checkbox"
                  className="filter-check"
                  checked={selected.size === 0}
                  onChange={() => onChange({ categoryIds: [] })}
                />
                <span>Tất cả</span>
              </label>
            </div>

            {roots.map((root) => renderNode(root))}
          </div>

          <div className="filter-sidebar__group" role="radiogroup" aria-label="Khoảng giá mỗi khay">
            <p className="filter-sidebar__label">Khoảng giá / khay</p>
            <div className="filter-sidebar__chips">
              {PRICE_RANGES.map((range) => {
                const active = filters.priceRangeId === range.id
                return (
                  <button
                    key={range.id}
                    type="button"
                    role="radio"
                    aria-checked={active}
                    className={`filter-chip ${active ? 'is-active' : ''}`}
                    onClick={() => onChange({ priceRangeId: range.id })}
                  >
                    {range.id === 'all' ? 'Tất cả' : range.label}
                  </button>
                )
              })}
            </div>
          </div>

          <div className="filter-sidebar__group">
            <p className="filter-sidebar__label">Tình trạng</p>
            <label className="filter-switch">
              <span>Chỉ hiện sản phẩm còn hàng</span>
              <input
                type="checkbox"
                role="switch"
                checked={filters.inStockOnly}
                onChange={(e) => onChange({ inStockOnly: e.target.checked })}
              />
            </label>
          </div>

          {activeCount > 0 ? (
            <button type="button" className="filter-sidebar__clear" onClick={onClear}>
              <RefreshIcon size={16} /> Xóa bộ lọc
            </button>
          ) : null}
        </div>
      </aside>

      {isOpen && (
        <button
          type="button"
          className="filter-sidebar__backdrop"
          aria-label="Đóng bộ lọc"
          onClick={onClose}
        />
      )}
    </>
  )
}
