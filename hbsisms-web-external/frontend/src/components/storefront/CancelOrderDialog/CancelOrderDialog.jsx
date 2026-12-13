import { useState } from 'react'
import { Link } from 'react-router-dom'
import Modal from '@/components/ui/Modal'
import Button from '@/components/ui/Button'
import { CloseIcon } from '@/components/icons/Icons'
import { ordersApi } from '@/api/orders'
import { formatPrice } from '@/utils/formatPrice'
import {
  DEPOSIT_CANCEL_SUMMARY_BULLETS,
  POLICY_ANCHORS,
  policyHash,
} from '@/content/storePolicies'
import { CANCEL_REASON_OTHER, CANCEL_REASONS } from './cancelReasons'

/**
 * Xác nhận hủy đơn — POST /me/orders/{code}/cancel { reason }.
 * Parent mount khi open (vd. `{cancelOpen && <CancelOrderDialog … />}`) nên state form reset mỗi lần mở.
 *
 * - Chưa trả: nhả hàng + hủy link PayOS.
 * - Đã cọc + lệnh SX chưa duyệt (REFUND): chờ cửa hàng hoàn cọc.
 * - Đã cọc + lệnh SX đã duyệt / chờ tất toán (FORFEIT): mất cọc.
 * - Đã thanh toán đủ (trước TO_SHIP): chờ cửa hàng hoàn tiền.
 */
