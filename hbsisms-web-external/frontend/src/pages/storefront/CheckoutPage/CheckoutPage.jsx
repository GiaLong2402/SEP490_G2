import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import PageBanner from '@/components/storefront/PageBanner/PageBanner'
import AddressFormDialog from '@/components/storefront/AddressFormDialog/AddressFormDialog'
import LoadState from '@/components/ui/LoadState'
import Modal from '@/components/ui/Modal'
import Button from '@/components/ui/Button'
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
import { ROUTES } from '@/constants/routes'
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
  const paysCarrier = Boolean(
    shippingQuote?.customerPaysCarrier || String(shippingQuote?.handler || '').toLowerCase() === 'bus',
  )
  const carrierFeeRef = Number(shippingQuote?.feeBeforeWaiver ?? 0)
  const busNotice =
    shippingQuote?.notice
    || 'Bạn chỉ thanh toán tiền hàng trên web, cước nhà xe thanh toán trực tiếp khi nhận hàng.'

  const canPlace = (!isDelivery || Boolean(selectedAddress)) && !placing && !shippingBlocked
  const blockHint = !canPlace
    ? shippingBlocked
      ? shippingQuote?.blockReason || 'Không thể giao tới địa chỉ này.'
      : isDelivery && !selectedAddress
        ? 'Thêm địa chỉ nhận hàng để đặt hàng.'
        : ''
    : ''

  const [busConsentOpen, setBusConsentOpen] = useState(false)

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
      setBusConsentOpen(false)
      setPlaced(result)
      clearCart()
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

  function requestPlaceOrder() {
    if (!canPlace) return
    if (paysCarrier) {
      setBusConsentOpen(true)
      return
    }
    void placeOrder()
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
                <strong>Thanh toán qua PayOS</strong>
                <span>Quét mã QR hoặc chuyển khoản ngân hàng sau khi đặt hàng</span>
              </span>
              <span className="checkout-radio is-checked" aria-hidden="true" />
            </div>
            <p className="checkout-hold">
              <ClockIcon size={18} />
              Hàng được giữ cho bạn trong thời gian thanh toán.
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
              <span>{isDelivery && paysCarrier ? 'Cước nhà xe' : 'Phí giao hàng'}</span>
              <strong>
                {!isDelivery
                  ? 'Miễn phí'
                  : !shippingQuote
                    ? 'Đang tính…'
                    : paysCarrier
                      ? formatPrice(carrierFeeRef)
                      : shippingQuote.waived
                        ? 'Miễn phí'
                        : shipping
                          ? formatPrice(shipping)
                          : 'Miễn phí'}
              </strong>
            </p>
            {isDelivery && paysCarrier && (
              <div className="checkout-sum__bus-alert" role="status">
                <strong>Lưu ý đơn gửi nhà xe</strong>
                <p>{busNotice}</p>
              </div>
            )}
            {isDelivery && shippingQuote?.notice && !paysCarrier && (
              <p className="checkout-sum__notice">{shippingQuote.notice}</p>
            )}
          </div>

          <div className="cart-summary__total">
            <span>Tổng thanh toán{paysCarrier ? ' (tiền hàng)' : ''}</span>
            <strong>{formatPrice(total)}</strong>
          </div>

          <button
            type="button"
            className="cart-summary__pay checkout-sum__pay"
            disabled={!canPlace}
            onClick={requestPlaceOrder}
          >
            {placing ? 'Đang tạo đơn…' : 'Đặt hàng và thanh toán'}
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
            Thanh toán an toàn qua PayOS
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

      <Modal
        open={busConsentOpen}
        onClose={() => !placing && setBusConsentOpen(false)}
        title="Xác nhận gửi hàng qua nhà xe"
        description="Đơn giao xa (trên 30 km) sẽ được cửa hàng gửi qua nhà xe."
        icon={<TruckIcon size={22} />}
        tone="warning"
        busy={placing}
        size="sm"
        footer={
          <>
            <Button variant="ghost" disabled={placing} onClick={() => setBusConsentOpen(false)}>
              Quay lại
            </Button>
            <Button variant="primary" disabled={placing} onClick={() => void placeOrder()}>
              {placing ? 'Đang tạo đơn…' : 'Đã hiểu, tiếp tục thanh toán'}
            </Button>
          </>
        }
      >
        <ul className="checkout-bus-modal__list">
          <li>
            Trên web bạn chỉ thanh toán <strong>tiền hàng</strong>
            {totalAmount > 0 ? ` (${formatPrice(totalAmount)})` : ''}.
          </li>
          <li>
            <strong>Cước nhà xe</strong>
            {carrierFeeRef > 0 ? ` là ${formatPrice(carrierFeeRef)}` : ''} — thanh toán trực tiếp khi nhận
            hàng, không thu trên web.
          </li>
          <li>
            Sau khi cửa hàng gửi hàng, theo dõi đơn để biết <strong>điểm nhận</strong> và số điện thoại nhà
            xe.
          </li>
        </ul>
      </Modal>
    </div>
  )
}
