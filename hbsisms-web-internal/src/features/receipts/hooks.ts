import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { fetchAllPages } from '@/shared/api/fetchAllPages';
import { useUnits } from '@/features/products';
import { receiptsApi, type RawMaterialQuery, type ReceiptQuery } from './api';

/** Ký hiệu đo lường giữ nguyên (kg quen hơn "Ki-lô-gam"); đơn vị đếm hiện tên trong danh mục (cai → Cái, cuon → Cuộn). */
const SYMBOL_UNITS = new Set(['kg', 'g', 'l', 'ml']);
export function useUnitLabel() {
  const units = useUnits();
  return (code: string | null | undefined) => {
    if (!code) return '';
    const key = code.trim().toLowerCase();
    if (SYMBOL_UNITS.has(key)) return code;
    return units.data?.find((u) => u.code.toLowerCase() === key)?.name ?? code;
  };
}

export const useReceipts = (query: ReceiptQuery) =>
  useQuery({ queryKey: ['receipts', query], queryFn: ({ signal }) => receiptsApi.list(query, signal), placeholderData: keepPreviousData });
export const useReceiptDetail = (id: number) =>
  useQuery({ queryKey: ['receipts', 'detail', id], queryFn: ({ signal }) => receiptsApi.detail(id, signal), enabled: id > 0 });
/** Dữ liệu nhân viên kho đã khai của phiếu đang chờ Chủ duyệt nhập kho. */
export const useCompletionRequest = (id: number) =>
  useQuery({
    queryKey: ['receipts', 'completion-request', id],
    queryFn: ({ signal }) => receiptsApi.completionRequest(id, signal),
    enabled: id > 0,
    staleTime: 0,
  });
/** Các phiếu còn phần giao thiếu / giao dư chờ Chủ quyết, cho danh sách Chờ duyệt. */
export const usePendingVariance = (kind: 'short_pending' | 'excess_pending', q: string, enabled: boolean) =>
  useQuery({
    queryKey: ['receipts', kind, q],
    queryFn: ({ signal }) => fetchAllPages((page, pageSize) => receiptsApi.list({ q, receiptType: 'raw', delivery: kind, page, pageSize }, signal)),
    placeholderData: keepPreviousData,
    enabled,
  });
/** Quy định nhập kho đang cấu hình (chỉ để hiện; từng dòng phiếu có mức lệch riêng). */
export const useReceivingRules = () =>
  useQuery({ queryKey: ['receipts', 'rules'], queryFn: ({ signal }) => receiptsApi.rules(signal) });
/** Mã lô sắp cấp: luôn hỏi lại khi mở form, vì người khác có thể vừa nhập cùng nguyên liệu. */
export const useNextLotCodes = (id: number) =>
  useQuery({ queryKey: ['receipts', 'lot-codes', id], queryFn: ({ signal }) => receiptsApi.nextLotCodes(id, signal), enabled: id > 0, staleTime: 0, gcTime: 0 });
/** Dòng cộng tiền cuối bảng phiếu nhập (cùng bộ lọc, không theo trang). */
export const useReceiptTotal = (query: Omit<ReceiptQuery, 'page' | 'pageSize' | 'sort'>, enabled = true) =>
  useQuery({ queryKey: ['receipts', 'total', query], queryFn: ({ signal }) => receiptsApi.total(query, signal), placeholderData: keepPreviousData, enabled });
export const useRawMaterials = (query: RawMaterialQuery = {}, enabled = true) =>
  useQuery({
    queryKey: ['raw-materials', query],
    queryFn: ({ signal }) => receiptsApi.rawMaterials(query, signal),
    placeholderData: keepPreviousData,
    enabled,
  });
export const useRawMaterialLots = (id: number | null) =>
  useQuery({
    queryKey: ['raw-material-lots', id],
    queryFn: ({ signal }) => receiptsApi.rawMaterialLots(id as number, false, signal),
    enabled: id !== null,
  });
