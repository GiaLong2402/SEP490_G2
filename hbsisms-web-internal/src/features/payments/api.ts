import { api, type ListQuery, type Page } from '@/shared/api/client';
import { API_PATHS } from '@/shared/api/httpPaths';
import type { ID } from '@/shared/domain/entities';
import type { PaymentInput, PaymentListItem, PaymentReconcileFlag, PaymentRefundInput, RefundContext } from './types';

export interface PaymentQuery extends ListQuery {
  method?: string;
  direction?: string;
  status?: string;
  channel?: string;
  orderId?: number | string;
  reconcileFlag?: string;
  /** "asc" = cũ nhất trước; bỏ trống = mới nhất trước */
  sort?: string;
}

export const paymentsApi = {
  list: (query: PaymentQuery, signal?: AbortSignal) =>
    api.get<Page<PaymentListItem>>(API_PATHS.payments.root, query, signal),
  create: (body: PaymentInput) => api.post<PaymentListItem>(API_PATHS.payments.root, body),
  refundContext: (orderId: ID, returnId?: ID | null, signal?: AbortSignal) =>
    api.get<RefundContext>(API_PATHS.payments.refundContext, { orderId, returnId: returnId ?? undefined }, signal),
  refund: (body: PaymentRefundInput) => api.post<PaymentListItem>(API_PATHS.payments.refund, body),
  attachRefundProof: (id: ID, proofUrl: string) =>
    api.patch<PaymentListItem>(API_PATHS.payments.refundProof(id), { proofUrl }),
  markReconcile: (id: number | string, flag: PaymentReconcileFlag) =>
    api.patch<PaymentListItem>(API_PATHS.payments.reconcile(id), { flag }),
};
