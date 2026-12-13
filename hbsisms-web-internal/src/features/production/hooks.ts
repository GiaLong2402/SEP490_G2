import { keepPreviousData, useQuery } from '@tanstack/react-query';
import type { ID } from '@/shared/domain/entities';
import { fetchAllPages } from '@/shared/api/fetchAllPages';
import { productionApi, type ProductionOrderQuery } from './api';
import type { ProductionBomProduct, ProductionTrayOption } from './types';

/** Poll 3s làm fallback khi SSE chậm / mất; SSE vẫn invalidate ngay khi có event. */
const PRODUCTION_REFETCH_MS = 3_000;

export const useProductionOrders = (query: ProductionOrderQuery) =>
  useQuery({
    queryKey: ['production-orders', query],
    queryFn: ({ signal }) => productionApi.list(query, signal),
    placeholderData: keepPreviousData,
    refetchInterval: PRODUCTION_REFETCH_MS,
    refetchOnMount: 'always',
  });

/** Mọi lệnh đang chờ Chủ duyệt (nháp + hàng hỏng) — gộp vào danh sách Chờ duyệt của màn Phê duyệt. */
export const useAwaitingApproval = (q: string, enabled: boolean) =>
  useQuery({
    queryKey: ['production-orders', 'awaiting-approval', q],
    queryFn: ({ signal }) => fetchAllPages((page, pageSize) => productionApi.list({ q, awaitingApproval: true, page, pageSize }, signal)),
    placeholderData: keepPreviousData,
    enabled,
  });

export const useProductionOrder = (id: ID) =>
  useQuery({
    queryKey: ['production-order', id],
    queryFn: ({ signal }) => productionApi.get(id, signal),
    enabled: Number.isFinite(id) && id > 0,
    refetchInterval: PRODUCTION_REFETCH_MS,
    refetchOnMount: 'always',
  });

export const useMaterialIssue = (id: ID | null) =>
  useQuery({ queryKey: ['material-issue', id], queryFn: ({ signal }) => productionApi.materialIssue(id as ID, signal), enabled: id !== null });

export interface BomProduct {
  id: ID;
  code: string;
  name: string;
  isProducible: boolean;
  /** Số dòng nguyên liệu trong định mức. */
  bomLines: number | null;
  /** Loại khay chọn khi lập lệnh — khay 1 kg đứng đầu. */
  variants: ProductionTrayOption[];
}

/**
 * Thành phẩm chọn được khi lập lệnh: chỉ SP đã có BOM.
 * Dùng GET /production-orders/bom-products (quyền inventory) — không cần quyền products.
 */
export function useBomProducts() {
  const query = useQuery({
    queryKey: ['production-bom-products'],
    queryFn: ({ signal }) => productionApi.bomProducts(signal),
    staleTime: 60_000,
  });
  const items: BomProduct[] = (query.data ?? []).map((p: ProductionBomProduct) => ({
    id: p.id,
    code: p.code,
    name: p.name,
    isProducible: p.isProducible,
    bomLines: p.bomLineCount,
    variants: p.variants ?? [],
  }));
  return {
    loading: query.isLoading,
    forbidden: false,
    error: query.error,
    items,
  };
}

export const useMaterialPreview = (productId: ID | null, plannedQty: number, variantId: ID | null = null) =>
  useQuery({
    queryKey: ['production-material-preview', productId, plannedQty, variantId],
    queryFn: ({ signal }) => productionApi.materialPreview(productId as ID, plannedQty, variantId, signal),
    enabled: productId !== null && Number.isFinite(plannedQty) && plannedQty > 0,
  });

export const usePackagingPreview = (productId: ID | null, physicalTrayCount: number) =>
  useQuery({
    queryKey: ['production-packaging-preview', productId, physicalTrayCount],
    queryFn: ({ signal }) => productionApi.packagingPreview(productId as ID, physicalTrayCount, signal),
    enabled: productId !== null && Number.isFinite(physicalTrayCount) && physicalTrayCount > 0,
  });

export const useProductVariants = (productId: ID | null) =>
  useQuery({
    queryKey: ['production-product', productId],
    queryFn: ({ signal }) => productionApi.product(productId as ID, signal),
    enabled: productId !== null,
    select: (p) => p.variants.filter((v) => v.isActive),
  });
