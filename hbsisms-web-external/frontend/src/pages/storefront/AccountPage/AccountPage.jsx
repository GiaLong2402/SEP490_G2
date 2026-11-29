import { useEffect, useState } from 'react'
import { useLocation } from 'react-router-dom'
import AccountShell from '@/components/storefront/AccountShell/AccountShell'
import Button from '@/components/ui/Button'
import { CheckIcon, MailIcon, PhoneIcon, UserIcon } from '@/components/icons/Icons'
import { profileApi } from '@/api/profile'
import { ROUTES } from '@/constants/routes'
import { useAuth } from '@/context/AuthContext'
import AddressBookSection from './AddressBookSection'
import './AccountPage.css'

export default function AccountPage() {
  const { user, isLoggedIn, applyUser } = useAuth()
  const { hash } = useLocation()
  const [savedFlash, setSavedFlash] = useState(false)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState('')

  useEffect(() => {
    if (hash !== '#dia-chi') return
    const el = document.getElementById('dia-chi')
    if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }, [hash])

  const displayName = user?.name || 'Khách hàng'

  const [savedForm, setSavedForm] = useState(() => ({
    fullName: displayName,
    phone: user?.phone || '',
    email: user?.email || '',
  }))
  const [form, setForm] = useState(savedForm)
  const isDirty = ['fullName', 'email'].some((key) => form[key] !== savedForm[key])

  useEffect(() => {
    if (!user) return
    const next = {
      fullName: user.name || '',
      phone: user.phone || '',
      email: user.email || '',
    }
    setSavedForm(next)
    setForm(next)
    // eslint-disable-next-line react-hooks/exhaustive-deps -- sync when auth user identity changes
  }, [user?.id, user?.name, user?.phone, user?.email])

  function updateField(key, value) {
    setForm((prev) => ({ ...prev, [key]: value }))
  }

  async function handleSave(e) {
    e.preventDefault()
    if (!isLoggedIn) return
    setSaving(true)
    setSaveError('')
    try {
      const updated = await profileApi.update({
        fullName: form.fullName,
        email: form.email,
      })
      applyUser(updated)
      setSavedForm({
        ...form,
        fullName: updated.name || form.fullName,
        phone: updated.phone || form.phone,
        email: updated.email || '',
      })
      setForm((prev) => ({
        ...prev,
        fullName: updated.name || prev.fullName,
        phone: updated.phone || prev.phone,
        email: updated.email || '',
      }))
      setSavedFlash(true)
      window.setTimeout(() => setSavedFlash(false), 2200)
    } catch (err) {
      setSaveError(err.message || 'Không lưu được hồ sơ.')
    } finally {
      setSaving(false)
    }
  }

  function handleReset() {
    setForm(savedForm)
    setSaveError('')
  }

  return (
    <AccountShell
      title="Tài khoản"
      breadcrumbs={[{ label: 'Trang chủ', to: ROUTES.HOME }, { label: 'Tài khoản' }]}
    >
      <div className="account-card account-card--flush account-panel">
        <form onSubmit={handleSave}>
          <section className="account-section">
            <div className="account-section__head">
              <h2>Thông tin cá nhân</h2>
              <p>Cập nhật tên và email liên hệ. Số điện thoại dùng để đăng nhập.</p>
            </div>
            {saveError && (
              <p className="account-note" role="alert">
                {saveError}
              </p>
            )}
            <div className="account-grid">
              <label className="account-field account-field--full">
                <span className="account-field__label">Họ và tên</span>
                <span className="account-input">
                  <UserIcon size={18} />
                  <input
                    type="text"
                    value={form.fullName}
                    onChange={(e) => updateField('fullName', e.target.value)}
                    autoComplete="name"
                    placeholder="Nhập họ và tên"
                    disabled={!isLoggedIn || saving}
                  />
                </span>
              </label>

              <label className="account-field">
                <span className="account-field__label">Số điện thoại</span>
                <span className="account-input">
                  <PhoneIcon size={18} />
                  <input
                    type="tel"
                    value={form.phone}
                    readOnly
                    autoComplete="tel"
                    placeholder="Chưa có số điện thoại"
                  />
                </span>
              </label>

              <label className="account-field">
                <span className="account-field__label">Email (không bắt buộc)</span>
                <span className="account-input">
                  <MailIcon size={18} />
                  <input
                    type="email"
                    value={form.email}
                    onChange={(e) => updateField('email', e.target.value)}
                    autoComplete="email"
                    placeholder="you@email.com"
                    disabled={!isLoggedIn || saving}
                  />
                </span>
              </label>
            </div>

            {(isDirty || saving || savedFlash) && (
              <div className="account-actions account-actions--in-section" role="status">
                {savedFlash && !isDirty ? (
                  <span className="account-actions__flash">
                    <CheckIcon size={16} /> Đã lưu thay đổi
                  </span>
                ) : (
                  <>
                    <Button type="button" variant="ghost" pill onClick={handleReset} disabled={saving}>
                      Hủy
                    </Button>
                    <Button type="submit" variant="primary" pill disabled={!isLoggedIn || saving}>
                      <CheckIcon size={18} />
                      {saving ? 'Đang lưu…' : 'Lưu thông tin'}
                    </Button>
                  </>
                )}
              </div>
            )}
          </section>
        </form>

        <AddressBookSection />
      </div>
    </AccountShell>
  )
}
