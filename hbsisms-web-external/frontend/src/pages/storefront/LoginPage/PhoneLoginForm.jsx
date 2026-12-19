import { Link } from 'react-router-dom'
import Button from '@/components/ui/Button'
import { ArrowRightIcon, PhoneIcon } from '@/components/icons/Icons'
import { ROUTES } from '@/constants/routes'

/**
 * Bước 1: nhập số điện thoại → Nhận mã OTP
 */
export default function PhoneLoginForm({
  phoneId,
  phone,
  error,
  status,
  phoneInputRef,
  onChangePhone,
  onSubmit,
}) {
  return (
    <>
      <h2 id="auth-card-title">Đăng nhập / Đăng ký</h2>
      <p className="auth-card__lead">
        Nhập số điện thoại để tiếp tục mua hàng tại Hòa Bình.
      </p>

      <form className="auth-form" onSubmit={onSubmit} noValidate>
        <div className="auth-field">
          <div className="auth-field__label-row">
            <label htmlFor={phoneId}>Số điện thoại</label>
            <span className="auth-field__helper">Định dạng +84</span>
          </div>

          <div className="auth-phone">
            <span className="auth-phone__icon" aria-hidden="true">
              <PhoneIcon size={22} />
            </span>
            <span className="auth-phone__prefix">+84</span>
            <span className="auth-phone__divider" aria-hidden="true" />
            <input
              ref={phoneInputRef}
              id={phoneId}
              type="tel"
              inputMode="numeric"
              autoComplete="tel-national"
              placeholder="Nhập số điện thoại"
              value={phone}
              onChange={onChangePhone}
              aria-invalid={Boolean(error)}
              aria-describedby={error ? `${phoneId}-error` : undefined}
            />
          </div>
          {error && (
            <p id={`${phoneId}-error`} className="auth-field__error" role="alert">
              {error}
            </p>
          )}
        </div>

        {/* Firebase reCAPTCHA mount point (hiện ô "Tôi không phải người máy") */}
        <div id="recaptcha-container" className="auth-recaptcha" />

        <Button
          type="submit"
          variant="secondary"
          fullWidth
          className="auth-submit"
          disabled={status === 'sending'}
        >
          {status === 'sending' ? 'Đang gửi...' : 'Nhận mã OTP'}
          {status !== 'sending' && <ArrowRightIcon size={22} />}
        </Button>
      </form>

      <p className="auth-terms">
        Bằng việc tiếp tục, bạn đồng ý với{' '}
        <Link to={ROUTES.POLICY} target="_blank" rel="noopener noreferrer">
          Điều khoản dịch vụ
        </Link>
        {' '}và{' '}
        <Link to={`${ROUTES.POLICY}#bao-mat`} target="_blank" rel="noopener noreferrer">
          Chính sách bảo mật
        </Link>
        {' '}của Hải sản Hòa Bình.
      </p>
    </>
  )
}
