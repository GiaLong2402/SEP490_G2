import { api } from '@/shared/api/client';
import type { ProductionOverheadLine, ProductionOverheadMonth } from './types';

export type UpsertProductionOverheadBody = {
  note?: string | null;
  lines: { category: string; amount: number; description?: string | null }[];
};

export const productionOverheadApi = {
  list: () => api.get<ProductionOverheadMonth[]>('/production-overheads'),
  get: (yearMonth: string) => api.get<ProductionOverheadMonth>(`/production-overheads/${yearMonth}`),
  upsert: (yearMonth: string, body: UpsertProductionOverheadBody) =>
    api.put<ProductionOverheadMonth>(`/production-overheads/${yearMonth}`, body),
  remove: (yearMonth: string) => api.delete<void>(`/production-overheads/${yearMonth}`),
};

export function draftLine(): ProductionOverheadLine {
  return { category: 'ELECTRICITY', amount: 0, description: null };
}
