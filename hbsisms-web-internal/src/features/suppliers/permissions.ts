import { useAuth } from '@/features/auth';

/**
 * Thêm / sửa / ngừng hợp tác / xóa nhà cung cấp: chỉ Chủ cửa hàng (quyền approve) và Quản trị viên.
 * Nhân viên kho chỉ xem (để chọn nhà cung cấp khi lập phiếu nhập).
 */
export function useCanManageSuppliers(): boolean {
  const { can } = useAuth();
  return can('admin') || can('approve');
}