export default function CancelOrderDialog({ open, order, onClose, onCancelled }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [pick, setPick] = useState('')
  const [otherText, setOtherText] = useState('')
  const [policyAck, setPolicyAck] = useState(false)

  const outcome = String(order?.depositCancelOutcome || 'NONE').toUpperCase()
  const forfeitDeposit = outcome === 'FORFEIT'
  const refundDeposit = outcome === 'REFUND'
  const depositAmount = Number(order?.depositAmount) || 0
  const paidCancel =
    !forfeitDeposit &&
    !refundDeposit &&
    (order?.isPaid ||
      String(order?.paymentStatus || '').toUpperCase() === 'PAID' ||
      String(order?.paymentStatus || '').toUpperCase() === 'PARTIAL')
  const needsPolicyAck = forfeitDeposit || refundDeposit

  function resolvedReason() {
    if (!pick) return ''
    if (pick === CANCEL_REASON_OTHER) return otherText.trim()
    return pick
  }

  async function handleConfirm() {
    const reason = resolvedReason()
    if (!pick) {
      setError('Vui lòng chọn lý do hủy.')
      return
    }
    if (pick === CANCEL_REASON_OTHER && !reason) {
      setError('Vui lòng nhập lý do hủy.')
      return
    }
    if (needsPolicyAck && !policyAck) {
      setError('Vui lòng xác nhận đã đọc chính sách hủy / cọc.')
      return
    }

    setBusy(true)
    setError('')
    try {
      const updated = await ordersApi.cancel(order.code, reason)
      onCancelled?.(updated)
      onClose?.()
    } catch (err) {
      setError(err.message || 'Không hủy được đơn. Vui lòng thử lại.')
    } finally {
      setBusy(false)
    }
  }

  let description =
    'Hàng đang giữ cho bạn sẽ được trả lại kho và link thanh toán sẽ bị hủy. Thao tác này không hoàn tác được.'
  let confirmLabel = 'Hủy đơn'
  if (forfeitDeposit) {
    description =
      'Hàng đang giữ sẽ trả lại kho để bán bình thường. Tiền cọc đã thanh toán sẽ không được hoàn (lệnh sản xuất đã được duyệt hoặc đơn đã tới bước tất toán). Link tất toán bị hủy. Thao tác này không hoàn tác được.'
    confirmLabel = 'Hủy và mất cọc'
  } else if (refundDeposit) {
    description =
      'Lệnh sản xuất chưa được duyệt. Hàng giữ sẽ trả kho; cửa hàng sẽ hoàn tiền cọc cho bạn theo quy trình (không hoàn tự động qua PayOS). Thao tác này không hoàn tác được.'
    confirmLabel = 'Hủy và chờ hoàn cọc'
  } else if (paidCancel) {
    description =
      'Đơn đã thanh toán. Sau khi hủy, cửa hàng sẽ hoàn tiền theo quy trình (không hoàn tự động qua PayOS). Hàng giữ trả kho. Thao tác này không hoàn tác được.'
    confirmLabel = 'Hủy và chờ hoàn tiền'
  }

  const canSubmit =
    Boolean(pick) &&
    (pick !== CANCEL_REASON_OTHER || otherText.trim()) &&
    (!needsPolicyAck || policyAck) &&
    !busy

  return (
    <Modal
      open={open}
      onClose={onClose}
      busy={busy}
      size="md"
      tone="danger"
      icon={<CloseIcon size={24} />}
      title={`Hủy đơn ${order?.displayCode || ''}?`}
      description={description}
      footer={
        <>
          <Button variant="ghost" pill onClick={onClose} disabled={busy}>
            Giữ đơn
          </Button>
          <Button variant="danger" pill onClick={handleConfirm} disabled={!canSubmit}>
            {busy ? 'Đang hủy…' : confirmLabel}
          </Button>
        </>
      }
    >
      {order && (
        <p className="modal-summary">
          <span>Tổng tiền đơn</span>
          <strong>{formatPrice(order.total)}</strong>
        </p>
      )}
      {forfeitDeposit && depositAmount > 0 && (
        <p className="modal-summary modal-summary--warn">
          <span>Tiền cọc sẽ mất</span>
          <strong>{formatPrice(depositAmount)}</strong>
        </p>
      )}
      {refundDeposit && depositAmount > 0 && (
        <p className="modal-summary">
          <span>Tiền cọc sẽ được hoàn</span>
          <strong>{formatPrice(depositAmount)}</strong>
        </p>
      )}
      {paidCancel && order && (
        <p className="modal-summary">
          <span>Số tiền chờ hoàn (ước tính)</span>
          <strong>{formatPrice(order.paidAmount > 0 ? order.paidAmount : order.total)}</strong>
        </p>
      )}

      <fieldset className="cancel-reasons" disabled={busy}>
        <legend>
          Lý do hủy <span className="cancel-reasons__req">*</span>
        </legend>
        {[...CANCEL_REASONS, CANCEL_REASON_OTHER].map((label) => (
          <label key={label} className="cancel-reasons__option">
            <input
              type="radio"
              name="cancel-reason"
              value={label}
              checked={pick === label}
              onChange={() => {
                setPick(label)
                setError('')
              }}
            />
            <span>{label}</span>
          </label>
        ))}
        {pick === CANCEL_REASON_OTHER && (
          <textarea
            className="cancel-reasons__other"
            rows={3}
            maxLength={500}
            placeholder="Nhập lý do của bạn…"
            value={otherText}
            onChange={(e) => {
              setOtherText(e.target.value)
              setError('')
            }}
          />
        )}
      </fieldset>

      {needsPolicyAck && (
        <div className="cancel-policy">
          <p className="cancel-policy__title">Chính sách hủy / cọc</p>
          <ul className="cancel-policy__list">
            {DEPOSIT_CANCEL_SUMMARY_BULLETS.map((b) => (
              <li key={b}>{b}</li>
            ))}
          </ul>
          <label className="cancel-policy__ack">
            <input
              type="checkbox"
              checked={policyAck}
              onChange={(e) => {
                setPolicyAck(e.target.checked)
                setError('')
              }}
            />
            <span>
              Tôi đã đọc và đồng ý với chính sách hủy đơn
              {forfeitDeposit ? ' (mất cọc)' : ' (chờ hoàn cọc)'}.
            </span>
          </label>
        </div>
      )}

      <p className="modal-policy-link">
        <Link to={policyHash(POLICY_ANCHORS.cancel)} target="_blank" rel="noopener noreferrer">
          Chi tiết: Chính sách § Hủy đơn
        </Link>
      </p>
      {error && (
        <p className="modal-error" role="alert">
          {error}
        </p>
      )}
    </Modal>
  )
}
