import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import { ArrowRightIcon, CheckIcon, CloseIcon, InfoIcon } from '@/components/icons/Icons'
import '@/components/ui/Toast.css'

const ToastContext = createContext(null)

/** Thời gian thông báo tự ẩn (ms) */
const DURATION = 5000

/**
 * Thông báo nhỏ góc màn hình, tự ẩn sau 5 giây.
 *
 *   const { showToast } = useToast()
 *   showToast('Sản phẩm đã được thêm vào giỏ hàng')
 *   showToast('Tối đa 15 khay…', { tone: 'warning' })  // biểu tượng "i" màu cam
 *
 * Có nút bấm (`action`): thông báo đứng yên tới khi khách bấm nút hoặc ✕.
 * Truyền thêm `duration` (ms) thì vẫn có nút nhưng tự ẩn sau thời gian đó.
 * Khung thông báo nằm ngoài Router → không đặt <Link> trong message; chuyển trang trong action.onClick.
 *
 *   showToast('Cảm ơn bạn…', {
 *     description: 'Để xem yêu cầu thì',
 *     action: { label: 'bấm vào đây', onClick: () => navigate('/…') },
 *   })
 */
export function ToastProvider({ children }) {
  const [toast, setToast] = useState(null) // { id, message, tone, description, action, duration }
  const timer = useRef(null)

  const dismiss = useCallback(() => {
    window.clearTimeout(timer.current)
    setToast(null)
  }, [])

  const showToast = useCallback((message, { tone = 'success', description, action, duration } = {}) => {
    window.clearTimeout(timer.current)
    // Có nút mà không truyền duration → đứng yên; còn lại tự ẩn.
    const hideAfter = action && duration == null ? null : duration ?? DURATION
    setToast({ id: Date.now(), message, tone, description, action, duration: hideAfter })
    if (hideAfter != null) timer.current = window.setTimeout(() => setToast(null), hideAfter)
  }, [])

  useEffect(() => () => window.clearTimeout(timer.current), [])

  const value = useMemo(() => ({ showToast, dismissToast: dismiss }), [showToast, dismiss])

  const classes = toast
    ? [
        'toast',
        toast.tone === 'warning' ? 'toast--warning' : '',
        toast.action ? 'toast--action' : '',
        toast.duration == null ? 'toast--sticky' : '',
      ]
        .filter(Boolean)
        .join(' ')
    : ''

  return (
    <ToastContext.Provider value={value}>
      {children}
      <div className="toast-region" role="status" aria-live="polite">
        {toast && (
          <div
            key={toast.id}
            className={classes}
            // Mờ dần ngay trước khi tự ẩn (Toast.css)
            style={toast.duration != null ? { '--toast-out-delay': `${toast.duration - 300}ms` } : undefined}
          >
            <span className="toast__icon" aria-hidden="true">
              {toast.tone === 'warning' ? <InfoIcon size={18} /> : <CheckIcon size={18} />}
            </span>

            {toast.action ? (
              <div className="toast__body">
                <strong className="toast__title">{toast.message}</strong>
                <span className="toast__desc">
                  {toast.description ? `${toast.description} ` : null}
                  <button
                    type="button"
                    className="toast__action"
                    onClick={() => {
                      dismiss()
                      toast.action.onClick()
                    }}
                  >
                    {toast.action.label}
                    <ArrowRightIcon size={16} />
                  </button>
                </span>
              </div>
            ) : (
              <span>{toast.message}</span>
            )}

            {toast.action ? (
              <button type="button" className="toast__close" aria-label="Đóng thông báo" onClick={dismiss}>
                <CloseIcon size={16} />
              </button>
            ) : null}
          </div>
        )}
      </div>
    </ToastContext.Provider>
  )
}

export function useToast() {
  const ctx = useContext(ToastContext)
  if (!ctx) throw new Error('useToast phải dùng bên trong ToastProvider')
  return ctx
}
