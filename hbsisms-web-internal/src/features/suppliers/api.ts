import { api, type ListQuery, type Page } from '@/shared/api/client';
import type { ID } from '@/shared/domain/entities';
import type { SupplierInput, SupplierListItem, SupplierOption, SupplierPrice, SupplierSuggestions, SupplierSummary } from './types';

export interface SupplierQuery extends ListQuery {
  /** active | inactive | bỏ trống = tất cả */
  status?: string;
  /** vessel | market | company | other */
  type?: string;
  /** cold | tray | bag | spice */
  group?: string;
  /** "desc" = mã mới nhất trước; bỏ trống = NCC-001 trước. */
  sort?: string;
}

export const suppliersApi = {
  list: (query: SupplierQuery, signal?: AbortSignal) => api.get<Page<SupplierListItem>>('/suppliers', query, signal),
  /** Toàn bộ nhà cung cấp cho ô chọn / bộ lọc, xếp theo mã NCC-001 trước. */
  options: (signal?: AbortSignal) => api.get<SupplierOption[]>('/suppliers/options', undefined, signal),
  get: (id: ID, signal?: AbortSignal) => api.get<SupplierListItem>(`/suppliers/${id}`, undefined, signal),
  /** Trang chi tiết: số phiếu, tổng tiền đã mua, độ tin cậy giao hàng. */
  summary: (id: ID, signal?: AbortSignal) => api.get<SupplierSummary>(`/suppliers/${id}/summary`, undefined, signal),
  /** Giá mua từng nguyên liệu (gần nhất, thấp nhất, cao nhất, bình quân). */
  prices: (id: ID, signal?: AbortSignal) => api.get<SupplierPrice[]>(`/suppliers/${id}/prices`, undefined, signal),
  /** Gợi ý nên lấy nguyên liệu này từ nhà cung cấp nào (đúng hẹn, giá, giao đủ). */
  suggestions: (rawMaterialId: ID, signal?: AbortSignal) =>
    api.get<SupplierSuggestions>('/suppliers/suggestions', { rawMaterialId }, signal),
  create: (body: SupplierInput) => api.post<SupplierListItem>('/suppliers', body),
  update: (id: ID, body: SupplierInput) => api.put<SupplierListItem>(`/suppliers/${id}`, body),
  /** Chỉ được khi nhà cung cấp chưa có phiếu nhập nào (kể cả đã hủy). */
  remove: (id: ID) => api.delete<void>(`/suppliers/${id}`),
};
