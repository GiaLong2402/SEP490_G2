import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import PageBanner from '@/components/storefront/PageBanner/PageBanner'
import {
  ArrowLeftIcon,
  ArrowRightIcon,
  MinusIcon,
  PlusIcon,
  TrashIcon,
} from '@/components/icons/Icons'
import { ROUTES, productDetailPath } from '@/constants/routes'
import { useCart } from '@/context/CartContext'
import { useToast } from '@/context/ToastContext'
import MobilePayBar from '@/components/storefront/MobilePayBar/MobilePayBar'
import { formatPrice, formatTrayLabel } from '@/utils/formatPrice'
import './CartPage.css'

/**
 * Rút gọn tên cho khung tóm tắt: "Tôm sú sơ chế" -> "Tôm sú"
 * (lấy 2 chữ đầu)
 */
function shortProductName(name) {
  const words = name.trim().split(/\s+/)
  return words.slice(0, 2).join(' ')
}

/** Chờ khách bấm / gõ xong rồi mới lưu giỏ (ms). */
const SAVE_DELAY = 500

/**
 * Ô số lượng một dòng giỏ — xử lý giống ô số lượng trang chi tiết:
 * nhỏ nhất 1 khay (bỏ sản phẩm thì bấm thùng rác), lớn nhất bằng số khay còn bán được
 * (item.available; null = API cũ, không chặn). Vượt thì tự về mức tối đa và báo góc phải.
 */
