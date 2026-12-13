import { MapPinIcon } from '@/components/icons/Icons'
import './AddressDistance.css'

export const DISTANCE_TOOLTIP = 'Khoảng cách đường đi từ cửa hàng tới địa chỉ này'

const DELIVERY_MODE_LABEL = {
  shop: 'Nhân viên của cửa hàng giao',
  bus: 'Giao qua nhà xe',
  blocked: 'Ngoài vùng giao tận nơi',
}

/** Cách giao theo đúng kết quả báo giá của backend (ngưỡng nhà xe / giới hạn km). */
export function deliveryMode(quote) {
  if (!quote) return 'shop'
  if (quote.allowed === false) return 'blocked'
  if (quote.customerPaysCarrier || String(quote.handler || '').toLowerCase() === 'bus') return 'bus'
  return 'shop'
}

/** < 10 km: 1 chữ số thập phân (vd 7,2); từ 10 km: làm tròn số nguyên. */
export function formatKm(km) {
  const n = Number(km)
  if (!Number.isFinite(n)) return '—'
  return n < 10
    ? n.toLocaleString('vi-VN', { maximumFractionDigits: 1 })
    : Math.round(n).toLocaleString('vi-VN')
}

/**
 * Dòng khoảng cách dưới địa chỉ: "Cách cửa hàng 7,2 km (Nhân viên của cửa hàng giao)".
 * `quote` = kết quả GET /shipping/quote của địa chỉ đó (cùng nguồn km với phí ship).
 */
export default function AddressDistance({ quote, className = '' }) {
  if (!quote || quote.distanceKm == null) return null
  const mode = deliveryMode(quote)
  const estimated = Boolean(quote.distanceEstimated)
  return (
    <span
      className={`addr-distance${mode === 'blocked' ? ' is-blocked' : ''} ${className}`.trim()}
      title={estimated ? 'Ước tính theo đường thẳng, quãng đường thực tế có thể xa hơn' : DISTANCE_TOOLTIP}
    >
      <MapPinIcon size={14} className="addr-distance__icon" />
      <span>
        Cách cửa hàng{' '}
        <strong className="addr-distance__km">
          {estimated ? 'khoảng ' : ''}
          {formatKm(quote.distanceKm)} km
        </strong>
{' '}
        <span className="addr-distance__mode">({DELIVERY_MODE_LABEL[mode]})</span>
      </span>
    </span>
  )
}
