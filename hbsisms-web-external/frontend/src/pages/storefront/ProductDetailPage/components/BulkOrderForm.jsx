import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { ChevronDownIcon, ChevronUpIcon, InfoIcon, PlusIcon, TruckIcon } from '@/components/icons/Icons'
import { addressesApi } from '@/api/addresses'
import { shippingApi } from '@/api/shipping'
import AddressDistance from '@/components/storefront/AddressDistance/AddressDistance'
import AddressFormDialog from '@/components/storefront/AddressFormDialog/AddressFormDialog'
import IconAction from '@/components/ui/IconAction'
import { salesRequestsApi } from '@/api/salesRequests'
import { useAuth } from '@/context/AuthContext'
import { useToast } from '@/context/ToastContext'
import { useRequireLogin } from '@/hooks/useRequireLogin'
import { myRequestFilterPath } from '@/constants/routes'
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
    errors.addressId = 'Bạn chưa có địa chỉ nhận hàng. Bấm "Thêm địa chỉ" để tạo.'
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
  const [quotesById, setQuotesById] = useState({})
  const [addOpen, setAddOpen] = useState(false)
  const [addressListOpen, setAddressListOpen] = useState(false)

  // Km + cách giao cho từng địa chỉ — cùng nguồn với trang Thanh toán.
  const addressIdsKey = addresses.map((a) => a.id).join(',')
  useEffect(() => {
    if (!addressIdsKey) return
    const ctrl = new AbortController()
    addressIdsKey.split(',').forEach((id) => {
      shippingApi
        .quote({ addressId: Number(id), subtotal: 0 }, ctrl.signal)
        .then((q) => setQuotesById((prev) => ({ ...prev, [id]: q })))
        .catch(() => {})
    })
    return () => ctrl.abort()
  }, [addressIdsKey])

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

          <div className="bulk-order__field" role="group" aria-labelledby="bulk-order-address-label">
            <div className="bulk-order__field-head">
              <span id="bulk-order-address-label">Địa chỉ nhận hàng</span>
              {addresses.length > 0 && (
                <IconAction label="Thêm địa chỉ" tipAlign="end" onClick={() => setAddOpen(true)}>
                  <PlusIcon size={18} />
                </IconAction>
              )}
            </div>
            {addressesLoading ? (
              <span className="bulk-order__muted">Đang tải sổ địa chỉ…</span>
            ) : addresses.length === 0 ? (
              <div className="bulk-order__empty">
                <span>Bạn chưa có địa chỉ nhận hàng.</span>
                <button type="button" className="bulk-order__add" onClick={() => setAddOpen(true)}>
                  <PlusIcon size={16} /> Thêm địa chỉ
                </button>
              </div>
            ) : (
              (() => {
                const sel = addresses.find((a) => String(a.id) === String(form.addressId))
                return (
                  <>
                    {/* Thu gọn: chỉ địa chỉ đang chọn. Mở: cả danh sách. Hai khối trượt chéo bằng grid-template-rows. */}
                    <div className={`bulk-order__reveal${addressListOpen ? '' : ' is-open'}`} inert={addressListOpen}>
                      <div className="bulk-order__reveal-inner">
                        <button
                          type="button"
                          className="bulk-order__address bulk-order__address--summary"
                          aria-expanded={false}
                          aria-controls="bulk-order-address-list"
                          onClick={() => setAddressListOpen(true)}
                        >
                          <span className="bulk-order__address-text">
                            {sel ? (
                              <>
                                <span className="bulk-order__address-line">{sel.fullText || formatAddress(sel)}</span>
                                <AddressDistance quote={quotesById[sel.id]} className="bulk-order__distance" />
                              </>
                            ) : (
                              <span className="bulk-order__address-line is-placeholder">Chọn địa chỉ nhận hàng</span>
                            )}
                          </span>
                          <span className="bulk-order__address-change">
                            Đổi <ChevronDownIcon size={16} />
                          </span>
                        </button>
                      </div>
                    </div>
                    <div className={`bulk-order__reveal${addressListOpen ? ' is-open' : ''}`} inert={!addressListOpen}>
                      <div className="bulk-order__reveal-inner">
                        <div
                          id="bulk-order-address-list"
                          className="bulk-order__addresses"
                          role="radiogroup"
                          aria-labelledby="bulk-order-address-label"
                        >
                          <button
                            type="button"
                            className="bulk-order__collapse"
                            aria-expanded={true}
                            onClick={() => setAddressListOpen(false)}
                          >
                            Thu gọn <ChevronDownIcon size={16} />
                          </button>
                          {addresses.map((a) => {
                            const checked = String(a.id) === String(form.addressId)
                            return (
                              <label key={a.id} className={`bulk-order__address${checked ? ' is-active' : ''}`}>
                                <input
                                  type="radio"
                                  name="bulk-order-address"
                                  value={String(a.id)}
                                  checked={checked}
                                  onChange={() => {
                                    updateField('addressId', String(a.id))
                                    if (errors.addressId) setErrors((prev) => ({ ...prev, addressId: undefined }))
                                  }}
                                  onClick={() => setAddressListOpen(false)}
                                />
                                <span className="bulk-order__address-text">
                                  <span className="bulk-order__address-line">
                                    {a.fullText || formatAddress(a)}
                                    {a.isDefault ? <span className="bulk-order__address-default"> (Mặc định)</span> : null}
                                  </span>
                                  <AddressDistance quote={quotesById[a.id]} className="bulk-order__distance" />
                                </span>
                              </label>
                            )
                          })}
                        </div>
                      </div>
                    </div>
                  </>
                )
              })()
            )}
            {errors.addressId && <span className="field-error">{errors.addressId}</span>}
          </div>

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
            Bạn có ghi chú gì cho cửa hàng không?
            <textarea
              rows={3}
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
            <InfoIcon size={18} />
            <span>
              Đây là yêu cầu tư vấn, chưa phải đơn hàng.
              <br />
              Bạn chưa cần thanh toán ở bước này.
            </span>
          </p>
        </form>
      )}

      <AddressFormDialog
        open={addOpen}
        onClose={() => setAddOpen(false)}
        forceDefault={addresses.length === 0}
        onSaved={(saved) => {
          if (!saved?.id) return
          setAddresses((prev) => {
            const rest = saved.isDefault ? prev.map((x) => ({ ...x, isDefault: false })) : prev
            return [...rest.filter((x) => x.id !== saved.id), saved]
          })
          updateField('addressId', String(saved.id))
          setAddressListOpen(false)
          setErrors((prev) => ({ ...prev, addressId: undefined }))
        }}
      />
    </div>
  )
}
