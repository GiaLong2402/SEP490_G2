import { useCallback } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { ROUTES } from '@/constants/routes'
import { useAuth } from '@/context/AuthContext'
import { useToast } from '@/context/ToastContext'

/**
 * Khách chưa đăng nhập (guest) chỉ được xem sản phẩm. Thêm vào giỏ / mua ngay / đặt số lượng lớn
 * phải đăng nhập trước.
 *
 *   const requireLogin = useRequireLogin()
 *   function addToCart() {
 *     if (!requireLogin()) return   // guest → sang trang đăng nhập, xong quay lại đúng trang này
 *     ...
 *   }
 *
 * Trả về true khi đã đăng nhập (được làm tiếp), false khi đã chuyển sang trang đăng nhập.
 */
export function useRequireLogin() {
  const { isLoggedIn } = useAuth()
  const { showToast } = useToast()
  const navigate = useNavigate()
  const location = useLocation()

  return useCallback(
    (message = 'Vui lòng đăng nhập để mua hàng.') => {
      if (isLoggedIn) return true
      showToast(message, { tone: 'warning' })
      navigate(ROUTES.LOGIN, { state: { from: `${location.pathname}${location.search}` } })
      return false
    },
    [isLoggedIn, showToast, navigate, location.pathname, location.search],
  )
}
