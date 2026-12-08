import { useCallback, useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import AccountShell from '@/components/storefront/AccountShell/AccountShell'
import Pagination from '@/components/storefront/Pagination/Pagination'
import LoadState from '@/components/ui/LoadState'
import {
  ChevronDownIcon,
  ChevronUpIcon,
  ClipboardIcon,
  InfoIcon,
  PackageIcon,
} from '@/components/icons/Icons'
import { ordersApi } from '@/api/orders'
import { salesRequestsApi } from '@/api/salesRequests'
import {
  ORDER_FILTERS,
  ORDER_STATUS,
  PAYMENT_CHECKING_STATUS,
  REQUEST_FILTERS,
  REQUEST_STATUS,
  isRefundOrder,
  liveOrderStatus,
  needsCustomerAction,
  nextPaymentPhaseAt,
} from '@/constants/orderStatus'
import { ROUTES, orderDetailPath, requestDetailPath, resumePaymentPath } from '@/constants/routes'
import { useAsync } from '@/hooks/useAsync'
import { useRealtimeSubscription } from '@/hooks/useCustomerRealtime'
import { formatDate, formatDateTime, formatSchedule } from '@/utils/date'
import { formatPrice } from '@/utils/formatPrice'
import { formatRequestSummary } from '@/utils/text'
import OrdersSearch from './OrdersSearch'
import { orderMatches, requestMatches } from './ordersMatch'
import TimeFilter from './TimeFilter'
import { withinRange } from './timeRange'
import './OrdersPage.css'

const PAGE_SIZE = 4


/** Dòng nhắn ở chân thẻ đơn */
function orderMessage(order) {
  if (order.checking) return 'Nếu bạn đã chuyển khoản, vui lòng chờ. Đừng chuyển lại lần nữa.'
  if (isRefundOrder(order)) {
    return order.paymentStatus === 'REFUNDED'
      ? 'Cửa hàng đã hoàn tiền cho bạn'
      : 'Cửa hàng đã nhận tiền nhưng đơn không thể giao, sẽ liên hệ hoàn tiền cho bạn'
  }
  switch (order.uiStatus) {
    case 'awaiting_shipping_quote':
      return 'Cửa hàng đang kiểm tra và sẽ gửi báo giá cước nhà xe'
    case 'shipping_quoted':
      return order.quoteSecondsLeft === 0
        ? 'Báo giá cước đã hết hạn'
        : `Cước ${formatPrice(order.shippingFee)} · còn ${formatCountdown(order.quoteSecondsLeft)} để xác nhận`
    case 'awaiting_payment':
      return order.holdExpiresAt
        ? `Thanh toán trước ${formatDateTime(order.holdExpiresAt).split(' · ')[0]} để giữ hàng`
        : 'Đơn đang chờ bạn thanh toán'
    case 'preparing':
      return 'Cửa hàng đang sơ chế và đóng khay'
    case 'shipping':
      return order.isDelivery ? 'Đơn hàng đang trên đường giao đến bạn' : 'Hàng đã sẵn sàng, mời bạn đến lấy'
    case 'delivery_failed':
      return 'Giao không thành công. Cửa hàng sẽ liên hệ để xử lý giao lại hoặc hoàn tiền.'
    case 'completed':
      return order.isDelivery ? 'Đã giao hàng thành công' : 'Bạn đã nhận hàng'
    case 'expired':
      return 'Hết thời gian thanh toán, hàng đã trả lại kho'
    default:
      return 'Đơn hàng đã hủy'
  }
}

function formatCountdown(seconds) {
  if (seconds == null) return '—'
  const value = Math.max(0, Math.floor(seconds))
  const hours = Math.floor(value / 3600)
  const minutes = Math.floor((value % 3600) / 60)
  const secs = value % 60
  return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
}

const REQUEST_MESSAGE = {
  NEW: 'Cửa hàng đang xem xét yêu cầu',
  QUOTING: 'Cửa hàng đang báo giá cho bạn',
  ORDERED: 'Đã chốt đơn, thanh toán để cửa hàng chuẩn bị hàng',
  REJECTED: 'Cửa hàng chưa đáp ứng được yêu cầu này',
  CLOSED: 'Yêu cầu đã đóng',
}

function StatusChip({ meta }) {
  return (
    <span className={`order-status order-status--${meta.tone}`}>
      <meta.Icon size={16} />
      {meta.label}
    </span>
  )
}

/** Đơn & Yêu cầu của tôi — GET /me/orders + GET /me/sales-requests */
export default function OrdersPage() {
  const ordersQuery = useAsync((signal) => ordersApi.listMine(signal), [])
  const requestsQuery = useAsync((signal) => salesRequestsApi.listMine(signal), [])
  const [now, setNow] = useState(() => Date.now())
  const onRealtime = useCallback(() => {
    void ordersQuery.reload()
    void requestsQuery.reload()
  }, [ordersQuery.reload, requestsQuery.reload])
  useRealtimeSubscription(['ORDER_UPDATED', 'PAYMENT_UPDATED', 'NOTIFICATION'], onRealtime)

  // Trang đang mở mà đơn chờ thanh toán tới mốc đổi giai đoạn (QR đóng → đang kiểm tra → hết hạn)
  // thì tự cập nhật thẻ đơn, không cần tải lại
  const nextChange = (ordersQuery.data || [])
    .filter((o) => o.uiStatus === 'awaiting_payment')
    .map((o) => nextPaymentPhaseAt(o.holdExpiresAt, now))
    .filter(Boolean)
    .sort((a, b) => a - b)[0]
  useEffect(() => {
    if (!nextChange) return undefined
    const timer = window.setTimeout(() => setNow(Date.now()), Math.min(nextChange - Date.now() + 300, 2 ** 31 - 1))
    return () => window.clearTimeout(timer)
  }, [nextChange])

  const hasShippingQuoteCountdown = (ordersQuery.data || []).some(
    (o) => o.uiStatus === 'shipping_quoted' && o.shippingQuoteExpiresAt,
  )
  useEffect(() => {
    if (!hasShippingQuoteCountdown) return undefined
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [hasShippingQuoteCountdown])

  // Mở từ link "?tab=requests&q=<mã>" (vd. vừa gửi Đặt số lượng lớn) → vào thẳng tab, lọc sẵn mã.
  const [searchParams] = useSearchParams()
  const [tab, setTab] = useState(() => (searchParams.get('tab') === 'requests' ? 'requests' : 'orders'))
  const [filter, setFilter] = useState('all')
  // Mỗi tab một ô tìm kiếm riêng: chuyển tab qua lại vẫn giữ chữ đã gõ của từng tab.
  const [queries, setQueries] = useState(() => {
    const fromUrl = searchParams.get('q') || ''
    return searchParams.get('tab') === 'requests'
      ? { orders: '', requests: fromUrl }
      : { orders: fromUrl, requests: '' }
  })
  const [time, setTime] = useState('all')
  const [page, setPage] = useState(1)
  const [openReason, setOpenReason] = useState(null)

  const isOrders = tab === 'orders'
  const tabs = [
    {
      id: 'orders',
      label: 'Đơn hàng',
      Icon: PackageIcon,
      list: (ordersQuery.data || []).map((o) => {
        const live = liveOrderStatus(o, now)
        const quoteSecondsLeft = o.shippingQuoteExpiresAt
          ? Math.max(0, Math.ceil((new Date(o.shippingQuoteExpiresAt).getTime() - now) / 1000))
          : null
        return { ...o, ...live, quoteSecondsLeft, status: live.uiStatus, date: o.placedAt }
      }),
      filters: ORDER_FILTERS,
      meta: ORDER_STATUS,
      q: ordersQuery,
    },
    {
      id: 'requests',
      label: 'Yêu cầu',
      Icon: ClipboardIcon,
      list: (requestsQuery.data || []).map((r) => ({ ...r, date: r.receivedAt })),
      filters: REQUEST_FILTERS,
      meta: REQUEST_STATUS,
      q: requestsQuery,
    },
  ]
  const current = tabs.find((t) => t.id === tab)
  const query = queries[tab]

  // Cùng cách so khớp với ô gợi ý (không phân biệt dấu): mã, tên sản phẩm, nội dung yêu cầu.
  const matched = current.list.filter(
    (item) =>
      withinRange(item.date, time, now) &&
      (isOrders ? orderMatches(item, query) : requestMatches(item, query)),
  )
  const visible = filter === 'all' ? matched : matched.filter((i) => i.status === filter)
  const pageCount = Math.max(1, Math.ceil(visible.length / PAGE_SIZE))
  const safePage = Math.min(page, pageCount)
  const pageItems = visible.slice((safePage - 1) * PAGE_SIZE, safePage * PAGE_SIZE)

  function changeTab(id) {
    setTab(id)
    setFilter('all')
    setPage(1)
    setOpenReason(null)
  }

  return (
    <AccountShell
      title="Đơn & Yêu cầu của tôi"
      breadcrumbs={[
        { label: 'Trang chủ', to: ROUTES.HOME },
        { label: 'Tài khoản', to: ROUTES.ACCOUNT },
        { label: 'Đơn & Yêu cầu' },
      ]}
    >
      <div className="orders-page">
        <div className="account-tabs" role="tablist" aria-label="Đơn hàng và yêu cầu">
          {tabs.map(({ id, label, Icon, list }) => (
            <button
              key={id}
              type="button"
              role="tab"
              aria-selected={tab === id}
              className={`account-tabs__item ${tab === id ? 'is-active' : ''}`}
              onClick={() => changeTab(id)}
            >
              <Icon size={22} className="account-tabs__icon" />
              <span>{label}</span>
              <span className="orders-tab__count">
                {list.length}
                {list.some((i) => needsCustomerAction(i.status)) && (
                  <span className="orders-tab__dot" aria-label="Có mục cần xử lý" />
                )}
              </span>
            </button>
          ))}
        </div>

        <div className="orders-filter" role="group" aria-label="Lọc theo trạng thái">
          <div className="orders-filter__chips">
            {['all', ...current.filters].map((key) => {
              const count = key === 'all' ? matched.length : matched.filter((i) => i.status === key).length
              return (
                <button
                  key={key}
                  type="button"
                  aria-pressed={filter === key}
                  className={`orders-filter__chip ${filter === key ? 'is-active' : ''}`}
                  onClick={() => {
                    setFilter(key)
                    setPage(1)
                  }}
                >
                  {key === 'all' ? 'Tất cả' : current.meta[key].label}
                  <span>{count}</span>
                </button>
              )
            })}
          </div>
          <select
            className="orders-filter__select"
            aria-label="Lọc theo trạng thái"
            value={filter}
            onChange={(e) => {
              setFilter(e.target.value)
              setPage(1)
            }}
          >
            {['all', ...current.filters].map((key) => {
              const count = key === 'all' ? matched.length : matched.filter((i) => i.status === key).length
              const label = key === 'all' ? 'Tất cả' : current.meta[key].label
              return (
                <option key={key} value={key}>
                  {label} ({count})
                </option>
              )
            })}
          </select>
        </div>

        <div className="orders-toolbar">
          <OrdersSearch
            value={query}
            onChange={(v) => {
              setQueries((prev) => ({ ...prev, [tab]: v }))
              setPage(1)
            }}
            key={tab}
            kind={tab}
            items={current.list}
            placeholder={isOrders ? 'Tìm theo mã đơn hoặc tên sản phẩm' : 'Tìm theo mã yêu cầu hoặc nội dung'}
          />
          <TimeFilter
            value={time}
            onChange={(v) => {
              setTime(v)
              setPage(1)
            }}
          />
        </div>

        <LoadState
          loading={current.q.loading}
          error={current.q.error}
          onRetry={current.q.reload}
          empty={pageItems.length === 0}
          emptyText={
            current.list.length === 0
              ? isOrders
                ? 'Bạn chưa có đơn hàng nào.'
                : 'Bạn chưa có yêu cầu nào.'
              : `Không tìm thấy ${isOrders ? 'đơn hàng' : 'yêu cầu'} nào phù hợp.`
          }
          emptyAction={
            current.list.length === 0 && (
              <Link to={ROUTES.PRODUCTS} className="btn btn--primary btn--pill">
                Xem sản phẩm
              </Link>
            )
          }
        >
          <ul className="order-list">
            {pageItems.map((item) =>
              isOrders ? (
                <OrderCard key={item.code} order={item} />
              ) : (
                <RequestCard
                  key={item.code}
                  req={item}
                  open={openReason === item.code}
                  onToggle={() => setOpenReason(openReason === item.code ? null : item.code)}
                />
              ),
            )}
          </ul>
        </LoadState>

        {pageCount > 1 && <Pagination page={safePage} totalPages={pageCount} onChange={setPage} />}
      </div>
    </AccountShell>
  )
}

function OrderCard({ order }) {
  const meta = order.checking ? PAYMENT_CHECKING_STATUS : ORDER_STATUS[order.uiStatus]
  // QR đã đóng thì không cho bấm Thanh toán nữa
  const awaiting = order.uiStatus === 'awaiting_payment' && !order.checking
  const quoted = order.uiStatus === 'shipping_quoted'
  return (
    <li className={`order-card ${awaiting || quoted ? 'is-action' : ''}`}>
      <div className="order-card__head">
        <div className="order-card__head-main">
          <strong>Mã đơn: {order.displayCode}</strong>
          <span className="order-card__date">Ngày đặt: {formatDate(order.placedAt)}</span>
        </div>
        <StatusChip meta={meta} />
      </div>

      <ul className="order-card__lines">
        {order.lines.map((line) => (
          <li key={line.id ?? line.name + line.packLabel} className="order-line">
            <img className="order-line__thumb" src={line.imageUrl} alt="" />
            <div className="order-line__name">
              <strong>{line.name}</strong>
              <span>{line.packLabel}</span>
            </div>
            <span className="order-line__qty">Số lượng: {line.qty}</span>
            <span className="order-line__price">{formatPrice(line.lineTotal)}</span>
          </li>
        ))}
      </ul>

      <div className="order-card__foot">
        <p className="order-card__total">
          Tổng thanh toán: <strong>{formatPrice(order.total)}</strong>
        </p>
        {quoted && (
          <p className="order-card__total">
            Phí nhà xe: <strong>{formatPrice(order.shippingFee)}</strong>
          </p>
        )}
        <p className={`order-card__msg order-card__msg--${meta.tone}`}>
          <meta.Icon size={18} />
          {orderMessage(order)}
        </p>
        <div className="order-card__actions">
          <Link to={orderDetailPath(order.code)} className="order-btn">
            Xem chi tiết
          </Link>
          {awaiting && order.payment?.payosOrderCode && (
            <Link to={resumePaymentPath(order.code)} className="order-btn order-btn--primary">
              Thanh toán
            </Link>
          )}
          {quoted && (
            <Link to={orderDetailPath(order.code)} className="order-btn order-btn--primary">
              Xem và xác nhận cước
            </Link>
          )}
          {(order.uiStatus === 'shipping' || order.uiStatus === 'delivery_failed') && (
            <Link to={orderDetailPath(order.code)} className="order-btn order-btn--primary">
              {order.uiStatus === 'delivery_failed' ? 'Xem trạng thái' : 'Theo dõi đơn'}
            </Link>
          )}
        </div>
      </div>
    </li>
  )
}

function RequestCard({ req, open, onToggle }) {
  const meta = REQUEST_STATUS[req.status] || REQUEST_STATUS.NEW
  const ordered = req.status === 'ORDERED'
  return (
    <li className={`order-card ${ordered ? 'is-action' : ''}`}>
      <div className="order-card__head">
        <div className="order-card__head-main">
          <strong>Mã yêu cầu: {req.code}</strong>
          <span className="order-card__date">
            Ngày gửi: {formatDate(req.receivedAt)}
            {req.neededDate && <> · Cần nhận: {formatDate(req.neededDate)}</>}
          </span>
        </div>
        <StatusChip meta={meta} />
      </div>

      <div className="request-body">
        <p className="request-body__summary">{formatRequestSummary(req.summary)}</p>
        <div className="request-body__facts">
          {req.requestedQty != null && <span>Cần {req.requestedQty} khay</span>}
          {req.fulfillableQty != null && <span className="is-ok">Đáp ứng {req.fulfillableQty} khay</span>}
          {req.expectedDate && <span>Giao dự kiến {formatSchedule({ date: req.expectedDate })}</span>}
        </div>
      </div>

      <div className="order-card__foot">
        <p className={`order-card__msg order-card__msg--${meta.tone}`}>
          <meta.Icon size={18} />
          {REQUEST_MESSAGE[req.status]}
        </p>
        <div className="order-card__actions">
          {req.rejectReason && (
            <button type="button" className="order-btn" aria-expanded={open} onClick={onToggle}>
              Xem lý do
              {open ? <ChevronUpIcon size={18} /> : <ChevronDownIcon size={18} />}
            </button>
          )}
          <Link to={requestDetailPath(req.code)} className="order-btn">
            Xem chi tiết
          </Link>
          {ordered && req.orderCode && (
            <Link to={orderDetailPath(req.orderCode)} className="order-btn order-btn--primary">
              Thanh toán
            </Link>
          )}
        </div>
      </div>

      {open && (
        <p className="order-card__reason">
          <InfoIcon size={20} />
          <span>
            <strong>Lý do:</strong> {req.rejectReason}
          </span>
        </p>
      )}
    </li>
  )
}
