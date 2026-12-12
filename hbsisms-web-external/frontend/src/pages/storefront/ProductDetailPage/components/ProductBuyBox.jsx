import { useEffect, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import StockBadge from '@/components/storefront/StockBadge/StockBadge'
import {
  ArrowRightIcon,
  CartIcon,
  CheckIcon,
  HeadsetIcon,
  MinusIcon,
  PackageIcon,
  PlusIcon,
  TruckIcon,
} from '@/components/icons/Icons'
import { useCart } from '@/context/CartContext'
import { useToast } from '@/context/ToastContext'
import { useRequireLogin } from '@/hooks/useRequireLogin'
import { formatPrice, formatTrayLabel, roundPriceToThousand } from '@/utils/formatPrice'
import BulkOrderForm from './BulkOrderForm'
import './ProductBuyBox.css'

const BENEFITS = [
  { icon: PackageIcon, text: 'Đóng khay rõ khối lượng' },
  { icon: TruckIcon, text: 'Nhận tại cửa hàng hoặc giao tận nơi' },
  { icon: HeadsetIcon, text: 'Liên hệ cửa hàng khi cần hỗ trợ' },
]

/**
 * Khung mua hàng bên phải trang chi tiết.
 */
export default function ProductBuyBox({ product, variant, onVariantChange, onAddToCart, onBuyNow }) {
  const [quantity, setQuantity] = useState(1)
  const { items: cartItems } = useCart()
  const { showToast } = useToast()
  const navigate = useNavigate()
  const location = useLocation()
  // Khách chưa đăng nhập chỉ xem; thêm giỏ / mua ngay / đặt số lượng lớn → sang đăng nhập.
  const requireLogin = useRequireLogin()
  // Đến từ nút "Đặt số lượng lớn" (thông báo vượt tồn) → mở sẵn form. Đổi key để form mở lại mỗi lần bấm.
  const openBulk = location.state?.openBulk

  const availableTrays = Math.max(0, Number(variant?.stock) || 0)
  const variantInStock = availableTrays > 0
  // Đã có trong giỏ thì chỉ thêm được phần còn lại của tồn.
  const inCart = cartItems
    .filter((row) => String(row.variant?.id) === String(variant?.id))
    .reduce((sum, row) => sum + (Number(row.quantity) || 0), 0)
  const maxQuantity = Math.max(0, availableTrays - inCart)
  const canAdd = maxQuantity > 0
  const tiers = Array.isArray(variant?.tiers) ? variant.tiers : []

  useEffect(() => {
    setQuantity(1)
  }, [variant?.id])

  // Giỏ thay đổi (vừa thêm) thì số đang chọn tự nằm trong giới hạn mới.
  const qty = canAdd ? Math.min(quantity, maxQuantity) : 1

  function warnMax() {
    const max = maxQuantity.toLocaleString('vi-VN')
    const head = !canAdd
      ? 'Giỏ hàng đã có đủ số khay còn hàng.'
      : inCart > 0
        ? `Giỏ đã có ${inCart.toLocaleString('vi-VN')} khay, chỉ thêm được tối đa ${max} khay.`
        : `Tối đa ${max} khay.`
    showToast(head, {
      tone: 'warning',
      description: 'Cần nhiều hơn?',
      duration: 8000,
      action: { label: 'Đặt số lượng lớn vượt tồn', onClick: openBulkOrder },
    })
  }

  // Mở form "Đặt số lượng lớn" ngay trên trang (đổi state của đường dẫn → form mở sẵn + cuộn tới).
  function openBulkOrder() {
    if (!requireLogin('Vui lòng đăng nhập để đặt số lượng lớn.')) return
    navigate(`${location.pathname}${location.search}`, {
      replace: true,
      state: { openBulk: Date.now(), variantId: variant?.id },
    })
  }

  function changeQuantity(newValue) {
    if (!canAdd) {
      setQuantity(1)
      warnMax()
      return
    }
    const wanted = Math.max(1, Math.floor(Number(newValue)) || 1)
    if (wanted > maxQuantity) warnMax()
    setQuantity(Math.min(maxQuantity, wanted))
  }

  function addToCart() {
    if (!requireLogin()) return
    if (!canAdd) warnMax()
    else onAddToCart(qty)
  }

  function buyNow() {
    if (!requireLogin()) return
    if (!canAdd) warnMax()
    else onBuyNow(qty)
  }

  function chooseVariant(nextId) {
    onVariantChange(nextId)
  }

  const subtotal = (variant?.price || 0) * qty
  const eyebrow = product.categoryId === 'che-bien' ? 'HẢI SẢN CHẾ BIẾN' : 'HẢI SẢN SƠ CHẾ'

  return (
    <div className="buy-box">
      <p className="buy-box__eyebrow">{eyebrow}</p>
      <h1 className="buy-box__name">{product.name}</h1>

      <div className="buy-box__status">
        <StockBadge inStock={variantInStock} solid />
        <span className="buy-box__divider" aria-hidden="true" />
        <span>Danh mục: {product.categoryName}</span>
      </div>

      <p className="buy-box__price">
        {formatPrice(variant.price)}
        <span> / khay</span>
      </p>

      {tiers.length > 0 ? (
        <ul className="buy-box__tiers" aria-label="Giá theo số lượng">
          {tiers.map((tier) => {
            const discounted = roundPriceToThousand(
              (variant.price || 0) * (1 - (tier.discountPercent || 0) / 100),
            )
            return (
              <li key={`${tier.minQtyKhay}-${tier.discountPercent}`}>
                Từ {tier.minQtyKhay} khay: <strong>−{tier.discountPercent}%</strong>
                <span> · {formatPrice(discounted)} / khay</span>
              </li>
            )
          })}
        </ul>
      ) : null}

      <p className="buy-box__desc">{product.description}</p>

      <p className="buy-box__label">Quy cách đóng gói</p>
      <div className="buy-box__variants" role="radiogroup" aria-label="Quy cách đóng gói">
        {product.variants.map((v) => {
          const isActive = v.id === variant.id
          const vInStock = (v.stock || 0) > 0
          return (
            <button
              key={v.id}
              type="button"
              role="radio"
              aria-checked={isActive}
              className={`buy-box__variant ${isActive ? 'is-active' : ''} ${!vInStock ? 'is-oos' : ''}`}
              onClick={() => chooseVariant(v.id)}
            >
              {isActive && (
                <span className="buy-box__variant-check">
                  <CheckIcon size={14} />
                </span>
              )}
              {formatTrayLabel(v.weightGrams)}
              {!vInStock ? <span className="buy-box__variant-oos">Hết</span> : null}
            </button>
          )
        })}
      </div>

      <p className="buy-box__label">Số lượng khay</p>
      <div className="buy-box__qty-row">
        <div className="buy-box__qty">
          <button
            type="button"
            aria-label="Giảm"
            disabled={!variantInStock}
            onClick={() => changeQuantity(qty - 1)}
          >
            <MinusIcon />
          </button>
          <input
            type="number"
            min={1}
            max={maxQuantity || 1}
            value={qty}
            disabled={!variantInStock}
            aria-label="Số lượng khay"
            onChange={(e) => changeQuantity(e.target.value)}
          />
          <button
            type="button"
            aria-label="Tăng"
            disabled={!variantInStock}
            onClick={() => changeQuantity(qty + 1)}
          >
            <PlusIcon />
          </button>
        </div>
        {variantInStock ? (
          <p className="buy-box__stock-hint">
            {availableTrays.toLocaleString('vi-VN')} khay có sẵn
          </p>
        ) : null}
      </div>

      <p className="buy-box__subtotal">
        Tạm tính: <strong>{formatPrice(subtotal)}</strong>
      </p>

      <div className="buy-box__actions">
        <button
          type="button"
          className="buy-box__btn is-outline"
          disabled={!variantInStock}
          onClick={addToCart}
        >
          <CartIcon size={24} /> Thêm vào giỏ
        </button>
        <button
          type="button"
          className="buy-box__btn is-solid"
          disabled={!variantInStock}
          onClick={buyNow}
        >
          Mua ngay <ArrowRightIcon size={22} />
        </button>
      </div>

      <BulkOrderForm
        key={openBulk ? `bulk-${openBulk}` : 'bulk'}
        defaultOpen={Boolean(openBulk)}
        productName={product.name}
        variantLabel={formatTrayLabel(variant.weightGrams)}
        variantId={variant.id}
        availableQty={availableTrays}
      />

      <ul className="buy-box__benefits">
        {BENEFITS.map((item) => {
          const Icon = item.icon
          return (
            <li key={item.text}>
              <Icon size={30} />
              <span>{item.text}</span>
            </li>
          )
        })}
      </ul>
    </div>
  )
}
