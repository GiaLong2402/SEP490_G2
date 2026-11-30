import { Link } from 'react-router-dom'
import StockBadge from '@/components/storefront/StockBadge/StockBadge'
import CartIconButton from '@/components/storefront/CartIconButton/CartIconButton'
import { productDetailPath } from '@/constants/routes'
import { formatPrice } from '@/utils/formatPrice'
import { useCart } from '@/context/CartContext'
import { useToast } from '@/context/ToastContext'
import { useRequireLogin } from '@/hooks/useRequireLogin'
import './ProductCard.css'

/**
 * Card sản phẩm dùng chung.
 *
 * props:
 * - product: object sản phẩm đầy đủ (có variants) HOẶC listing item
 * - variant: biến thể đang hiển thị (nếu không truyền sẽ lấy default)
 * - cartVariant: 'icon' | 'full'
 */
export default function ProductCard({
  product,
  variant,
  cartVariant = 'icon',
  showWeight = true,
  /**
   * Tỉ lệ khung ảnh:
   * - 'standard'  (5:4)   trang Sản phẩm
   * - 'landscape' (1.55:1) trang chủ - Sản phẩm nổi bật
   * - 'wide'      (2.4:1)  trang chi tiết - Sản phẩm liên quan
   */
  imageRatio = 'standard',
}) {
  const { addToCart } = useCart()
  const { showToast } = useToast()
  const requireLogin = useRequireLogin()

  // Hỗ trợ cả product đầy đủ và listing item (1 SP nhiều quy cách).
  const packs = product.variants?.length
    ? product.variants
    : [variant || product.variant].filter(Boolean)
  const displayVariant = variant || product.variant || packs[0]
  const slug = product.slug
  const name = product.name
  const image = product.primaryImageUrl
  const inStock =
    product.inStock !== false &&
    packs.some((v) => v.stock == null || v.stock > 0)
  const minPrice =
    product.minPrice != null
      ? product.minPrice
      : packs.length
        ? Math.min(...packs.map((v) => Number(v.price) || 0))
        : Number(displayVariant?.price) || 0
  const maxPrice =
    product.maxPrice != null
      ? product.maxPrice
      : packs.length
        ? Math.max(...packs.map((v) => Number(v.price) || 0))
        : minPrice
  const multiPack = packs.length > 1
  const packMeta = multiPack
    ? packs.map((v) => v.label).filter(Boolean).join(' · ')
    : displayVariant?.label
  const showFromPrice = multiPack && minPrice !== maxPrice

  function handleAdd(e) {
    e.preventDefault()
    e.stopPropagation()
    if (!inStock || !displayVariant) return
    // Khách chưa đăng nhập: sang trang đăng nhập, xong quay lại trang đang xem.
    if (!requireLogin()) return

    // Listing item: gửi đủ variants để trang giỏ/chi tiết chọn lại quy cách.
    const cartProduct = product.variants
      ? product
      : {
          id: product.productId || product.id,
          slug,
          name,
          primaryImageUrl: image,
          variants: packs,
        }

    addToCart({ product: cartProduct, variant: displayVariant, quantity: 1 })
      .then(({ alreadyInCart }) =>
        showToast(
          alreadyInCart
            ? 'Đã cập nhật số lượng trong giỏ hàng'
            : 'Sản phẩm đã được thêm vào giỏ hàng',
        ),
      )
      .catch((err) => showToast(err?.message || 'Không thêm được vào giỏ hàng'))
  }

  const cartLabel = `Thêm ${name}${displayVariant ? ` ${displayVariant.label}` : ''} vào giỏ`

  return (
    <article className={`product-card product-card--${imageRatio}`}>
      <Link to={productDetailPath(slug)} className="product-card__media">
        <img src={image} alt={name} loading="lazy" width={400} height={400} />
        <StockBadge inStock={inStock} solid className="product-card__badge" />
      </Link>

      <div className="product-card__body">
        <Link to={productDetailPath(slug)} className="product-card__name">
          {name}
        </Link>

        {showWeight && packMeta ? <p className="product-card__meta">{packMeta}</p> : null}

        <div
          className={`product-card__footer ${
            cartVariant === 'full' ? 'product-card__footer--stack' : ''
          }`}
        >
          <p className="product-card__price">
            {showFromPrice ? (
              <>
                <span className="product-card__price-from">Từ </span>
                {formatPrice(minPrice)}
              </>
            ) : (
              formatPrice(displayVariant?.price ?? minPrice)
            )}
            <span> / khay</span>
          </p>

          <CartIconButton
            variant={cartVariant}
            label={cartLabel}
            disabled={!inStock}
            onClick={handleAdd}
          />
        </div>
      </div>
    </article>
  )
}
