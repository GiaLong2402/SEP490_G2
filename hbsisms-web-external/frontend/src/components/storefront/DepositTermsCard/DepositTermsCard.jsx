import { Link } from 'react-router-dom'
import {
  DEPOSIT_CANCEL_SUMMARY_BULLETS,
  DEPOSIT_ZONE_SUMMARY_BULLETS,
  POLICY_ANCHORS,
  policyHash,
} from '@/content/storePolicies'
import './DepositTermsCard.css'

/**
 * Điều kiện đặt cọc & giao hàng (không DB) — hiện khi nhánh cần cọc.
 * @param {{ compact?: boolean, className?: string }} props
 */
export default function DepositTermsCard({ compact = false, className = '' }) {
  return (
    <aside className={`deposit-terms ${compact ? 'deposit-terms--compact' : ''} ${className}`.trim()}>
      <h3 className="deposit-terms__title">Điều kiện đặt cọc & giao hàng</h3>
      <p className="deposit-terms__lead">
        Cọc mặc định <strong>30%</strong> theo khoảng cách giao. Hạn nộp khoảng <strong>24 giờ</strong> sau khi
        tạo đơn.
      </p>
      <p className="deposit-terms__label">Cách tính cọc theo vùng</p>
      <ul className="deposit-terms__list">
        {DEPOSIT_ZONE_SUMMARY_BULLETS.map((b) => (
          <li key={b.slice(0, 32)}>{b}</li>
        ))}
      </ul>
      <p className="deposit-terms__label">Khi hủy</p>
      <ul className="deposit-terms__list">
        {DEPOSIT_CANCEL_SUMMARY_BULLETS.map((b) => (
          <li key={b.slice(0, 32)}>{b}</li>
        ))}
      </ul>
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
