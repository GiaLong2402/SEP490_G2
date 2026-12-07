import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { suppliersApi, type SupplierQuery } from './api';

export const useSuppliers = (query: SupplierQuery) =>
  useQuery({ queryKey: ['suppliers', query], queryFn: ({ signal }) => suppliersApi.list(query, signal), placeholderData: keepPreviousData });
/** Danh sách đầy đủ cho ô chọn và bộ lọc, gồm cả nhà cung cấp đã ngừng giao dịch. */
export const useSupplierSummary = (id: number) =>
  useQuery({ queryKey: ['supplier-summary', id], queryFn: ({ signal }) => suppliersApi.summary(id, signal), enabled: id > 0 });
export const useSupplierPrices = (id: number) =>
  useQuery({ queryKey: ['supplier-prices', id], queryFn: ({ signal }) => suppliersApi.prices(id, signal), enabled: id > 0 });
export const useSupplierSuggestions = (rawMaterialId: number) =>
  useQuery({
    queryKey: ['supplier-suggestions', rawMaterialId],
    queryFn: ({ signal }) => suppliersApi.suggestions(rawMaterialId, signal),
    enabled: rawMaterialId > 0,
    staleTime: 60_000,
  });
export const useSupplierOptions = () => useQuery({ queryKey: ['supplier-options'], queryFn: ({ signal }) => suppliersApi.options(signal), staleTime: 60_000 });
