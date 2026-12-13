/** Lý do hủy lệnh sản xuất — chọn nhanh. Đổi chữ thì đổi cả QuickReasons ở API. */
export const CANCEL_REASONS = [
  'Đơn của khách bị hủy hoặc thay đổi',
  'Tạo trùng / tạo nhầm (sai sản phẩm, sai quy cách)',
  'Kho thành phẩm còn đủ, không cần làm',
] as const;
