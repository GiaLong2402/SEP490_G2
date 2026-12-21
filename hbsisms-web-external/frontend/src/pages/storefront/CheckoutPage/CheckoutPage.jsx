import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import PageBanner from '@/components/storefront/PageBanner/PageBanner'
import AddressFormDialog from '@/components/storefront/AddressFormDialog/AddressFormDialog'
import LoadState from '@/components/ui/LoadState'
import Modal from '@/components/ui/Modal'
import Button from '@/components/ui/Button'
import IconAction from '@/components/ui/IconAction'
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
import ShippingFeeTableDialog from '@/components/storefront/ShippingFeeTableDialog/ShippingFeeTableDialog'
import AddressDistance, { DISTANCE_TOOLTIP, formatKm } from '@/components/storefront/AddressDistance/AddressDistance'
import { ROUTES } from '@/constants/routes'
import { useAuth } from '@/context/AuthContext'
import { useCart } from '@/context/CartContext'
import { useAsync } from '@/hooks/useAsync'
import { useStorePolicySettings } from '@/hooks/useStorePolicySettings'
import { storePhoneHref } from '@/content/storePolicies'
import { formatPrice, formatTrayLabel } from '@/utils/formatPrice'
import PaymentStep from './PaymentStep'
import MobilePayBar from '@/components/storefront/MobilePayBar/MobilePayBar'
import StockShortageDialog from './StockShortageDialog'
import './CheckoutPage.css'

export default function CheckoutPage() {
  const navigate = useNavigate()
  const { settings: store } = useStorePolicySettings()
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
  /** Báo giá theo từng địa chỉ (cùng API tính phí) → chip km + cách giao trên mỗi thẻ địa chỉ. */
  const [quotesById, setQuotesById] = useState({})
  const addressIdsKey = addresses.map((a) => a.id).join(',')

  useEffect(() => {
    if (!isDelivery || !addressIdsKey) {
      setQuotesById({})
      return
    }
    const ac = new AbortController()
    setQuotesById({})
    addressIdsKey.split(',').forEach((id) => {
      shippingApi
        .quote({ addressId: id, subtotal: totalAmount }, ac.signal)
        .then((q) => setQuotesById((prev) => ({ ...prev, [id]: q })))
        .catch(() => {})
    })
    return () => ac.abort()
    // addresses reload (sửa/thêm) → đổi key hoặc reload; totalAmount đổi → miễn phí ship có thể đổi
  }, [isDelivery, addressIdsKey, totalAmount, addressesQuery.data])

  const shippingQuote = selectedAddress?.id != null ? quotesById[String(selectedAddress.id)] ?? null : null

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
  const [feeTableOpen, setFeeTableOpen] = useState(false)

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
    <div className="checkout-page page--mobile-pay">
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
                { id: 'pickup', title: 'Nhận tại cửa hàng', desc: 'Miễn phí', Icon: StoreIcon },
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
                    <IconAction label="Thêm địa chỉ" tipAlign="end" onClick={() => setAddrDialog({})}>
                      <PlusIcon size={20} />
                    </IconAction>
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
                              <span className="checkout-address__line">{a.fullText}</span>
                              <AddressDistance quote={quotesById[String(a.id)]} />
                            </span>
                          </button>
                          <IconAction label="Sửa địa chỉ" tipAlign="end" onClick={() => setAddrDialog({ address: a })}>
                            <PencilIcon size={18} />
                          </IconAction>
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
                    <strong>{store.storeName}</strong>
                    <span className="checkout-address__line">{store.storeAddress}</span>
                    {store.storePhone && (
                      <span className="checkout-address__line">
                        Điện thoại: <a href={storePhoneHref(store.storePhone)}>{store.storePhone}</a>
                      </span>
                    )}
                    {store.storeOpeningHours && (
                      <span className="checkout-address__line">Giờ mở cửa: {store.storeOpeningHours}</span>
                    )}
                    <span>Cửa hàng sẽ báo khi hàng sẵn sàng để bạn đến lấy.</span>
                  </span>
                </div>
              </>
            )}

            <label className="checkout-note">
              <span>Bạn có ghi chú gì cho cửa hàng không?</span>
              <textarea
                rows={2}
                value={note}
                onChange={(e) => setNote(e.target.value)}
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
            {isDelivery && shippingQuote?.distanceKm != null && (
              <p className="checkout-sum__distance" title={DISTANCE_TOOLTIP}>
                <span>Khoảng cách giao</span>
                <strong>
                  {shippingQuote.distanceEstimated ? 'khoảng ' : ''}
                  {formatKm(shippingQuote.distanceKm)} km
                </strong>
              </p>
            )}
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
            {isDelivery && (
              <button type="button" className="checkout-sum__fee-link" onClick={() => setFeeTableOpen(true)}>
                Xem bảng phí giao hàng
              </button>
            )}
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
            className="cart-summary__pay checkout-sum__pay cart-summary__pay--in-aside"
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
        title="Đơn này sẽ gửi qua nhà xe"
        busy={placing}
        size="sm"
        footer={
          <>
            <Button variant="ghost" disabled={placing} onClick={() => setBusConsentOpen(false)}>
              Quay lại
            </Button>
            <Button variant="primary" disabled={placing} onClick={() => void placeOrder()}>
              {placing ? 'Đang tạo đơn…' : 'Tiếp tục thanh toán'}
            </Button>
          </>
        }
      >
        <div className="checkout-bus-modal">
          {shippingQuote?.distanceKm != null && (
            <p className="checkout-bus-modal__lead">
              Địa chỉ nhận cách cửa hàng{' '}
              <strong>
                {shippingQuote.distanceEstimated ? 'khoảng ' : ''}
                {formatKm(shippingQuote.distanceKm)} km
              </strong>
              , nên cửa hàng sẽ gửi hàng qua nhà xe.
            </p>
          )}
          <dl className="checkout-bus-modal__sum">
            <div>
              <dt>Thanh toán trên web</dt>
              <dd>
                <strong>{formatPrice(totalAmount)}</strong>
                <span>Tiền hàng</span>
              </dd>
            </div>
            <div>
              <dt>Cước nhà xe</dt>
              <dd>
                <strong>{carrierFeeRef > 0 ? formatPrice(carrierFeeRef) : 'Cửa hàng báo khi gửi'}</strong>
                <span>Trả khi nhận hàng</span>
              </dd>
            </div>
          </dl>
          <p className="checkout-bus-modal__note">
            Sau khi gửi hàng, bạn theo dõi đơn để biết điểm nhận và số điện thoại nhà xe.
          </p>
          <button type="button" className="checkout-bus-modal__link" onClick={() => setFeeTableOpen(true)}>
            Xem bảng phí giao hàng
          </button>
        </div>
      </Modal>

      <ShippingFeeTableDialog
        open={feeTableOpen}
        onClose={() => setFeeTableOpen(false)}
        distanceKm={shippingQuote?.distanceKm ?? null}
      />

      <MobilePayBar
        totalLabel={paysCarrier ? 'Tổng (tiền hàng)' : 'Tổng thanh toán'}
        totalAmount={formatPrice(total)}
        buttonLabel="Đặt hàng và thanh toán"
        onClick={requestPlaceOrder}
        disabled={!canPlace}
        loading={placing}
      />
    </div>
  )
}