function CartQtyControl({ item, onChange }) {
  const max = item.available
  // Số khách đang chọn mà chưa lưu xong; null → hiện số trong giỏ.
  const [draft, setDraft] = useState(null)
  const timer = useRef(null)
  const pending = useRef(null) // số đang chờ lưu (để lưu ngay nếu khách rời trang)
  const { showToast } = useToast()
  const navigate = useNavigate()

  const soldOut = max === 0
  const qty = max > 0 ? Math.min(draft ?? item.quantity, max) : (draft ?? item.quantity)

  useEffect(() => () => window.clearTimeout(timer.current), [])

  // Giỏ đang nhiều hơn số còn bán được (thêm từ trước / hàng vừa bán bớt) → tự chỉnh về mức tối đa.
  const overStock = max != null && max > 0 && item.quantity > max
  useEffect(() => {
    if (!overStock) return
    onChange(max)
    showToast(`${item.name} chỉ còn ${max.toLocaleString('vi-VN')} khay, giỏ hàng đã được chỉnh lại.`, {
      tone: 'warning',
    })
    // Chỉ chạy khi số trong giỏ / số còn bán thay đổi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [overStock, max, item.quantity])

  function warnMax() {
    // Nút trong thông báo → sang trang sản phẩm, chọn sẵn đúng quy cách, mở sẵn form "Đặt số lượng lớn".
    // (Thông báo nằm ngoài Router nên chuyển trang bằng navigate, không đặt <Link>.)
    showToast(`Tối đa ${max.toLocaleString('vi-VN')} khay.`, {
      tone: 'warning',
      description: 'Cần nhiều hơn?',
      duration: 8000,
      action: {
        label: 'Đặt số lượng lớn vượt tồn',
        onClick: () => {
          if (timer.current !== null) {
            window.clearTimeout(timer.current)
            save(pending.current)
          }
          navigate(productDetailPath(item.slug), {
            state: { openBulk: Date.now(), variantId: item.variant.id },
          })
        },
      },
    })
  }

  async function save(next) {
    timer.current = null
    if (next !== item.quantity) await onChange(next)
    setDraft((d) => (d === next ? null : d))
  }

  function changeQuantity(newValue) {
    const wanted = Math.max(1, Math.floor(Number(newValue)) || 1)
    let next = wanted
    if (max != null && max > 0 && wanted > max) {
      next = max
      warnMax()
    }
    setDraft(next)
    pending.current = next
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(() => save(next), SAVE_DELAY)
  }

  function saveNow() {
    if (timer.current === null || draft === null) return
    window.clearTimeout(timer.current)
    save(draft)
  }

  return (
    <div className="cart-row__qty">
      <div className="cart-stepper">
        <button
          type="button"
          aria-label="Giảm số lượng"
          disabled={soldOut}
          onClick={() => changeQuantity(qty - 1)}
        >
          <MinusIcon />
        </button>
        <input
          type="number"
          min={1}
          max={max || undefined}
          aria-label={`Số lượng khay ${item.name}`}
          value={qty}
          disabled={soldOut}
          onChange={(e) => changeQuantity(e.target.value)}
          onBlur={saveNow}
          onKeyDown={(e) => {
            if (e.key === 'Enter') e.currentTarget.blur()
          }}
        />
        <button
          type="button"
          aria-label="Tăng số lượng"
          disabled={soldOut}
          onClick={() => changeQuantity(qty + 1)}
        >
          <PlusIcon />
        </button>
      </div>

      {/* Giữ lại: hết hàng là tình trạng của dòng, không phải lỗi lúc bấm. */}
      {soldOut ? <p className="cart-row__qty-note">Đã hết hàng</p> : null}
    </div>
  )
}

/**
 * TRANG GIỎ HÀNG — /gio-hang
 *
 *   ┌──────────────────────────────┬─────────────────┐
 *   │ Bảng sản phẩm (cart-box)     │ Tóm tắt         │
 *   │  - mỗi dòng: ảnh, tên, giá,  │ (cart-summary)  │
 *   │    số lượng, thành tiền, xóa │  - danh sách    │
 *   │  - chân: tiếp tục / xóa hết  │  - tổng tiền    │
 *   │                              │  - nút Thanh toán│
 *   └──────────────────────────────┴─────────────────┘
 */
export default function CartPage() {
  const { items, totalItems, totalAmount, loading, error, updateQuantity, removeItem, clearCart } =
    useCart()
  const navigate = useNavigate()
  const [busy, setBusy] = useState(false)

  function handleCheckout() {
    navigate(ROUTES.CHECKOUT)
  }

  async function run(action) {
    setBusy(true)
    try {
      await action()
      return true
    } catch {
      // error đã hiện qua CartContext.error
      return false
    } finally {
      setBusy(false)
    }
  }

  const showMobilePay = !loading && items.length > 0

  return (
    <div className={`cart-page${showMobilePay ? ' page--mobile-pay' : ''}`}>
      <PageBanner
        title="Giỏ hàng của bạn"
        breadcrumbs={[{ label: 'Trang chủ', to: ROUTES.HOME }, { label: 'Giỏ hàng' }]}
      />

      <div className="container cart-page__body">
        {error ? <p className="cart-page__error">{error}</p> : null}
        {loading ? <p className="cart-page__loading">Đang tải giỏ hàng…</p> : null}

        {/* ----- Giỏ trống ----- */}
        {!loading && items.length === 0 && (
          <div className="cart-empty">
            <p>Giỏ hàng đang trống.</p>
            <Link to={ROUTES.PRODUCTS} className="btn btn--secondary">
              Xem sản phẩm
            </Link>
          </div>
        )}

        {/* ----- Có sản phẩm ----- */}
        {!loading && items.length > 0 && (
          <div className="cart-layout">
            {/* ===== TRÁI: bảng sản phẩm ===== */}
            <div>
              <p className="cart-count">
                {items.length} sản phẩm • {totalItems} khay
              </p>

              <section className="cart-box" aria-label="Danh sách sản phẩm trong giỏ">
                {/* Hàng tiêu đề (ẩn trên mobile) */}
                <div className="cart-box__head" aria-hidden="true">
                  <span>Sản phẩm</span>
                  <span className="is-center">Đơn giá</span>
                  <span className="is-center">Số lượng</span>
                  <span className="is-center">Thành tiền</span>
                  <span />
                </div>

                <ul>
                  {items.map((item) => (
                    <li key={item.key} className="cart-row">
                      {/* Cột 1: ảnh + tên + quy cách */}
                      <div className="cart-product">
                        <Link to={productDetailPath(item.slug)} className="cart-product__img">
                          <img src={item.image} alt="" />
                        </Link>
                        <div>
                          <Link to={productDetailPath(item.slug)} className="cart-product__name">
                            {item.name}
                          </Link>
                          <p className="cart-product__variant">
                            {formatTrayLabel(item.variant.weightGrams)}
                          </p>
                        </div>
                      </div>

                      {/* Cột 2: đơn giá ("cart-label" chỉ hiện trên mobile) */}
                      <p className="cart-row__unit">
                        <span className="cart-label">Đơn giá</span>
                        {formatPrice(item.unitPrice ?? item.variant.price)}
                      </p>

                      {/* Cột 3: tăng / giảm / gõ số lượng */}
                      <CartQtyControl
                        item={item}
                        onChange={(qty) => run(() => updateQuantity(item.key, qty))}
                      />

                      {/* Cột 4: thành tiền từ API (PriceResolver) */}
                      <p className="cart-row__total">
                        <span className="cart-label">Thành tiền</span>
                        {formatPrice(item.lineTotal ?? item.variant.price * item.quantity)}
                      </p>

                      {/* Cột 5: nút xóa */}
                      <button
                        type="button"
                        className="cart-row__remove"
                        aria-label={`Xóa ${item.name}`}
                        disabled={busy}
                        onClick={() => run(() => removeItem(item.key))}
                      >
                        <TrashIcon size={22} />
                      </button>
                    </li>
                  ))}
                </ul>

                {/* Chân bảng */}
                <div className="cart-box__foot">
                  <Link to={ROUTES.PRODUCTS} className="cart-continue">
                    <ArrowLeftIcon size={22} />
                    Tiếp tục mua sắm
                  </Link>
                  <button
                    type="button"
                    className="cart-clear"
                    disabled={busy}
                    onClick={() => run(() => clearCart())}
                  >
                    <TrashIcon size={18} />
                    Xóa giỏ hàng
                  </button>
                </div>
              </section>
            </div>

            {/* ===== PHẢI: tóm tắt giỏ hàng ===== */}
            <aside className="cart-summary" aria-labelledby="cart-summary-title">
              <h2 id="cart-summary-title">Tóm tắt giỏ hàng</h2>

              {/* Mỗi sản phẩm là 1 thẻ trắng nhỏ */}
              <ul className="cart-summary__list">
                {items.map((item) => (
                  <li key={item.key} className="cart-summary__item">
                    <img src={item.image} alt="" />
                    <p>
                      <strong>{shortProductName(item.name)}</strong>
                      <span> · {item.quantity} khay</span>
                    </p>
                    <span className="cart-summary__item-price">
                      {formatPrice(item.lineTotal ?? item.variant.price * item.quantity)}
                    </span>
                  </li>
                ))}
              </ul>

              <div className="cart-summary__rows">
                <p>
                  <span>Tạm tính ({totalItems} khay)</span>
                  <strong>{formatPrice(totalAmount)}</strong>
                </p>
                <p>
                  <span>Phí giao hàng</span>
                  <span>Tính ở bước sau</span>
                </p>
              </div>

              <div className="cart-summary__total">
                <span>Tổng tạm tính</span>
                <strong>{formatPrice(totalAmount)}</strong>
              </div>
              <p className="cart-summary__hint">Chưa bao gồm phí giao hàng.</p>

              <button
                type="button"
                className="cart-summary__pay cart-summary__pay--in-aside"
                onClick={handleCheckout}
              >
                Thanh toán
                <ArrowRightIcon size={22} />
              </button>
            </aside>
          </div>
        )}
      </div>

      {showMobilePay && (
        <MobilePayBar
          totalLabel="Tổng tạm tính"
          totalAmount={formatPrice(totalAmount)}
          buttonLabel="Thanh toán"
          onClick={handleCheckout}
          disabled={busy}
          loading={busy}
        />
      )}
    </div>
  )
}
