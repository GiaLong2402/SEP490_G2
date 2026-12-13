import { useState } from 'react'
import { Link } from 'react-router-dom'
import Modal from '@/components/ui/Modal'
import Button from '@/components/ui/Button'
import { CloseIcon } from '@/components/icons/Icons'
import { ordersApi } from '@/api/orders'
import { formatPrice } from '@/utils/formatPrice'
import { POLICY_ANCHORS, policyHash } from '@/content/storePolicies'

/**
 * Xác nhận hủy đơn — POST /me/orders/{code}/cancel.
 * - Chưa trả: nhả hàng + hủy link PayOS.
 * - Đã cọc + lệnh SX chưa duyệt (REFUND): chờ cửa hàng hoàn cọc.
 * - Đã cọc + lệnh SX đã duyệt / chờ tất toán (FORFEIT): mất cọc.
 *
 * props: open, order (đã qua mapper), onClose, onCancelled(updatedOrder)
 */
export default function CancelOrderDialog({ open, order, onClose, onCancelled }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const outcome = String(order?.depositCancelOutcome || 'NONE').toUpperCase()
  const forfeitDeposit = outcome === 'FORFEIT'
  const refundDeposit = outcome === 'REFUND'
  const depositAmount = Number(order?.depositAmount) || 0

  async function handleConfirm() {
    setBusy(true)
    setError('')
    try {
      const updated = await ordersApi.cancel(order.code)
      onCancelled?.(updated)
      onClose()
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
  }

  return (
    <Modal
      open={open}
      onClose={onClose}
      busy={busy}
      size="sm"
      tone="danger"
      icon={<CloseIcon size={24} />}
      title={`Hủy đơn ${order?.displayCode || ''}?`}
      description={description}
      footer={
        <>
          <Button variant="ghost" pill onClick={onClose} disabled={busy}>
            Giữ đơn
          </Button>
          <Button variant="danger" pill onClick={handleConfirm} disabled={busy}>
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
