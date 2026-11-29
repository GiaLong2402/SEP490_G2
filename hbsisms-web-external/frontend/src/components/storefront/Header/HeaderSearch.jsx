import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { ArrowRightIcon, ChevronRightIcon, SearchIcon } from '@/components/icons/Icons'
import { productsApi } from '@/api/products'
import { ROUTES, productDetailPath } from '@/constants/routes'
import Highlight from '@/components/ui/Highlight'
import { formatPrice } from '@/utils/formatPrice'

/** Chờ khách ngừng gõ rồi mới tìm (ms). */
const SEARCH_DELAY = 250
/** Số gợi ý tối đa trong khung thả xuống. */
const MAX_SUGGESTIONS = 8

/** Giá thấp nhất trong các quy cách; nhiều mức giá thì hiện "Từ …". */
function priceText(product) {
  const prices = product.variants.map((v) => v.price).filter((p) => p > 0)
  if (prices.length === 0) return 'Liên hệ'
  const min = Math.min(...prices)
  return prices.some((p) => p !== min) ? `Từ ${formatPrice(min)}` : formatPrice(min)
}

/**
 * Ô tìm kiếm ở header: gõ tới đâu gợi ý sản phẩm tới đó (ảnh + tên + giá), không tải lại trang.
 * Enter (không chọn gợi ý nào) → sang trang danh sách sản phẩm với từ khóa.
 */
export default function HeaderSearch() {
  const navigate = useNavigate()
  const boxRef = useRef(null)
  const [keyword, setKeyword] = useState('')
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(-1)
  // Kết quả của lần tìm gần nhất (q = từ khóa đã tìm).
  const [result, setResult] = useState({ q: '', items: [], total: 0, failed: false })

  const q = keyword.trim()
  const loading = q !== '' && result.q !== q
  const items = loading ? [] : result.items

  useEffect(() => {
    if (!q) return undefined
    const ctrl = new AbortController()
    const timer = window.setTimeout(async () => {
      try {
        const res = await productsApi.list({ q, page: 1, pageSize: MAX_SUGGESTIONS }, ctrl.signal)
        setResult({ q, items: res.items.slice(0, MAX_SUGGESTIONS), total: res.total, failed: false })
      } catch {
        if (!ctrl.signal.aborted) setResult({ q, items: [], total: 0, failed: true })
      }
    }, SEARCH_DELAY)
    return () => {
      window.clearTimeout(timer)
      ctrl.abort()
    }
  }, [q])

  // Bấm ra ngoài thì đóng khung gợi ý.
  useEffect(() => {
    if (!open) return undefined
    function handlePointerDown(e) {
      if (boxRef.current && !boxRef.current.contains(e.target)) setOpen(false)
    }
    document.addEventListener('pointerdown', handlePointerDown)
    return () => document.removeEventListener('pointerdown', handlePointerDown)
  }, [open])

  function close() {
    setOpen(false)
    setActive(-1)
  }

  function goToProduct(product) {
    close()
    setKeyword('')
    navigate(productDetailPath(product.slug))
  }

  function goToAllResults() {
    close()
    navigate(q ? `${ROUTES.PRODUCTS}?q=${encodeURIComponent(q)}` : ROUTES.PRODUCTS)
  }

  function handleSubmit(e) {
    e.preventDefault()
    if (active >= 0 && items[active]) goToProduct(items[active])
    else goToAllResults()
  }

  function handleKeyDown(e) {
    if (e.key === 'Escape') {
      close()
      return
    }
    if (!open || items.length === 0) return
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setActive((i) => (i + 1) % items.length)
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setActive((i) => (i <= 0 ? items.length - 1 : i - 1))
    }
  }

  const showPanel = open && q !== ''

  return (
    <form className="site-search" onSubmit={handleSubmit} role="search" ref={boxRef}>
      <SearchIcon className="site-search__icon" />
      <input
        type="search"
        placeholder="Tìm hải sản, sản phẩm bạn muốn..."
        value={keyword}
        onChange={(e) => {
          setKeyword(e.target.value)
          setOpen(true)
          setActive(-1)
        }}
        onFocus={() => setOpen(true)}
        onKeyDown={handleKeyDown}
        aria-label="Tìm kiếm sản phẩm"
        role="combobox"
        aria-expanded={showPanel}
        aria-controls="site-search-suggest"
        aria-autocomplete="list"
        autoComplete="off"
      />

      {showPanel && (
        <div className="site-search__panel" id="site-search-suggest">
          <div className="site-search__head">
            <span className="site-search__title">Sản phẩm gợi ý</span>
            {!loading && !result.failed && result.total > 0 ? (
              <span className="site-search__count">{result.total} sản phẩm</span>
            ) : null}
          </div>

          {loading ? (
            <ul className="site-search__list" aria-hidden="true">
              {[0, 1, 2].map((i) => (
                <li key={i} className="site-search__skeleton">
                  <span className="site-search__skeleton-img" />
                  <span className="site-search__skeleton-lines">
                    <span />
                    <span />
                  </span>
                </li>
              ))}
            </ul>
          ) : result.failed ? (
            <p className="site-search__state">Chưa tìm được lúc này. Bạn thử lại sau nhé.</p>
          ) : items.length === 0 ? (
            <div className="site-search__empty">
              <span className="site-search__empty-icon" aria-hidden="true">
                <SearchIcon size={22} />
              </span>
              <p>
                Không có sản phẩm nào khớp với <strong>“{q}”</strong>.
              </p>
              <span>Bạn thử gõ tên khác, ví dụ “mực”, “tôm”, “chả”.</span>
            </div>
          ) : (
            <ul className="site-search__list" role="listbox" aria-label="Sản phẩm gợi ý">
              {items.map((product, index) => (
                <li key={product.id} role="option" aria-selected={index === active}>
                  <Link
                    to={productDetailPath(product.slug)}
                    className={`site-search__item ${index === active ? 'is-active' : ''}`}
                    onClick={() => {
                      close()
                      setKeyword('')
                    }}
                    onMouseEnter={() => setActive(index)}
                  >
                    <img src={product.primaryImageUrl} alt="" loading="lazy" />
                    <span className="site-search__info">
                      <span className="site-search__name">
                        <Highlight text={product.name} query={q} />
                      </span>
                      <span className="site-search__meta">
                        <span className="site-search__price">{priceText(product)}</span>
                        <span className="site-search__unit">/ khay</span>
                        {!product.inStock ? (
                          <span className="site-search__oos">Hết hàng</span>
                        ) : null}
                      </span>
                    </span>
                    <ChevronRightIcon size={18} className="site-search__chevron" />
                  </Link>
                </li>
              ))}
            </ul>
          )}

          {!loading && !result.failed && items.length > 0 ? (
            <button type="button" className="site-search__more" onClick={goToAllResults}>
              {result.total > items.length
                ? `Xem tất cả ${result.total} sản phẩm`
                : `Xem kết quả cho “${q}”`}
              <ArrowRightIcon size={16} />
            </button>
          ) : null}
        </div>
      )}
    </form>
  )
}
