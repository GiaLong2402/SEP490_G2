import { useCallback, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import AccountShell from '@/components/storefront/AccountShell/AccountShell'
import LoadState from '@/components/ui/LoadState'
import Modal from '@/components/ui/Modal'
import {
  ArrowLeftIcon,
  CalendarIcon,
  ClipboardIcon,
  CloseIcon,
  HeadsetIcon,
  InfoIcon,
  PackageIcon,
} from '@/components/icons/Icons'
import { salesRequestsApi } from '@/api/salesRequests'
import { REQUEST_STATUS } from '@/constants/orderStatus'
import { ROUTES, orderDetailPath, resumePaymentPath } from '@/constants/routes'
import { useAsync } from '@/hooks/useAsync'
import { useRealtimeSubscription } from '@/hooks/useCustomerRealtime'
import { formatDate, formatDateTime } from '@/utils/date'
import { formatPrice } from '@/utils/formatPrice'
import { formatRequestSummary } from '@/utils/text'
import DepositTermsCard from '@/components/storefront/DepositTermsCard/DepositTermsCard'
import './RequestDetailPage.css'

/** Lời nhắn nổi bật theo RequestStatus */
const HEADLINE = {
  NEW: { title: 'Cửa hàng đang xem xét yêu cầu', sub: 'Hòa Bình sẽ kiểm tra khả năng chế biến và báo lại cho bạn.' },
  QUOTING: { title: 'Cửa hàng đã báo giá', sub: 'Xem giá bên dưới rồi Đồng ý để chốt đơn, hoặc Từ chối nếu chưa phù hợp.' },
  ORDERED: {
    title: 'Yêu cầu đã được chốt thành đơn hàng',
    sub: 'Thanh toán (hoặc cọc nếu thiếu hàng) để cửa hàng chuẩn bị / sản xuất.',
  },
  REJECTED: { title: 'Yêu cầu đã từ chối', sub: 'Xem lý do bên dưới, bạn có thể gửi lại với số lượng hoặc ngày khác.' },
  CLOSED: { title: 'Yêu cầu đã đóng', sub: 'Yêu cầu này không còn được xử lý.' },
}

/** 3 bước của yêu cầu: gửi → cửa hàng xem xét → chốt */
const STEPS = ['Đã gửi', 'Cửa hàng xem xét', 'Chốt đơn']
const STEP_INDEX = { NEW: 1, QUOTING: 1, ORDERED: 2, REJECTED: 1, CLOSED: 1 }

const PRICE_BASIS = { list: 'Niêm yết', customer: 'Giá riêng', tier: 'Bậc SL', quote: 'Báo giá', manual: 'Điều chỉnh' }

const qty = (n) => (n == null ? '—' : `${n} khay`)
const unitLabel = (u) => (u === 'case' ? 'thùng' : 'khay')

export default function RequestDetailPage() {
  const { code } = useParams()
  const { data: req, loading, error, reload } = useAsync((signal) => salesRequestsApi.getMine(code, signal), [code])
  const onRealtime = useCallback(() => {
    void reload()
  }, [reload])
  useRealtimeSubscription(['ORDER_UPDATED', 'NOTIFICATION'], onRealtime)

  const breadcrumbs = [
    { label: 'Trang chủ', to: ROUTES.HOME },
    { label: 'Đơn & Yêu cầu', to: ROUTES.ORDERS },
    { label: req ? req.code : 'Chi tiết yêu cầu' },
  ]

  return (
    <AccountShell title="Chi tiết yêu cầu" breadcrumbs={breadcrumbs}>
      <LoadState loading={loading} error={error} onRetry={reload}>
        {req && <RequestDetail req={req} onChanged={reload} />}
      </LoadState>
    </AccountShell>
  )
}

/** Thiếu hàng so với lúc yêu cầu / dòng hàng → sau Đồng ý sẽ cọc + sản xuất phần thiếu. */
function needsDepositFromShortage(req) {
  if (req.shortageQty != null && req.shortageQty > 0) return true
  if (
    req.availableQty != null &&
    req.requestedQty != null &&
    Number(req.availableQty) < Number(req.requestedQty)
  ) {
    return true
  }
  return Array.isArray(req.lines) && req.lines.some((l) => l.shortageQty != null && l.shortageQty > 0)
}

function RequestDetail({ req, onChanged }) {
  const navigate = useNavigate()
  const status = REQUEST_STATUS[req.status] || REQUEST_STATUS.NEW
  const headline = HEADLINE[req.status] || HEADLINE.NEW
  const stepIndex = STEP_INDEX[req.status] ?? 1
  const stopped = req.status === 'REJECTED' || req.status === 'CLOSED'
  const responded = req.feasible != null
  const quote = req.quote
  const quoteSent = quote && quote.status === 'SENT'
  const canDecide = req.status === 'QUOTING' && quoteSent
  const needsDeposit = needsDepositFromShortage(req)

  const [accepting, setAccepting] = useState(false)
  const [rejectOpen, setRejectOpen] = useState(false)
  const [rejectReason, setRejectReason] = useState('')
  const [rejectTouched, setRejectTouched] = useState(false)
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState('')

  const rejectOk = rejectReason.trim().length > 0

  async function onAccept() {
    setActionError('')
    setBusy(true)
    try {
      const updated = await salesRequestsApi.accept(req.code)
      setAccepting(false)
      if (updated.orderCode) {
        // Đủ hàng → PayOS full; thiếu hàng / đơn lớn → màn cọc (ResumePayment).
        navigate(resumePaymentPath(updated.orderCode))
      } else {
        await onChanged?.()
      }
    } catch (e) {
      setActionError(e?.message || 'Không đồng ý được báo giá. Thử lại sau.')
    } finally {
      setBusy(false)
    }
  }

  async function onReject() {
    setRejectTouched(true)
    if (!rejectOk) return
    setActionError('')
    setBusy(true)
    try {
      await salesRequestsApi.reject(req.code, rejectReason.trim())
      setRejectOpen(false)
      setRejectReason('')
      await onChanged?.()
    } catch (e) {
      setActionError(e?.message || 'Không từ chối được. Thử lại sau.')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="od">
      <section className="od-card od-head">
        <div>
          <h2>Yêu cầu {req.code}</h2>
          <p>Gửi lúc {formatDateTime(req.receivedAt)}</p>
        </div>
        <div className="od-head__chips">
          <span className={`order-status order-status--${status.tone}`}>
            <status.Icon size={16} />
            {status.label}
          </span>
        </div>
      </section>

      <section className="od-card">
        <h3 className="od-title">
          <ClipboardIcon size={22} /> Tiến trình yêu cầu
        </h3>
        <div className={`od-banner od-banner--${status.tone}`}>
          <span className="od-banner__icon" aria-hidden="true">
            <status.Icon size={24} />
          </span>
          <div>
            <strong>{headline.title}</strong>
            <span>{headline.sub}</span>
          </div>
        </div>
        <ol className="od-journey rq-journey">
          {STEPS.map((label, i) => {
            const isStopHere = stopped && i === stepIndex
            const state = i < stepIndex ? 'is-done' : i === stepIndex ? 'is-current' : ''
            const Icon = i === 0 ? ClipboardIcon : i === 1 ? (isStopHere ? CloseIcon : InfoIcon) : PackageIcon
            return (
              <li key={label} className={`od-journey__step ${state} ${isStopHere ? 'is-stopped' : ''}`}>
                <span className="od-journey__dot" aria-hidden="true">
                  <Icon size={22} />
                </span>
                <strong>{isStopHere ? status.label : label}</strong>
                <span>{i === 0 ? formatDate(req.receivedAt) : i > stepIndex ? 'Chưa tới' : ''}</span>
              </li>
            )
          })}
        </ol>
      </section>

      <div className="od-grid">
        <section className="od-card">
          <h3 className="od-title">
            <PackageIcon size={22} /> Nội dung yêu cầu
          </h3>
          <p className="rq-summary">{formatRequestSummary(req.summary) || '—'}</p>
          {Array.isArray(req.lines) && req.lines.length > 0 ? (
            <ul className="rq-lines">
              {req.lines.map((l) => (
                <li key={l.id}>
                  <strong>{l.productName || l.sku}</strong>
                  {l.packLabel ? ` · ${l.packLabel}` : ''} × {l.qty} {unitLabel(l.unit)}
                  {l.fulfillableQty != null || l.shortageQty != null ? (
                    <span className="rq-lines__feas">
                      {l.fulfillableQty != null ? ` · đáp ứng ${l.fulfillableQty}` : ''}
                      {l.shortageQty != null && l.shortageQty > 0 ? ` · thiếu ${l.shortageQty}` : ''}
                    </span>
                  ) : null}
                </li>
              ))}
            </ul>
          ) : null}
          <dl className="rq-facts">
            <div>
              <dt>Số lượng cần</dt>
              <dd>{qty(req.requestedQty)}</dd>
            </div>
            <div>
              <dt>Lúc gửi còn sẵn</dt>
              <dd>{qty(req.availableQty)}</dd>
            </div>
            <div>
              <dt>
                <CalendarIcon size={16} /> Ngày cần nhận
              </dt>
              <dd>{req.neededDate ? formatDate(req.neededDate) : '—'}</dd>
            </div>
          </dl>
          {req.note && <p className="rq-note">Ghi chú: {req.note}</p>}
        </section>

        <section className="od-card">
          <h3 className="od-title">
            <HeadsetIcon size={22} /> Phản hồi của cửa hàng
          </h3>
          {responded ? (
            <dl className="rq-facts">
              <div>
                <dt>Khả năng đáp ứng</dt>
                <dd className={req.feasible ? 'is-ok' : 'is-bad'}>
                  {req.feasible ? 'Đáp ứng được' : 'Chưa đáp ứng đủ'}
                </dd>
              </div>
              <div>
                <dt>Ngày giao dự kiến</dt>
                <dd>{req.expectedDate ? formatDate(req.expectedDate) : '—'}</dd>
              </div>
            </dl>
          ) : (
            <p className="rq-waiting">Cửa hàng chưa phản hồi. Bạn sẽ nhận thông báo khi có kết quả.</p>
          )}

          {quote && (
            <div className="rq-quote">
              <div className="rq-quote__head">
                <strong>Báo giá {quote.code}</strong>
                {quote.validUntil && <span>Hiệu lực đến {formatDate(quote.validUntil)}</span>}
              </div>
              <ul className="rq-quote__lines">
                {quote.lines.map((line, i) => (
                  <li key={`${line.sku}-${i}`}>
                    <div>
                      <strong>
                        {line.productName}
                        {line.packLabel ? ` · ${line.packLabel}` : ''}
                      </strong>
                      <span>
                        {line.qtyKhay} khay ×{' '}
                        {line.priceBasis === 'tier' &&
                        line.listUnitPrice != null &&
                        Number(line.listUnitPrice) > Number(line.unitPrice) ? (
                          <>
                            <s>{formatPrice(line.listUnitPrice)}</s> {formatPrice(line.unitPrice)}
                          </>
                        ) : (
                          formatPrice(line.unitPrice)
                        )}
                        {line.priceBasis ? ` · ${PRICE_BASIS[line.priceBasis] || line.priceBasis}` : ''}
                      </span>
                    </div>
                    <em>{formatPrice(line.lineTotal)}</em>
                  </li>
                ))}
              </ul>
              <div className="rq-quote__total">
                <span>Tổng báo giá</span>
                <strong>{formatPrice(quote.total)}</strong>
              </div>
              {needsDeposit && canDecide && <DepositTermsCard />}
            </div>
          )}

          {req.rejectReason && (
            <p className="order-card__reason rq-reason">
              <InfoIcon size={20} />
              <span>
                <strong>Lý do từ chối:</strong> {req.rejectReason}
              </span>
            </p>
          )}
        </section>
      </div>

      <section className="od-card od-help">
        <span className="od-banner__icon" aria-hidden="true">
          <HeadsetIcon size={24} />
        </span>
        <div className="od-help__text">
          <strong>
            {canDecide
              ? 'Bạn muốn nhận báo giá này?'
              : req.status === 'ORDERED'
                ? 'Đơn từ yêu cầu này đã sẵn sàng'
                : 'Cần trao đổi thêm?'}
          </strong>
          <span>
            {canDecide
              ? needsDeposit
                ? 'Kho chưa đủ — Đồng ý sẽ tạo đơn đặt trước và thanh toán cọc; cửa hàng sản xuất phần thiếu rồi mới tất toán. Từ chối cần ghi lý do.'
                : 'Đủ hàng — Đồng ý sẽ tạo đơn và thanh toán đủ qua PayOS. Từ chối cần ghi lý do để cửa hàng xem.'
              : req.status === 'ORDERED'
                ? 'Xem đơn để kiểm tra giá chốt và thanh toán / cọc.'
                : 'Liên hệ cửa hàng để thay đổi số lượng hoặc ngày nhận.'}
          </span>
          {actionError && <p className="rq-action-error">{actionError}</p>}
        </div>
        <div className="od-help__actions">
          {canDecide && (
            <>
              <button type="button" className="btn btn--ghost btn--pill" disabled={busy} onClick={() => setRejectOpen(true)}>
                Từ chối
              </button>
              <button
                type="button"
                className="btn btn--primary btn--pill"
                disabled={busy}
                onClick={() => {
                  setActionError('')
                  setAccepting(true)
                }}
              >
                Đồng ý
              </button>
            </>
          )}
          {req.status === 'REJECTED' && (
            <Link to={ROUTES.PRODUCTS} className="od-receipt-btn">
              Gửi lại yêu cầu
            </Link>
          )}
          {req.status === 'ORDERED' && req.orderCode ? (
            <Link to={orderDetailPath(req.orderCode)} className="btn btn--primary btn--pill">
              Xem đơn &amp; thanh toán
            </Link>
          ) : (
            !canDecide && (
              <Link to={ROUTES.CONTACT} className="btn btn--primary btn--pill">
                <HeadsetIcon size={18} /> Liên hệ cửa hàng
              </Link>
            )
          )}
        </div>
      </section>

      <Link to={ROUTES.ORDERS} className="od-back">
        <ArrowLeftIcon size={20} /> Quay lại danh sách
      </Link>

      <Modal
        open={accepting}
        onClose={() => !busy && setAccepting(false)}
        title="Đồng ý báo giá?"
        description={
          quote
            ? needsDeposit
              ? `Tổng ${formatPrice(quote.total)} — tạo đơn đặt trước, thanh toán cọc trước.`
              : `Tổng ${formatPrice(quote.total)} — tạo đơn và thanh toán đủ qua PayOS.`
            : undefined
        }
        busy={busy}
        footer={
          <>
            <button type="button" className="btn btn--ghost" disabled={busy} onClick={() => setAccepting(false)}>
              Để sau
            </button>
            <button type="button" className="btn btn--primary" disabled={busy} onClick={onAccept}>
              {busy ? 'Đang chốt…' : needsDeposit ? 'Đồng ý & thanh toán cọc' : 'Đồng ý & thanh toán'}
            </button>
          </>
        }
      >
        <p>
          {needsDeposit
            ? 'Sau khi cọc, cửa hàng giữ phần hàng sẵn có và tạo lệnh sản xuất phần thiếu. Khi đủ hàng bạn tất toán phần còn lại.'
            : 'Sau khi đồng ý, bạn thanh toán đủ trên trang PayOS; cửa hàng bắt đầu chuẩn bị hàng.'}
        </p>
        {needsDeposit && <DepositTermsCard compact />}
        {actionError && <p className="modal-error">{actionError}</p>}
      </Modal>

      <Modal
        open={rejectOpen}
        onClose={() => !busy && setRejectOpen(false)}
        title="Từ chối báo giá"
        description="Cửa hàng sẽ xem được lý do bạn nhập."
        tone="danger"
        busy={busy}
        footer={
          <>
            <button type="button" className="btn btn--ghost" disabled={busy} onClick={() => setRejectOpen(false)}>
              Hủy
            </button>
            <button type="button" className="btn btn--danger" disabled={busy || !rejectOk} onClick={onReject}>
              {busy ? 'Đang gửi…' : 'Từ chối báo giá'}
            </button>
          </>
        }
      >
        <label className="rq-reject-field">
          <span>Lý do từ chối <em>*</em></span>
          <textarea
            rows={3}
            value={rejectReason}
            onChange={(e) => setRejectReason(e.target.value)}
            placeholder="Ví dụ: giá cao hơn dự kiến, muốn đổi ngày giao…"
          />
          {rejectTouched && !rejectOk && <small>Vui lòng nhập lý do từ chối</small>}
        </label>
      </Modal>
    </div>
  )
}
