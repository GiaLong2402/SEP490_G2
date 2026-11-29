import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { ChevronRightIcon, ClipboardIcon, PackageIcon, SearchIcon } from '@/components/icons/Icons'
import Highlight from '@/components/ui/Highlight'
import { ORDER_STATUS, PAYMENT_CHECKING_STATUS, REQUEST_STATUS } from '@/constants/orderStatus'
import { orderDetailPath, requestDetailPath } from '@/constants/routes'
import { formatDate } from '@/utils/date'
import { formatPrice } from '@/utils/formatPrice'
import { orderMatches, requestMatches } from './ordersMatch'

/** Gợi ý tối đa bấy nhiêu dòng. */
const MAX_SUGGESTIONS = 6

/** "Chả cá, Mực lá và 2 sản phẩm khác" */
function productNames(order) {
  const names = order.lines.map((l) => l.name)
  if (names.length <= 2) return names.join(', ')
  return `${names.slice(0, 2).join(', ')} và ${names.length - 2} sản phẩm khác`
}

function MiniStatus({ meta }) {
  if (!meta) return null
  return <span className={`order-status order-status--${meta.tone} orders-suggest__status`}>{meta.label}</span>
}

/**
 * Ô tìm kiếm trang "Đơn & yêu cầu của tôi": gõ tới đâu gợi ý tới đó, theo tab đang mở —
 * tab Đơn hàng gợi ý đơn (mã, tên sản phẩm), tab Yêu cầu gợi ý yêu cầu (mã, nội dung).
 * Gõ không dấu vẫn ra. Bấm gợi ý → mở chi tiết. Danh sách bên dưới vẫn lọc theo chữ đang gõ.
 *
 * kind: 'orders' | 'requests'; items: danh sách của tab đó.
 */
