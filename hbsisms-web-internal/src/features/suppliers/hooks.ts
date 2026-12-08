import { keepPreviousData, useQueries, useQuery } from '@tanstack/react-query';
import type { SupplierSuggestions } from './types';
import { suppliersApi, type SupplierQuery } from './api';

export const useSuppliers = (query: SupplierQuery) =>
  useQuery({ queryKey: ['suppliers', query], queryFn: ({ signal }) => suppliersApi.list(query, signal), placeholderData: keepPreviousData });
/** Danh sách đầy đủ cho ô chọn và bộ lọc, gồm cả nhà cung cấp đã ngừng giao dịch. */
export const useSupplierSummary = (id: number) =>
  useQuery({ queryKey: ['supplier-summary', id], queryFn: ({ signal }) => suppliersApi.summary(id, signal), enabled: id > 0 });
export const useSupplierPrices = (id: number) =>
  useQuery({ queryKey: ['supplier-prices', id], queryFn: ({ signal }) => suppliersApi.prices(id, signal), enabled: id > 0 });
const suggestionsQuery = (rawMaterialId: number) => ({
  queryKey: ['supplier-suggestions', rawMaterialId],
  queryFn: ({ signal }: { signal: AbortSignal }) => suppliersApi.suggestions(rawMaterialId, signal),
  enabled: rawMaterialId > 0,
  staleTime: 60_000,
});
/** Gợi ý của nhiều nguyên liệu cùng lúc (dùng chung bộ nhớ đệm với phiếu nhập từ lệnh sản xuất). Chỉ có món đã tải xong. */
export const useSupplierSuggestionsFor = (rawMaterialIds: number[]) =>
  useQueries({
    queries: rawMaterialIds.map(suggestionsQuery),
    combine: (results) => {
      const map = new Map<number, SupplierSuggestions>();
      results.forEach((r) => r.data && map.set(r.data.rawMaterialId, r.data));
      return map;
    },
  });
export const useSupplierOptions = () => useQuery({ queryKey: ['supplier-options'], queryFn: ({ signal }) => suppliersApi.options(signal), staleTime: 60_000 });
