import { Link } from 'react-router-dom'
import { POLICY_PATH } from '@/content/storePolicies'
import { useStorePolicySettings } from '@/hooks/useStorePolicySettings'
import { formatPrice } from '@/utils/formatPrice'
import './DepositTermsCard.css'

function formatKm(value) {
  if (value == null || value === '') return '—'
  const n = Number(value)
  if (!Number.isFinite(n)) return String(value)
  return n.toLocaleString('vi-VN', { maximumFractionDigits: 2 })
}

function displayShipFee(shipping) {
  if (!shipping) return null
  const paysCarrier = Boolean(shipping.customerPaysCarrier) || String(shipping.handler || '').toLowerCase() === 'bus'
  if (paysCarrier) return Number(shipping.feeBeforeWaiver ?? 0)
  if (shipping.waived) return 0
  return Number(shipping.fee ?? 0)
}

/**
 * Chính sách cửa hàng — số liệu policy-settings + khoảng cách/phí địa chỉ yêu cầu.
 * @param {{ compact?: boolean, className?: string, shipping?: object | null }} props
 */
export default function DepositTermsCard({ compact = false, className = '', shipping = null }) {
  const { settings } = useStorePolicySettings()
  const pct = settings.depositPercent
  const hours = settings.depositPaymentHours
  const shipFee = displayShipFee(shipping)
  const paysCarrier =
    shipping &&
    (Boolean(shipping.customerPaysCarrier) || String(shipping.handler || '').toLowerCase() === 'bus')

  return (
    <aside className={`deposit-terms ${compact ? 'deposit-terms--compact' : ''} ${className}`.trim()}>
      <h3 className="deposit-terms__title">Chính sách cửa hàng</h3>
      <p className="deposit-terms__lead">
        Cọc mặc định <strong>{pct}%</strong> theo khoảng cách giao. Hạn nộp <strong>{hours}h</strong> sau khi
        tạo đơn.
      </p>

      {shipping && shipping.distanceKm != null && (
        <div className="deposit-terms__quote">
          {shipping.addressText ? (
            <div className="deposit-terms__quote-row">
              <span>Tính theo địa chỉ</span>
              <strong>{shipping.addressText}</strong>
            </div>
          ) : null}
          {shipping.addressBasis === 'DEFAULT' ? (
            <p className="deposit-terms__quote-note deposit-terms__quote-note--warn">
              Chưa khớp địa chỉ nhận bạn ghi, đang tạm tính theo địa chỉ mặc định. Cửa hàng sẽ xác nhận lại.
            </p>
          ) : null}
          <div className="deposit-terms__quote-row">
            <span>Khoảng cách giao</span>
            <strong>
              {formatKm(shipping.distanceKm)} km
              {shipping.distanceEstimated ? ' (ước tính)' : ''}
            </strong>
          </div>
          <div className="deposit-terms__quote-row">
            <span>{paysCarrier ? 'Cước nhà xe tham chiếu' : 'Phí ship cửa hàng'}</span>
            <strong>
              {shipping.waived && !paysCarrier
                ? `${formatPrice(0)} (miễn phí)`
                : formatPrice(shipFee)}
              {paysCarrier ? ' (trả nhà xe ngoài)' : ''}
            </strong>
          </div>
          {shipping.notice ? <p className="deposit-terms__quote-note">{shipping.notice}</p> : null}
          {!shipping.allowed && shipping.blockReason ? (
            <p className="deposit-terms__quote-note deposit-terms__quote-note--warn">{shipping.blockReason}</p>
          ) : null}
        </div>
      )}

      <p className="deposit-terms__links">
        <Link to={POLICY_PATH} target="_blank" rel="noopener noreferrer">
          * Chính sách cửa hàng
        </Link>
      </p>
    </aside>
  )
}
