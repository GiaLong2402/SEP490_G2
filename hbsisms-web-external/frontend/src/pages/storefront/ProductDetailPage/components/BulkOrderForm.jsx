import { useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { ChevronDownIcon, ChevronUpIcon, InfoIcon, TruckIcon } from '@/components/icons/Icons'
import { addressesApi } from '@/api/addresses'
import { salesRequestsApi } from '@/api/salesRequests'
import { useAuth } from '@/context/AuthContext'
import { useToast } from '@/context/ToastContext'
import { useRequireLogin } from '@/hooks/useRequireLogin'
import { ROUTES, myRequestFilterPath } from '@/constants/routes'
import { formatAddress } from '@/utils/address'
import './BulkOrderForm.css'

const EMPTY_FORM = {
  trays: '',
  addressId: '',
  phone: '',
  note: '',
}

/**
 * Kiểm tra dữ liệu form. Trả về object lỗi, ví dụ { phone: 'Số điện thoại chưa hợp lệ.' }
 * Không có lỗi => trả về {}
 */
function validate(form, addresses, availableQty = 0) {
  const errors = {}
  const stock = Math.max(0, Number(availableQty) || 0)

  const trays = Number(form.trays)
  if (!Number.isInteger(trays) || trays < 1) {
    errors.trays = 'Nhập số khay nguyên dương.'
  } else if (trays <= stock) {
    errors.trays =
      stock > 0
        ? `Đủ hàng trên web (${stock.toLocaleString('vi-VN')} khay). Mua online như bình thường — Thêm vào giỏ / Mua ngay.`
        : 'Nhập số khay lớn hơn tồn hiện có.'
  }

  if (!addresses.length) {
    errors.addressId = 'Bạn chưa có địa chỉ nhận hàng — thêm trong sổ địa chỉ.'
  } else if (!form.addressId) {
    errors.addressId = 'Chọn địa chỉ nhận hàng.'
  }

  // Số VN: bắt đầu bằng 0 hoặc +84, sau đó 8–10 chữ số
  if (!/^(0|\+84)\d{8,10}$/.test(String(form.phone || '').replace(/\s/g, ''))) {
    errors.phone = 'Số điện thoại chưa hợp lệ.'
  }

  return errors
}

/**
 * Lời báo lỗi cho khách — không hiện nguyên văn lỗi máy chủ (khó hiểu, lộ thông tin hệ thống).
 */
function friendlySubmitError(err) {
  if (!err?.status) return 'Chưa gửi được yêu cầu. Bạn kiểm tra kết nối mạng rồi thử lại nhé.'
  if (err.status === 400) {
    return 'Thông tin chưa hợp lệ. Bạn kiểm tra lại số khay, địa chỉ và số điện thoại nhé.'
  }
  if (err.status === 409) {
    return 'Hiện chưa gửi được yêu cầu từ tài khoản này. Bạn vui lòng gọi cửa hàng để được hỗ trợ nhé.'
  }
  return 'Chưa gửi được yêu cầu. Bạn thử lại sau ít phút nhé.'
}

function buildSummary({ productName, variantLabel, trays, phone, addressText, note }) {
  const parts = [
    `${productName} · ${variantLabel} × ${trays} khay`,
    `SĐT liên hệ: ${phone.replace(/\s/g, '')}`,
  ]
  if (addressText) parts.push(`Địa chỉ nhận: ${addressText}`)
  const noteText = String(note || '').trim()
  if (noteText) parts.push(`Ghi chú: ${noteText}`)
  return parts.join('\n')
}

function addressOptionLabel(a) {
  const where = a.fullText || formatAddress(a)
  const who = a.recipientName ? `${a.recipientName} · ` : ''
  return `${who}${where}${a.isDefault ? ' (mặc định)' : ''}`
}

/**
 * Nút "Đặt số lượng lớn" + form gửi yêu cầu tư vấn → POST /me/sales-requests.
 *
 * props:
 * - productName, variantLabel, variantId
 * - availableQty: tồn khay hiện tại — số khay gửi yêu cầu phải lớn hơn tồn này
 * - defaultOpen: mở sẵn form + cuộn tới (bấm "Đặt số lượng lớn" trong thông báo vượt tồn)
 */
export default function BulkOrderForm({ productName, variantLabel, variantId, availableQty = 0, defaultOpen = false }) {
  const navigate = useNavigate()
  const { isLoggedIn, user } = useAuth()
  const requireLogin = useRequireLogin()
  const { showToast } = useToast()
  const rootRef = useRef(null)
  // Chưa đăng nhập thì không mở sẵn (bấm nút sẽ sang trang đăng nhập như thường).
  const [isOpen, setIsOpen] = useState(() => defaultOpen && isLoggedIn)

  // Được gọi từ thông báo vượt tồn → cuộn tới form cho khách thấy ngay.
  useEffect(() => {
    if (!defaultOpen || !rootRef.current) return
    rootRef.current.scrollIntoView({ behavior: 'smooth', block: 'center' })
  }, [defaultOpen])
  const [form, setForm] = useState(EMPTY_FORM)
  const [errors, setErrors] = useState({})
  const [status, setStatus] = useState('idle') // idle | sending | sent
  const [submitError, setSubmitError] = useState('')
  const [addresses, setAddresses] = useState([])
  const [addressesLoading, setAddressesLoading] = useState(false)

  useEffect(() => {
    if (!isOpen || !user?.phone) return
    setForm((prev) => (prev.phone ? prev : { ...prev, phone: user.phone }))
  }, [isOpen, user?.phone])

  useEffect(() => {
    if (!isOpen || !isLoggedIn) return
    let cancelled = false
    setAddressesLoading(true)
    addressesApi
      .list()
      .then((list) => {
        if (cancelled) return
        const items = Array.isArray(list) ? list : []
        setAddresses(items)
        const def = items.find((a) => a.isDefault) || items[0]
        setForm((prev) => ({
          ...prev,
          addressId: prev.addressId || (def ? String(def.id) : ''),
          phone: prev.phone || user?.phone || def?.phone || '',
        }))
      })
      .catch(() => {
        if (!cancelled) setAddresses([])
      })
      .finally(() => {
        if (!cancelled) setAddressesLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [isOpen, isLoggedIn, user?.phone])

  function updateField(field, value) {
    setForm((prev) => ({ ...prev, [field]: value }))
  }

  function openPanel() {
    if (!requireLogin('Vui lòng đăng nhập để đặt số lượng lớn.')) return
    setIsOpen((open) => !open)
  }

  async function handleSubmit(e) {
    e.preventDefault()
    setSubmitError('')

    if (!requireLogin('Vui lòng đăng nhập để đặt số lượng lớn.')) return

    const stock = Math.max(0, Number(availableQty) || 0)
    const newErrors = validate(form, addresses, stock)
    setErrors(newErrors)
    if (Object.keys(newErrors).length > 0) return

    const trays = Number(form.trays)
    const selected = addresses.find((a) => String(a.id) === String(form.addressId))
    const addressText = selected ? selected.fullText || formatAddress(selected) : ''
    const payload = {
      summary: buildSummary({
        productName,
        variantLabel,
        trays,
        phone: form.phone,
        addressText,
        note: form.note,
      }),
      requestedQty: trays,
      availableQty: stock,
      contactPhone: form.phone.replace(/\s/g, ''),
      contactAddress: addressText || null,
      shipAddressId: form.addressId ? Number(form.addressId) : null,
      lines: variantId
        ? [{ variantId: Number(variantId), unit: 'pack', qty: trays }]
        : undefined,
    }

    setStatus('sending')
    try {
      const result = await salesRequestsApi.create(payload)
      // Báo góc phải (giống các thông báo khác); bấm nút thì sang danh sách yêu cầu, lọc sẵn yêu cầu này.
      showToast('Cảm ơn bạn, cửa hàng đã nhận yêu cầu!', {
        action: {
          label: 'Bấm vào đây để xem yêu cầu',
          onClick: () => navigate(myRequestFilterPath(result.code)),
        },
      })
      setStatus('sent')
      const def = addresses.find((a) => a.isDefault) || addresses[0]
      setForm({
        ...EMPTY_FORM,
        phone: user?.phone || '',
        addressId: def ? String(def.id) : '',
      })
      setErrors({})
    } catch (err) {
      setStatus('idle')
      setSubmitError(friendlySubmitError(err))
    }
  }

  return (
    <div className="bulk-order" ref={rootRef}>
      <button
        type="button"
        className="bulk-order__toggle"
        aria-expanded={isOpen}
        aria-controls="bulk-order-panel"
        onClick={openPanel}
      >
        <TruckIcon size={26} />
        <span>Đặt số lượng lớn vượt tồn</span>
        {isOpen ? <ChevronUpIcon /> : <ChevronDownIcon />}
      </button>

      {isOpen && (
        <form id="bulk-order-panel" className="bulk-order__panel" onSubmit={handleSubmit} noValidate>
          <p className="bulk-order__hint">
            Cửa hàng sẽ liên hệ để xác nhận khả năng đáp ứng và báo giá.
          </p>
          <p className="bulk-order__product">
            {productName} &nbsp;-&nbsp; {variantLabel}
          </p>

          <label className="bulk-order__field">
            Số khay dự kiến
            <span className="bulk-order__input-suffix">
              <input
                type="number"
                min={Math.max(1, Math.max(0, Number(availableQty) || 0) + 1)}
                placeholder="Nhập số khay"
                value={form.trays}
                onChange={(e) => {
                  updateField('trays', e.target.value)
                  if (errors.trays) setErrors((prev) => ({ ...prev, trays: undefined }))
                }}
              />
              <span>khay</span>
            </span>
            {Number(availableQty) > 0 ? (
              <span className="bulk-order__stock-hint">
                Phải lớn hơn {Number(availableQty).toLocaleString('vi-VN')} khay đang có trên web.
              </span>
            ) : null}
            {errors.trays && <span className="field-error">{errors.trays}</span>}
          </label>

          <label className="bulk-order__field">
            Địa chỉ nhận hàng
            {addressesLoading ? (
              <span className="bulk-order__muted">Đang tải sổ địa chỉ…</span>
            ) : addresses.length === 0 ? (
              <span className="bulk-order__muted">
                Chưa có địa chỉ.{' '}
                <Link to={ROUTES.ADDRESSES}>Thêm địa chỉ</Link>
              </span>
            ) : (
              <select
                value={form.addressId}
                onChange={(e) => updateField('addressId', e.target.value)}
              >
                <option value="">Chọn địa chỉ</option>
                {addresses.map((a) => (
                  <option key={a.id} value={String(a.id)}>
                    {addressOptionLabel(a)}
                  </option>
                ))}
              </select>
            )}
            {errors.addressId && <span className="field-error">{errors.addressId}</span>}
          </label>

          <label className="bulk-order__field">
            Số điện thoại liên hệ
            <input
              type="tel"
              placeholder="Nhập số điện thoại"
              value={form.phone}
              onChange={(e) => updateField('phone', e.target.value)}
            />
            {errors.phone && <span className="field-error">{errors.phone}</span>}
          </label>

          <label className="bulk-order__field">
            Ghi chú (không bắt buộc)
            <textarea
              rows={3}
              placeholder="Ví dụ: thời gian nhận, yêu cầu đóng gói..."
              value={form.note}
              onChange={(e) => updateField('note', e.target.value)}
            />
          </label>

          <button type="submit" className="bulk-order__submit" disabled={status === 'sending'}>
            {status === 'sending' ? 'Đang gửi...' : 'Gửi yêu cầu'}
          </button>

          {submitError ? (
            <p className="bulk-order__error" role="alert">
              {submitError}
            </p>
          ) : null}

          <p className="bulk-order__note">
            <InfoIcon size={22} />
            <span>
              Đây là yêu cầu tư vấn, chưa phải đơn hàng.
              <br />
              Bạn chưa cần thanh toán ở bước này.
            </span>
          </p>
        </form>
      )}
    </div>
  )
}
