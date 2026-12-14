import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import type { ReceiptListItem } from './types';

/** Phiếu nguyên liệu: nhân viên kho chỉ hủy phiếu mình tạo, Chủ / Admin hủy mọi phiếu chờ. */
export function useCanCancelReceipt() {
  const { user } = useAuth();
  return (r: ReceiptListItem) => r.receiptType !== 'raw' || isOwnerOrAdmin(user?.roleCode) || (!!user && r.receivedBy === user.id);
}

/** Chỉ Chủ / Admin được lập phiếu cho phần nhà cung cấp giao thiếu. */
export function useCanCompensate() {
  return isOwnerOrAdmin(useAuth().user?.roleCode);
}

/** Chỉ Chủ / Admin được quyết định phần giao dư quá mức cho phép. */
export function useCanDecideExcess() {
  return isOwnerOrAdmin(useAuth().user?.roleCode);
}
