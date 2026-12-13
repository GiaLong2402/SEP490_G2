import { useEffect, useState } from 'react'
import AddressFormDialog from '@/components/storefront/AddressFormDialog/AddressFormDialog'
import Button from '@/components/ui/Button'
import IconAction from '@/components/ui/IconAction'
import LoadState from '@/components/ui/LoadState'
import Modal from '@/components/ui/Modal'
import { CheckIcon, MapPinIcon, PencilIcon, PhoneIcon, PlusIcon, TrashIcon } from '@/components/icons/Icons'
import { addressesApi } from '@/api/addresses'
import { shippingApi } from '@/api/shipping'
import AddressDistance from '@/components/storefront/AddressDistance/AddressDistance'
import { useAuth } from '@/context/AuthContext'
import { useAsync } from '@/hooks/useAsync'

/** Khối địa chỉ nhận hàng — dùng trong trang Tài khoản. */
export default function AddressBookSection() {
  const { user } = useAuth()
  const { data: addresses, loading, error, reload } = useAsync((signal) => addressesApi.list(signal), [])
  const list = addresses || []

  // Km + cách giao lấy từ cùng API báo giá phí ship (giống trang Thanh toán).
  const [quotesById, setQuotesById] = useState({})
  useEffect(() => {
    if (!addresses?.length) {
      setQuotesById({})
      return
    }
    const ac = new AbortController()
    setQuotesById({})
    addresses.forEach((a) => {
      shippingApi
        .quote({ addressId: a.id, subtotal: 0 }, ac.signal)
        .then((q) => setQuotesById((prev) => ({ ...prev, [String(a.id)]: q })))
        .catch(() => {})
    })
    return () => ac.abort()
  }, [addresses])

  const [dialog, setDialog] = useState(null)
  const [deleting, setDeleting] = useState(null)
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState('')

  async function run(action) {
    setBusy(true)
    setActionError('')
    try {
      await action()
      reload()
      return true
    } catch (err) {
      setActionError(err.message || 'Thao tác không thành công.')
      return false
    } finally {
      setBusy(false)
    }
  }

  async function confirmDelete() {
    if (await run(() => addressesApi.remove(deleting.id))) setDeleting(null)
  }

  return (
    <>
      <section id="dia-chi" className="account-section account-addresses" aria-labelledby="account-addresses-title">
        <div className="account-addresses__head">
          <div className="account-section__head">
            <h2 id="account-addresses-title">Địa chỉ nhận hàng</h2>
            <p>
              {list.length} địa chỉ · Địa chỉ mặc định được chọn sẵn khi thanh toán
            </p>
          </div>
          <IconAction
            label="Thêm địa chỉ"
            primary
            tipAlign="end"
            className="account-addresses__add"
            onClick={() => setDialog({ mode: 'add' })}
            disabled={loading || Boolean(error)}
          >
            <PlusIcon size={20} />
          </IconAction>
        </div>

        {actionError && (
          <p className="account-note" role="alert">
            {actionError}
          </p>
        )}

        <LoadState
          loading={loading}
          error={error}
          onRetry={reload}
          empty={list.length === 0}
          emptyText="Bạn chưa có địa chỉ nào. Hãy thêm địa chỉ để đặt hàng nhanh hơn."
        >
          <ul className="account-address-list">
            {list.map((addr) => (
              <li key={addr.id} className={`account-address-card ${addr.isDefault ? 'is-default' : ''}`}>
                <div className="account-address-card__top">
                  <span className="account-address-card__icon" aria-hidden="true">
                    <MapPinIcon size={22} />
                  </span>
                  <div className="account-address-card__who">
                    <strong>{addr.recipientName}</strong>
                    <span>
                      <PhoneIcon size={15} />
                      {addr.phone || 'Chưa có số điện thoại'}
                    </span>
                  </div>
                  {addr.isDefault && (
                    <span className="account-address-card__badge">
                      <CheckIcon size={14} />
                      Mặc định
                    </span>
                  )}
                </div>

                <p className="account-address-card__line">{addr.fullText}</p>
                {addr.distanceKm == null ? (
                  <p className="account-address-card__distance is-missing">
                    Chưa gắn khoảng cách — sửa địa chỉ và chọn vị trí trên bản đồ
                  </p>
                ) : (
                  <AddressDistance quote={quotesById[String(addr.id)]} className="account-address-card__distance" />
                )}

                <div className="account-address-card__actions">
                  <IconAction label="Sửa địa chỉ" onClick={() => setDialog({ mode: 'edit', address: addr })}>
                    <PencilIcon size={18} />
                  </IconAction>
                  {!addr.isDefault && (
                    <>
                      <IconAction
                        label="Đặt làm mặc định"
                        disabled={busy}
                        onClick={() => run(() => addressesApi.setDefault(addr))}
                      >
                        <CheckIcon size={18} />
                      </IconAction>
                      <IconAction label="Xóa địa chỉ" danger onClick={() => setDeleting(addr)}>
                        <TrashIcon size={18} />
                      </IconAction>
                    </>
                  )}
                </div>
              </li>
            ))}
          </ul>
        </LoadState>
      </section>

      {dialog && (
        <AddressFormDialog
          key={dialog.address?.id || 'new'}
          open
          address={dialog.address || null}
          forceDefault={list.length === 0}
          defaults={{ recipientName: user?.name || '', phone: user?.phone || '' }}
          onClose={() => setDialog(null)}
          onSaved={reload}
        />
      )}

      <Modal
        open={Boolean(deleting)}
        onClose={() => setDeleting(null)}
        busy={busy}
        size="sm"
        tone="danger"
        icon={<TrashIcon size={22} />}
        title="Xóa địa chỉ này?"
        description={deleting?.fullText}
        footer={
          <>
            <Button variant="ghost" pill onClick={() => setDeleting(null)} disabled={busy}>
              Giữ lại
            </Button>
            <Button variant="danger" pill onClick={confirmDelete} disabled={busy}>
              {busy ? 'Đang xóa…' : 'Xóa địa chỉ'}
            </Button>
          </>
        }
      />
    </>
  )
}
