import { api } from '@/shared/api/client';
import type {
  CostItemBalance,
  CostItemType,
  CostMovement,
  CostPeriod,
  CostRunningBalance,
  OverheadAllocation,
} from './types';

export const costingApi = {
  list: () => api.get<CostPeriod[]>('/cost-periods'),
  open: () => api.get<CostPeriod>('/cost-periods/open'),
  get: (id: number) => api.get<CostPeriod>(`/cost-periods/${id}`),
  balances: (id: number, itemType?: CostItemType) =>
    api.get<CostItemBalance[]>(`/cost-periods/${id}/balances`, itemType ? { itemType } : undefined),
  runningBalances: (itemType?: CostItemType) =>
    api.get<CostRunningBalance[]>(
      '/cost-periods/running-balances',
      itemType ? { itemType } : undefined,
    ),
  /** Sổ lịch sử đơn giá vốn bình quân theo mặt hàng (mặc định 90 ngày gần nhất). */
  movements: (params: {
    itemType: CostItemType;
    itemId: number;
    fromDate?: string;
    toDate?: string;
  }) =>
    api.get<CostMovement[]>('/cost-periods/movements', {
      itemType: params.itemType,
      itemId: params.itemId,
      fromDate: params.fromDate,
      toDate: params.toDate,
    }),
  /** Phân bổ OH theo lệnh sau khóa sổ. */
  overheadAllocations: (periodId: number) =>
    api.get<OverheadAllocation>(`/cost-periods/${periodId}/overhead-allocations`),
  openPeriod: (yearMonth: string) => api.post<CostPeriod>('/cost-periods', { yearMonth }),
  closePeriod: (id: number, body?: { confirmZeroOverhead?: boolean }) =>
    api.post<CostPeriod>(`/cost-periods/${id}/close`, body ?? {}),
  /** Task 58 — mở lại kỳ đã khóa. */
  reopenPeriod: (id: number, reason: string) =>
    api.post<CostPeriod>(`/cost-periods/${id}/reopen`, { reason }),
  /** Hủy kỳ OPEN mở nhầm. */
  discardOpenPeriod: (id: number, reason: string) =>
    api.post<void>(`/cost-periods/${id}/discard`, { reason }),
};
