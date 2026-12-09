/**
 * Đường dẫn dùng chung — đổi 1 chỗ là toàn app cập nhật.
 */
export const ROUTES = {
  // Storefront (guest + customer)
  HOME: '/',
  PRODUCTS: '/san-pham',
  PRODUCT_DETAIL: '/san-pham/:slug',
  ABOUT: '/ve-hoa-binh',
  CONTACT: '/lien-he',
  /** Chính sách cửa hàng (giao hàng, cọc, hủy, bảo mật) */
  POLICY: '/chinh-sach',
  LOGIN: '/dang-nhap',
  CART: '/gio-hang',
  CHECKOUT: '/thanh-toan',
  PAYMENT_RESULT: '/thanh-toan/ket-qua',
  /** Tiếp tục thanh toán đơn đã tạo — màn QR custom */
  RESUME_PAYMENT: '/thanh-toan/don/:code',
  ACCOUNT: '/tai-khoan',
  /** Gộp trong trang Tài khoản (#dia-chi). URL cũ redirect. */
  ADDRESSES: '/tai-khoan#dia-chi',
  ORDERS: '/don-hang',
  ORDER_DETAIL: '/don-hang/:code',
  ORDER_RECEIPT: '/don-hang/:code/bien-lai',
  REQUEST_DETAIL: '/yeu-cau/:code',

  // Chung
  NOT_FOUND: '*',
}

/** Tạo URL chi tiết sản phẩm từ slug */
export function productDetailPath(slug) {
  return `/san-pham/${slug}`
}

/** URL chi tiết đơn: "HB00123" hoặc "#HB00123" -> /don-hang/HB00123 */
export function orderDetailPath(code) {
  return `/don-hang/${encodeURIComponent(code.replace('#', ''))}`
}

/** URL tiếp tục thanh toán (QR custom): /thanh-toan/don/HB00123 */
export function resumePaymentPath(code) {
  return `/thanh-toan/don/${encodeURIComponent(String(code).replace('#', ''))}`
}

/** URL biên lai của đơn */
export function orderReceiptPath(code) {
  return `${orderDetailPath(code)}/bien-lai`
}

/** URL chi tiết yêu cầu: "YC-0007" -> /yeu-cau/YC-0007 */
export function requestDetailPath(code) {
  return `/yeu-cau/${encodeURIComponent(code)}`
}

/** Trang "Đơn & yêu cầu của tôi" mở sẵn tab Yêu cầu, lọc đúng một yêu cầu theo mã. */
export function myRequestFilterPath(code) {
  return `${ROUTES.ORDERS}?tab=requests&q=${encodeURIComponent(code)}`
}
