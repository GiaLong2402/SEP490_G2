import { ArrowRightIcon } from '@/components/icons/Icons'
import './MobilePayBar.css'

/**
 * Thanh cố định đáy màn hình (mobile/tablet) — Tổng + CTA thanh toán / đặt hàng.
 * Desktop: ẩn (dùng nút trong .cart-summary).
 */
export default function MobilePayBar({
  totalLabel = 'Tổng',
  totalAmount,
  buttonLabel,
  onClick,
  disabled = false,
  loading = false,
}) {
  return (
    <div className="mobile-pay-bar" role="region" aria-label={totalLabel}>
      <div className="mobile-pay-bar__total">
        <span className="mobile-pay-bar__label">{totalLabel}</span>
        <strong className="mobile-pay-bar__amount">{totalAmount}</strong>
      </div>
      <button
        type="button"
        className="cart-summary__pay mobile-pay-bar__btn"
        disabled={disabled || loading}
        onClick={onClick}
      >
        {loading ? 'Đang xử lý…' : buttonLabel}
        <ArrowRightIcon size={22} />
      </button>
    </div>
  )
}