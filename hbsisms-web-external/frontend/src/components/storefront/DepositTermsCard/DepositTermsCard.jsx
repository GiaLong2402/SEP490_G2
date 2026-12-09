import { useMemo } from 'react'
import { Link } from 'react-router-dom'
import {
  DEPOSIT_CANCEL_SUMMARY_BULLETS,
  POLICY_ANCHORS,
  buildDepositZoneBullets,
  policyHash,
} from '@/content/storePolicies'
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
 * Điều kiện đặt cọc & giao hàng — số liệu policy-settings + khoảng cách/phí địa chỉ yêu cầu.
 * @param {{ compact?: boolean, className?: string, shipping?: object | null }} props
 */
export default function DepositTermsCard({ compact = false, className = '', shipping = null }) {
  const { settings } = useStorePolicySettings()
  const zoneBullets = useMemo(() => buildDepositZoneBullets(settings), [settings])
  const pct = settings.depositPercent
  const hours = settings.depositPaymentHours
  const shipFee = displayShipFee(shipping)
  const paysCarrier =
    shipping &&
    (Boolean(shipping.customerPaysCarrier) || String(shipping.handler || '').toLowerCase() === 'bus')

  return (
    <aside className={`deposit-terms ${compact ? 'deposit-terms--compact' : ''} ${className}`.trim()}>
      <h3 className="deposit-terms__title">Điều kiện đặt cọc & giao hàng</h3>
      <p className="deposit-terms__lead">
        Cọc mặc định <strong>{pct}%</strong> theo khoảng cách giao. Hạn nộp khoảng{' '}
        <strong>{hours} giờ</strong> sau khi tạo đơn.
      </p>

      {shipping && shipping.distanceKm != null && (
        <div className="deposit-terms__quote">
          <div className="deposit-terms__quote-row">
            <span>Khoảng cách giao ước tính</span>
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

      <p className="deposit-terms__label">Cách tính cọc theo vùng</p>
      <ul className="deposit-terms__list">
        {zoneBullets.map((b) => (
          <li key={b.slice(0, 32)}>{b}</li>
        ))}
      </ul>
      <p className="deposit-terms__label">Khi hủy</p>
      <ul className="deposit-terms__list">
        {DEPOSIT_CANCEL_SUMMARY_BULLETS.map((b) => (
          <li key={b.slice(0, 32)}>{b}</li>
        ))}
      </ul>
      <p className="deposit-terms__hint">
        Bảng phí / cước theo km xem chi tiết tại{' '}
        <Link to={policyHash(POLICY_ANCHORS.delivery)} target="_blank" rel="noopener noreferrer">
          chính sách giao hàng
        </Link>
        .
      </p>
      <p className="deposit-terms__links">
        <Link to={policyHash(POLICY_ANCHORS.deposit)} target="_blank" rel="noopener noreferrer">
          Đặt cọc
        </Link>
        {' · '}
        <Link to={policyHash(POLICY_ANCHORS.delivery)} target="_blank" rel="noopener noreferrer">
          Giao hàng
        </Link>
        {' · '}
        <Link to={policyHash(POLICY_ANCHORS.cancel)} target="_blank" rel="noopener noreferrer">
          Hủy đơn
        </Link>
      </p>
    </aside>
  )
}
