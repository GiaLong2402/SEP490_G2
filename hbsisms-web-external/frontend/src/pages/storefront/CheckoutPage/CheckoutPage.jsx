import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import PageBanner from '@/components/storefront/PageBanner/PageBanner'
import AddressFormDialog from '@/components/storefront/AddressFormDialog/AddressFormDialog'
import LoadState from '@/components/ui/LoadState'
import {
  ArrowLeftIcon,
  ArrowRightIcon,
  CheckIcon,
  ClockIcon,
  MapPinIcon,
  PencilIcon,
  PlusIcon,
  QrIcon,
  ShieldIcon,
  StoreIcon,
  TruckIcon,
} from '@/components/icons/Icons'
import { addressesApi } from '@/api/addresses'
import { checkoutApi, newIdempotencyKey } from '@/api/checkout'
import { shippingApi } from '@/api/shipping'
import { ROUTES, orderDetailPath } from '@/constants/routes'
import { useAuth } from '@/context/AuthContext'
import { useCart } from '@/context/CartContext'
import { useAsync } from '@/hooks/useAsync'
import { formatPrice, formatTrayLabel } from '@/utils/formatPrice'
import PaymentStep from './PaymentStep'
import StockShortageDialog from './StockShortageDialog'
import './CheckoutPage.css'

// TODO: thay bằng địa chỉ thật của cửa hàng
const STORE_ADDRESS = 'Cửa hàng Hải sản Hòa Bình, Hải Phòng'

