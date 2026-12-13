import { useEffect, useState } from 'react'
import Modal from '@/components/ui/Modal'
import { policySettingsApi } from '@/api/policySettings'
import { ROUTES } from '@/constants/routes'
import { POLICY_ANCHORS, buildFeeBands } from '@/content/storePolicies'
import { formatKm } from '@/components/storefront/AddressDistance/AddressDistance'
import './ShippingFeeTableDialog.css'

function rangeLabel(band) {
  if (band.toKm == null) return `Từ ${formatKm(band.fromKm)} km`
  return `${formatKm(band.fromKm)} – ${formatKm(band.toKm)} km`
}

function matches(band, km) {
  if (km == null) return false
  return km >= band.fromKm && (band.toKm == null || km < band.toKm)
}

/**
 * Bảng phí giao hàng rút gọn (cùng nguồn với bảng giá trang Chính sách).
 * Tô dòng khớp với khoảng cách của địa chỉ đang chọn.
 */
export default function ShippingFeeTableDialog({ open, onClose, distanceKm = null }) {
  const [settings, setSettings] = useState(null)
  const [error, setError] = useState('')

  useEffect(() => {
    if (!open || settings) return
    const ac = new AbortController()
    policySettingsApi
      .get(ac.signal)
      .then(setSettings)
      .catch((err) => {
        if (err?.name !== 'AbortError') setError('Chưa tải được bảng phí. Bạn thử lại sau nhé.')
      })
    return () => ac.abort()
  }, [open, settings])

  const bands = settings ? buildFeeBands(settings) : []
  const km = distanceKm == null ? null : Number(distanceKm)

  return (
    <Modal
      open={open}
      onClose={onClose}
      title="Bảng phí giao hàng"
      description="Phí tham chiếu theo khoảng cách đường đi từ cửa hàng"
      footer={
        <a
          className="fee-table__more"
          href={`${ROUTES.POLICY}#${POLICY_ANCHORS.delivery}`}
          target="_blank"
          rel="noreferrer"
        >
          Xem đầy đủ chính sách giao hàng
        </a>
      }
    >
      {error && <p className="fee-table__state">{error}</p>}
      {!error && !settings && <p className="fee-table__state">Đang tải bảng phí…</p>}
      {settings && (
        <>
          {km != null && (
            <p className="fee-table__yours">
              Địa chỉ của bạn cách cửa hàng <strong>{formatKm(km)} km</strong>
            </p>
          )}
          <div className="fee-table__wrap">
          <table className="fee-table">
            <thead>
              <tr>
                <th scope="col">Khoảng cách</th>
                <th scope="col">Phí</th>
                <th scope="col">Người giao</th>
              </tr>
            </thead>
            <tbody>
              {bands.map((band) => (
                <tr
                  key={`${band.fromKm}-${band.toKm}`}
                  className={
                    [band.isFree ? 'is-free' : '', band.isBus ? 'is-bus' : '', matches(band, km) ? 'is-current' : '']
                      .filter(Boolean)
                      .join(' ') || undefined
                  }
                  aria-current={matches(band, km) ? 'true' : undefined}
                >
                  <td>{rangeLabel(band)}</td>
                  <td>{band.isFree ? 'Miễn phí' : band.feeLabel}</td>
                  <td>{band.handlerLabel}</td>
                </tr>
              ))}
            </tbody>
          </table>
          </div>
          {settings.freeShipThreshold > 0 && settings.freeShipMaxKm > 0 && (
            <p className="fee-table__note">
              Đơn từ {Number(settings.freeShipThreshold).toLocaleString('vi-VN')}đ được miễn phí giao trong{' '}
              {formatKm(settings.freeShipMaxKm)} km.
            </p>
          )}
        </>
      )}
    </Modal>
  )
}