export default function OrdersSearch({ kind, value, onChange, placeholder, items = [] }) {
  const isOrders = kind === 'orders'
  const orders = isOrders ? items : []
  const requests = isOrders ? [] : items
  const navigate = useNavigate()
  const boxRef = useRef(null)
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(-1)

  const q = value.trim()
  const orderHits = q ? orders.filter((o) => orderMatches(o, q)) : []
  const requestHits = q ? requests.filter((r) => requestMatches(r, q)) : []
  const shownOrders = orderHits.slice(0, MAX_SUGGESTIONS)
  const shownRequests = requestHits.slice(0, MAX_SUGGESTIONS)
  // Thứ tự để đi bằng phím mũi tên
  const flat = [
    ...shownOrders.map((o) => ({ kind: 'order', item: o })),
    ...shownRequests.map((r) => ({ kind: 'request', item: r })),
  ]

  useEffect(() => {
    if (!open) return undefined
    function handlePointerDown(e) {
      if (boxRef.current && !boxRef.current.contains(e.target)) setOpen(false)
    }
    document.addEventListener('pointerdown', handlePointerDown)
    return () => document.removeEventListener('pointerdown', handlePointerDown)
  }, [open])

  function goTo(entry) {
    setOpen(false)
    setActive(-1)
    navigate(entry.kind === 'order' ? orderDetailPath(entry.item.code) : requestDetailPath(entry.item.code))
  }

  function handleKeyDown(e) {
    if (e.key === 'Escape') {
      setOpen(false)
      return
    }
    if (e.key === 'Enter') {
      e.preventDefault()
      if (open && active >= 0 && flat[active]) goTo(flat[active])
      else setOpen(false) // giữ chữ đã gõ, danh sách bên dưới đã lọc sẵn
      return
    }
    if (!open || flat.length === 0) return
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setActive((i) => (i + 1) % flat.length)
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setActive((i) => (i <= 0 ? flat.length - 1 : i - 1))
    }
  }

  const showPanel = open && q !== ''

  return (
    <div className="orders-search orders-search--live" ref={boxRef}>
      <SearchIcon size={18} />
      <input
        type="search"
        value={value}
        onChange={(e) => {
          onChange(e.target.value)
          setOpen(true)
          setActive(-1)
        }}
        onFocus={() => setOpen(true)}
        onKeyDown={handleKeyDown}
        placeholder={placeholder}
        aria-label={isOrders ? "Tìm đơn hàng" : "Tìm yêu cầu"}
        role="combobox"
        aria-expanded={showPanel}
        aria-controls="orders-suggest"
        aria-autocomplete="list"
        autoComplete="off"
      />

      {showPanel && (
        <div className="orders-suggest" id="orders-suggest">
          {flat.length === 0 ? (
            <div className="orders-suggest__empty">
              <span className="orders-suggest__empty-icon" aria-hidden="true">
                <SearchIcon size={20} />
              </span>
              <p>
                Không có {isOrders ? 'đơn hàng' : 'yêu cầu'} nào khớp với <strong>“{q}”</strong>.
              </p>
              <span>
                {isOrders ? 'Bạn thử gõ mã đơn hoặc tên sản phẩm.' : 'Bạn thử gõ mã yêu cầu hoặc tên sản phẩm.'}
              </span>
            </div>
          ) : (
            <>
              {shownOrders.length > 0 && (
                <div className="orders-suggest__group">
                  <p className="orders-suggest__title">
                    <PackageIcon size={16} /> Đơn hàng
                    <span className="orders-suggest__count">{orderHits.length}</span>
                  </p>
                  <ul role="listbox" aria-label="Đơn hàng khớp">
                    {shownOrders.map((order, i) => {
                      const meta = order.checking ? PAYMENT_CHECKING_STATUS : ORDER_STATUS[order.uiStatus]
                      return (
                        <li key={order.code} role="option" aria-selected={i === active}>
                          <button
                            type="button"
                            className={`orders-suggest__item ${i === active ? 'is-active' : ''}`}
                            onMouseEnter={() => setActive(i)}
                            onClick={() => goTo({ kind: 'order', item: order })}
                          >
                            <img
                              className="orders-suggest__thumb"
                              src={order.lines[0]?.imageUrl}
                              alt=""
                              loading="lazy"
                            />
                            <span className="orders-suggest__info">
                              <span className="orders-suggest__code">
                                <Highlight text={order.displayCode || order.code} query={q} />
                              </span>
                              <span className="orders-suggest__sub">
                                <Highlight text={productNames(order)} query={q} />
                              </span>
                            </span>
                            <span className="orders-suggest__side">
                              <MiniStatus meta={meta} />
                              <strong className="orders-suggest__price">{formatPrice(order.total)}</strong>
                            </span>
                            <ChevronRightIcon size={16} className="orders-suggest__chevron" />
                          </button>
                        </li>
                      )
                    })}
                  </ul>
                </div>
              )}

              {shownRequests.length > 0 && (
                <div className="orders-suggest__group">
                  <p className="orders-suggest__title">
                    <ClipboardIcon size={16} /> Yêu cầu
                    <span className="orders-suggest__count">{requestHits.length}</span>
                  </p>
                  <ul role="listbox" aria-label="Yêu cầu khớp">
                    {shownRequests.map((req, idx) => {
                      // Đi bằng phím mũi tên: yêu cầu nằm sau các đơn hàng
                      const i = shownOrders.length + idx
                      const meta = REQUEST_STATUS[req.status] || REQUEST_STATUS.NEW
                      return (
                        <li key={req.code} role="option" aria-selected={i === active}>
                          <button
                            type="button"
                            className={`orders-suggest__item ${i === active ? 'is-active' : ''}`}
                            onMouseEnter={() => setActive(i)}
                            onClick={() => goTo({ kind: 'request', item: req })}
                          >
                            <span className="orders-suggest__thumb orders-suggest__thumb--icon" aria-hidden="true">
                              <ClipboardIcon size={22} />
                            </span>
                            <span className="orders-suggest__info">
                              <span className="orders-suggest__code">
                                <Highlight text={req.code} query={q} />
                              </span>
                              <span className="orders-suggest__sub">
                                <Highlight text={req.summary} query={q} />
                              </span>
                            </span>
                            <span className="orders-suggest__side">
                              <MiniStatus meta={meta} />
                              <span className="orders-suggest__date">{formatDate(req.receivedAt)}</span>
                            </span>
                            <ChevronRightIcon size={16} className="orders-suggest__chevron" />
                          </button>
                        </li>
                      )
                    })}
                  </ul>
                </div>
              )}

            </>
          )}
        </div>
      )}
    </div>
  )
}
