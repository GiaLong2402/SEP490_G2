import { api, type ListQuery, type Page, type Query } from '@/shared/api/client';
import type { ReceivingRules } from '@/features/suppliers/policy';
import type { ID } from '@/shared/domain/entities';
import type {
  DiscardLotInput,
  DiscardLotResult,
  FinishedReceiptCompleteInput,
  NextLotCodes,
  RawMaterial,
  RawMaterialInput,
  RawMaterialLot,
  RawReceiptCompleteInput,
  RawReceiptCompletionRequest,
  RawReceiptReviewInput,
  ReceiptDetail,
  ReceiptExcessInput,
  ReceiptInput,
  ReceiptListItem,
  ReceiptTotal,
} from './types';

export interface ReceiptQuery extends ListQuery {
  receiptType?: string;
  /** pending | completed | cancelled */
  status?: string;
  /** asc = mã phiếu tăng dần; mặc định giảm dần */
  sort?: string;
  supplierId?: number;
  /** Tình trạng giao hàng (DeliveryStatus), short = giao thiếu, short_pending / excess_pending = còn phần thiếu / phần dư chờ Chủ quyết. */
  delivery?: string;
  /** yyyy-mm-dd: ngày hàng về (đã nhập) / ngày hủy / ngày lập phiếu (đang chờ), tính cả hai đầu. */
  from?: string;
  to?: string;
}

export interface RawMaterialQuery extends Query {
  q?: string;
  /** true = đang dùng, false = ngừng dùng, omit = tất cả */
  activeOnly?: boolean;
  lowStock?: boolean;
  /** Lọc theo khu cất (Khu lạnh / Khu khô). */
  storageLocationId?: number;
}

export const receiptsApi = {
  list: (query: ReceiptQuery, signal?: AbortSignal) => api.get<Page<ReceiptListItem>>('/goods-receipts', query, signal),
  /** Cộng tiền các phiếu đã nhập kho khớp cùng bộ lọc với danh sách (bỏ qua trang). */
  total: (query: Omit<ReceiptQuery, 'page' | 'pageSize' | 'sort'>, signal?: AbortSignal) =>
    api.get<ReceiptTotal>('/goods-receipts/total', query, signal),
  create: (body: ReceiptInput) => api.post<ReceiptListItem>('/goods-receipts', body),
  get: (id: ID, signal?: AbortSignal) => api.get<ReceiptListItem>(`/goods-receipts/${id}`, undefined, signal),
  detail: (id: ID, signal?: AbortSignal) => api.get<ReceiptDetail>(`/goods-receipts/${id}/detail`, undefined, signal),
  /** Mã lô sẽ được cấp nếu xác nhận nhập kho lúc này. */
  nextLotCodes: (id: ID, signal?: AbortSignal) => api.get<NextLotCodes[]>(`/goods-receipts/${id}/lot-codes`, undefined, signal),
  /** Chủ nhập thêm phần giao dư đang chờ. */
  receiveExcess: (id: ID, body: ReceiptExcessInput) => api.post<ReceiptListItem>(`/goods-receipts/${id}/excess`, body),
  rules: (signal?: AbortSignal) => api.get<ReceivingRules>('/goods-receipts/rules', undefined, signal),
  /** Chủ chấp nhận phần giao thiếu, không nhập bù. */
  acceptShort: (id: ID, note: string | null) => api.post<ReceiptListItem>(`/goods-receipts/${id}/short/accept`, { note }),
  /** Chủ không lấy phần giao dư, kho trả lại nhà cung cấp. */
  rejectExcess: (id: ID, note: string | null) => api.post<ReceiptListItem>(`/goods-receipts/${id}/excess/reject`, { note }),
  /** Xác nhận nhập kho phiếu NVL chờ nhập → cộng tồn theo lô. */
  complete: (id: ID, body: RawReceiptCompleteInput) => api.post<ReceiptListItem>(`/goods-receipts/${id}/complete`, body),
  /** Dữ liệu nhân viên kho đã khai, phiếu đang chờ Chủ duyệt nhập kho. */
  completionRequest: (id: ID, signal?: AbortSignal) =>
    api.get<RawReceiptCompletionRequest>(`/goods-receipts/${id}/completion-request`, undefined, signal),
  /** Chủ duyệt / từ chối nhập kho, kèm cách xử lý phần dư / thiếu. */
  reviewCompletion: (id: ID, body: RawReceiptReviewInput) =>
    api.post<ReceiptListItem>(`/goods-receipts/${id}/completion-request/review`, body),
  /**
   * Nhập kho phiếu thành phẩm sinh từ lệnh sản xuất (dòng 52, đã chốt 24/11/2026 — backend chưa nhận phiếu thành phẩm).
   * Xong thì lệnh tự chuyển Hoàn thành; giá vốn / khay lưu vào đơn giá dòng phiếu.
   */
  completeFinished: (id: ID, body: FinishedReceiptCompleteInput) => api.post<ReceiptListItem>(`/goods-receipts/${id}/complete`, body),
  /**
   * Hủy phiếu chờ nhập, lý do bắt buộc. supplierLate: hủy vì nhà cung cấp trễ → tính một lần giao trễ.
   * shelfLifeRejected: hủy vì hàng không đạt hạn dùng → tính một phiếu giao thiếu.
   */
  cancel: (id: ID, body: { reason: string; supplierLate?: boolean; shelfLifeRejected?: boolean }) => api.post<ReceiptListItem>(`/goods-receipts/${id}/cancel`, body),
  rawMaterialLots: (id: ID, availableOnly = false, signal?: AbortSignal) =>
    api.get<RawMaterialLot[]>(`/raw-materials/${id}/lots`, { availableOnly }, signal),
  /** ĐG bình quân NVL hiện hành (WAC) — dùng định giá xuất SX; chọn lô vẫn FEFO. */
  rawMaterialAvgUnitCost: (id: ID, signal?: AbortSignal) =>
    api.get<{ rawMaterialId: number; avgUnitCost: number | null; source: string }>(
      `/raw-materials/${id}/avg-unit-cost`,
      undefined,
      signal,
    ),
  /** Bỏ phần còn lại của lô NVL (hết hạn / hư) — đã chốt, backend chưa có. Thủ kho / Chủ, không cần duyệt. */
  discardRawLot: (lotId: ID, body: DiscardLotInput) => api.post<DiscardLotResult>(`/raw-material-lots/${lotId}/discard`, body),
  rawMaterials: (query: RawMaterialQuery = {}, signal?: AbortSignal) => api.get<RawMaterial[]>('/raw-materials', query, signal),
  getRawMaterial: (id: ID, signal?: AbortSignal) => api.get<RawMaterial>(`/raw-materials/${id}`, undefined, signal),
  createRawMaterial: (body: RawMaterialInput) => api.post<RawMaterial>('/raw-materials', body),
  updateRawMaterial: (id: ID, body: RawMaterialInput) => api.put<RawMaterial>(`/raw-materials/${id}`, body),
};