export default function CheckoutPage() {
  const navigate = useNavigate()
  const { user, isLoggedIn } = useAuth()
  const { items, totalItems, totalAmount, clearCart, updateQuantity, removeItem } = useCart()

  const [method, setMethod] = useState('delivery')
  const [selectedAddressId, setSelectedAddressId] = useState(null)
  const [addrDialog, setAddrDialog] = useState(null) // null | { address? }
  const [note, setNote] = useState('')

  const [placing, setPlacing] = useState(false)
  const [placeError, setPlaceError] = useState('')
  const [cartNotice, setCartNotice] = useState('')
  const [shortages, setShortages] = useState(null)
  const [placed, setPlaced] = useState(null) // { order, payment } sau POST /checkout
  // 1 key cho 1 lần đặt: bấm lại / mạng chập chờn → backend vẫn chỉ tạo 1 đơn
  const idemKey = useRef(null)

  const addressesQuery = useAsync(
    (signal) => (isLoggedIn ? addressesApi.list(signal) : Promise.resolve([])),
    [isLoggedIn],
  )
  const addresses = addressesQuery.data || []
  const selectedAddress =
    addresses.find((a) => a.id === selectedAddressId) || addresses.find((a) => a.isDefault) || addresses[0] || null

  const isDelivery = method === 'delivery'
  const [shippingQuote, setShippingQuote] = useState(null)

  useEffect(() => {
    if (!isDelivery || !selectedAddress?.id) {
      setShippingQuote(null)
      return
    }
    const ac = new AbortController()
    shippingApi
      .quote({ addressId: selectedAddress.id, subtotal: totalAmount }, ac.signal)
      .then(setShippingQuote)
      .catch(() => setShippingQuote(null))
    return () => ac.abort()
  }, [isDelivery, selectedAddress?.id, totalAmount])

  const shipping = isDelivery ? Number(shippingQuote?.fee ?? 0) : 0
  const total = totalAmount + shipping
  const shippingBlocked = isDelivery && shippingQuote && shippingQuote.allowed === false
  const requiresManualQuote = isDelivery && Boolean(shippingQuote?.requiresManualQuote)

  const canPlace = (!isDelivery || Boolean(selectedAddress)) && !placing && !shippingBlocked
  const blockHint = !canPlace
    ? shippingBlocked
      ? shippingQuote?.blockReason || 'Không thể giao tới địa chỉ này.'
      : isDelivery && !selectedAddress
        ? 'Thêm địa chỉ nhận hàng để đặt hàng.'
        : ''
    : ''

  async function placeOrder() {
    if (!canPlace) return
    setPlacing(true)
    setPlaceError('')
    if (!idemKey.current) idemKey.current = newIdempotencyKey()
    try {
      const result = await checkoutApi.create(
        items,
        {
          fulfillmentMethod: isDelivery ? 'SHOP_DELIVERY' : 'PICKUP',
          shipAddressId: isDelivery ? selectedAddress.id : null,
          requestedDate: null,
          timeWindow: null,
          note: note.trim() || null,
        },
        idemKey.current,
      )
      idemKey.current = null
      clearCart()
      if (!result.payment) {
        navigate(orderDetailPath(result.order.code), {
          replace: true,
          state: { shippingQuoteRequested: true },
        })
        return
      }
      setPlaced(result)
      window.scrollTo({ top: 0, behavior: 'smooth' })
    } catch (err) {
      if (err.status === 409 && err.payload?.shortages?.length) {
        idemKey.current = null
        setShortages(err.payload.shortages)
      } else {
        setPlaceError(err.message || 'Không đặt được đơn. Vui lòng thử lại.')
      }
    } finally {
      setPlacing(false)
    }
  }

  function reduceToAvailable(rows) {
    rows.forEach(({ item, availableQty }) => {
      if (availableQty > 0) updateQuantity(item.key, availableQty)
      else removeItem(item.key)
    })
    setShortages(null)
    setCartNotice('Đã cập nhật giỏ hàng theo số còn hàng. Kiểm tra lại rồi bấm Đặt hàng và thanh toán.')
  }

  const banner = (
    <PageBanner
      title="Thanh toán"
      breadcrumbs={[
        { label: 'Trang chủ', to: ROUTES.HOME },
        { label: 'Giỏ hàng', to: ROUTES.CART },
        { label: 'Thanh toán' },
      ]}
    />
  )

  /* Đơn đã tạo → quét QR PayOS */
  if (placed) {
    return (
      <div className="checkout-page">
        {banner}
        <div className="container checkout-page__body">
          <PaymentStep order={placed.order} payment={placed.payment} />
        </div>
      </div>
    )
  }

  /* Giỏ trống / chưa đăng nhập */
  if (items.length === 0 || !isLoggedIn) {
    return (
      <div className="checkout-page">
        {banner}
        <div className="container checkout-page__body">
          <div className="checkout-done">
            {items.length === 0 ? (
              <>
                <h2>Giỏ hàng đang trống</h2>
                <p>{cartNotice ? 'Các sản phẩm trong giỏ đã hết hàng.' : 'Hãy chọn sản phẩm trước khi thanh toán.'}</p>
                <div className="checkout-done__actions">
                  <Link to={ROUTES.PRODUCTS} className="btn btn--primary btn--pill">
                    Xem sản phẩm
                  </Link>
                </div>
              </>
            ) : (
              <>
                <h2>Đăng nhập để thanh toán</h2>
                <p>Bạn cần đăng nhập để cửa hàng xác nhận đơn và giao hàng đúng địa chỉ.</p>
                <div className="checkout-done__actions">
                  <button
                    type="button"
                    className="btn btn--primary btn--pill"
                    onClick={() => navigate(ROUTES.LOGIN, { state: { from: ROUTES.CHECKOUT } })}
                  >
                    Đăng nhập
                  </button>
                  <Link to={ROUTES.CART} className="btn btn--ghost btn--pill">
                    Quay lại giỏ hàng
                  </Link>
                </div>
              </>
            )}
          </div>
        </div>
      </div>
    )
  }

  return (
    <div className="checkout-page">
      {banner}

      <div className="container checkout-page__body cart-layout">
        <div className="checkout-main">
          {/* Cách nhận + địa chỉ */}
          <section className="checkout-card">
            <h2 className="checkout-card__title">
              <TruckIcon size={22} /> Cách nhận hàng
            </h2>
            <div className="checkout-options" role="radiogroup" aria-label="Cách nhận hàng">
              {[
                { id: 'delivery', title: 'Giao tận nơi', desc: 'Phí giao tính theo địa chỉ', Icon: TruckIcon },
                { id: 'pickup', title: 'Nhận tại cửa hàng', desc: 'Miễn phí · Đến lấy tại Hòa Bình', Icon: StoreIcon },
              ].map(({ id, title, desc, Icon }) => (
                <button
                  key={id}
                  type="button"
                  role="radio"
                  aria-checked={method === id}
                  className={`checkout-option ${method === id ? 'is-active' : ''}`}
                  onClick={() => setMethod(id)}
                >
                  <span className="checkout-option__icon">
                    <Icon size={24} />
                  </span>
                  <span className="checkout-option__text">
                    <strong>{title}</strong>
                    <span>{desc}</span>
                  </span>
                  <span className="checkout-radio" aria-hidden="true" />
                </button>
              ))}
            </div>

            <div className="checkout-card__divider" />

            {isDelivery ? (
              <>
                <div className="checkout-card__row">
                  <h2 className="checkout-card__title">
                    <MapPinIcon size={22} /> Địa chỉ nhận hàng
                  </h2>
                  {!addressesQuery.loading && !addressesQuery.error && (
                    <button type="button" className="checkout-link" onClick={() => setAddrDialog({})}>
                      <PlusIcon size={16} /> Thêm địa chỉ
                    </button>
                  )}
                </div>

                <LoadState
                  loading={addressesQuery.loading}
                  error={addressesQuery.error}
                  onRetry={addressesQuery.reload}
                  empty={addresses.length === 0}
                  emptyText="Bạn chưa có địa chỉ nhận hàng."
                  emptyAction={
                    <button type="button" className="btn btn--primary btn--pill" onClick={() => setAddrDialog({})}>
                      <PlusIcon size={18} /> Thêm địa chỉ
                    </button>
                  }
                >
                  <div className="checkout-addresses" role="radiogroup" aria-label="Địa chỉ nhận hàng">
                    {addresses.map((a) => {
                      const active = selectedAddress?.id === a.id
                      return (
                        <div key={a.id} className={`checkout-address ${active ? 'is-active' : ''}`}>
                          <button
                            type="button"
                            role="radio"
                            aria-checked={active}
                            className="checkout-address__pick"
                            onClick={() => setSelectedAddressId(a.id)}
                          >
                            <span className={`checkout-radio ${active ? 'is-checked' : ''}`} aria-hidden="true" />
                            <span className="checkout-address__text">
                              {a.isDefault && (
                                <span className="checkout-address__tag">
                                  <CheckIcon size={13} /> Mặc định
                                </span>
                              )}
                              <strong>
                                {a.recipientName} · {a.phone || 'Chưa có SĐT'}
                              </strong>
                              <span>{a.fullText}</span>
                            </span>
                          </button>
                          <button type="button" className="checkout-link" onClick={() => setAddrDialog({ address: a })}>
                            <PencilIcon size={16} /> Sửa
                          </button>
                        </div>
                      )
                    })}
                  </div>
                </LoadState>
              </>
            ) : (
              <>
                <h2 className="checkout-card__title">
                  <StoreIcon size={22} /> Nơi nhận hàng
                </h2>
                <div className="checkout-address is-active">
                  <span className="checkout-address__text">
                    <strong>{STORE_ADDRESS}</strong>
                    <span>Cửa hàng sẽ báo khi hàng sẵn sàng để bạn đến lấy.</span>
                  </span>
                </div>
              </>
            )}

            <label className="checkout-note">
              <span>Ghi chú cho cửa hàng (không bắt buộc)</span>
              <textarea
                rows={2}
                value={note}
                onChange={(e) => setNote(e.target.value)}
                placeholder="Ví dụ: gọi trước khi giao, để hàng ở bảo vệ…"
              />
            </label>
          </section>

          {/* Phương thức thanh toán */}
          <section className="checkout-card">
            <h2 className="checkout-card__title">Phương thức thanh toán</h2>
            <div className="checkout-option is-active checkout-option--static">
              <span className="checkout-option__icon">
                <QrIcon size={24} />
              </span>
              <span className="checkout-option__text">
                <strong>{requiresManualQuote ? 'Thanh toán sau khi có báo giá cước' : 'Thanh toán qua PayOS'}</strong>
                <span>
                  {requiresManualQuote
                    ? 'Cửa hàng sẽ báo cước nhà xe để bạn xác nhận trước khi thanh toán'
                    : 'Quét mã QR hoặc chuyển khoản ngân hàng sau khi đặt hàng'}
                </span>
              </span>
              <span className="checkout-radio is-checked" aria-hidden="true" />
            </div>
            <p className="checkout-hold">
              <ClockIcon size={18} />
              {requiresManualQuote
                ? 'Cửa hàng sẽ liên hệ và gửi báo giá cước nhà xe sớm nhất.'
                : 'Hàng được giữ cho bạn trong thời gian thanh toán.'}
            </p>
          </section>

          <button type="button" className="checkout-back" onClick={() => navigate(ROUTES.CART)}>
            <ArrowLeftIcon size={20} />
            Quay lại giỏ hàng
          </button>
        </div>

        {/* Tóm tắt đơn + sản phẩm */}
        <aside className="cart-summary" aria-labelledby="checkout-summary-title">
          <h2 id="checkout-summary-title">Đơn hàng của bạn</h2>

          {cartNotice && (
            <p className="checkout-sum__notice" role="status">
              {cartNotice}
            </p>
          )}
          {requiresManualQuote && (
            <p className="checkout-sum__notice" role="status">
              Địa chỉ này cần giao qua nhà xe. Cửa hàng sẽ báo cước để bạn đồng ý trước khi thanh toán.
            </p>
          )}

          <ul className="cart-summary__list">
            {items.map((item) => (
              <li key={item.key} className="cart-summary__item">
                <img src={item.image} alt="" />
                <p>
                  <strong>{item.name}</strong>
                  <span className="checkout-sum__variant">
                    {formatTrayLabel(item.variant.weightGrams)} × {item.quantity}
                  </span>
                </p>
                <span className="cart-summary__item-price">{formatPrice(item.variant.price * item.quantity)}</span>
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
              <strong>
                {isDelivery
                  ? requiresManualQuote
                    ? 'Cửa hàng sẽ báo giá'
                    : shippingQuote?.waived
                    ? 'Miễn phí'
                    : shipping
                      ? formatPrice(shipping)
                      : shippingQuote
                        ? 'Miễn phí'
                        : 'Đang tính…'
                  : 'Miễn phí'}
              </strong>
            </p>
            {isDelivery && shippingQuote?.waived && (
              <p className="checkout-sum__hint">Cửa hàng chịu {formatPrice(shippingQuote.waivedAmount)}</p>
            )}
            {isDelivery && !requiresManualQuote && shippingQuote?.notice && (
              <p className="checkout-sum__hint">{shippingQuote.notice}</p>
            )}
          </div>

          <div className="cart-summary__total">
            <span>{requiresManualQuote ? 'Tạm tính tiền hàng' : 'Tổng thanh toán'}</span>
            <strong>{formatPrice(requiresManualQuote ? totalAmount : total)}</strong>
          </div>

          <button
            type="button"
            className="cart-summary__pay checkout-sum__pay"
            disabled={!canPlace}
            onClick={placeOrder}
          >
            {placing
              ? 'Đang tạo đơn…'
              : requiresManualQuote
                ? 'Gửi yêu cầu báo giá cước'
                : 'Đặt hàng và thanh toán'}
            <ArrowRightIcon size={22} />
          </button>
          {blockHint && <p className="checkout-sum__block">{blockHint}</p>}
          {placeError && (
            <p className="checkout-sum__block" role="alert">
              {placeError}
            </p>
          )}

          <p className="checkout-sum__secure">
            <ShieldIcon size={18} />
            {requiresManualQuote ? 'Chỉ thanh toán sau khi bạn đồng ý cước' : 'Thanh toán an toàn qua PayOS'}
          </p>
        </aside>
      </div>

      {addrDialog && (
        <AddressFormDialog
          key={addrDialog.address?.id || 'new'}
          open
          address={addrDialog.address || null}
          forceDefault={addresses.length === 0}
          defaults={{ recipientName: user?.name || '', phone: user?.phone || '' }}
          onClose={() => setAddrDialog(null)}
          onSaved={(saved) => {
            setSelectedAddressId(saved.id)
            addressesQuery.reload()
          }}
        />
      )}

      {shortages && (
        <StockShortageDialog
          shortages={shortages}
          items={items}
          onReduce={reduceToAvailable}
          onClose={() => setShortages(null)}
        />
      )}
    </div>
  )
}
