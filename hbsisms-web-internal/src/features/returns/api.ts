import { api, type ListQuery, type Page } from '@/shared/api/client';
import type { ID } from '@/shared/domain/entities';
import type {
  ReturnableOrder,
  ReturnInput,
  ReturnListItem,
  ReturnStatus,
} from './types';

export interface ReturnQuery extends ListQuery {
  status?: string;
}

export const returnsApi = {
  list: (query: ReturnQuery, signal?: AbortSignal) => api.get<Page<ReturnListItem>>('/returns', query, signal),
  returnableOrders: (q?: string, deliveryId?: ID) =>
    api.get<ReturnableOrder[]>('/returns/returnable-orders', {
      q,
      deliveryId: deliveryId ?? undefined,
    }),
  create: (body: ReturnInput) => api.post<ReturnListItem>('/returns', body),
  /**
   * `received` → cộng tồn / nhả HOLD.
   * `discarded` → bỏ cả phiếu (không nhập tồn; còn HOLD thì trừ giữ).
   * Hoàn tiền không qua đây — dùng `paymentsApi.refund` kèm `returnId`.
   */
  setStatus: (id: ID, status: Exclude<ReturnStatus, 'refunded'>) =>
    api.patch<void>(`/returns/${id}/status`, { status }),
  /** Đính kèm / cập nhật ảnh bill Cloudinary cho phiếu đã hoàn tiền. */
  attachRefundProof: (id: ID, refundProofUrl: string) =>
    api.patch<void>(`/returns/${id}/refund-proof`, { refundProofUrl }),
};
