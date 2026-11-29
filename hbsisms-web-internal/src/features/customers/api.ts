import { api, type ListQuery, type Page } from '@/shared/api/client';
import type { CustomerAddress, ID } from '@/shared/domain/entities';
import type { AddressInput, CustomerDetail, CustomerInput, CustomerListItem, PriceProposal } from './types';

export interface CustomerQuery extends ListQuery {
  type?: string;
  isActive?: boolean;
}

export const customersApi = {
  list: (query: CustomerQuery, signal?: AbortSignal) => api.get<Page<CustomerListItem>>('/customers', query, signal),
  get: (id: ID) => api.get<CustomerDetail>(`/customers/${id}`),
  /** API returns 201 + CustomerDetailResponse. */
  create: (body: CustomerInput) => api.post<CustomerDetail>('/customers', body),
  /** API returns 200 + CustomerDetailResponse. */
  update: (id: ID, body: CustomerInput) => api.put<CustomerDetail>(`/customers/${id}`, body),
  /** Task 72 — bật/tăng hạn mức có thể trả về creditChangePending. */
  updateCredit: (id: ID, body: { creditEnabled?: boolean; creditLimit?: number; netDays?: number }) =>
    api.patch<CustomerDetail>(`/customers/${id}/credit`, body),
  /** API returns 200 + CustomerDetailResponse; body `{ isActive }`. */
  setActive: (id: ID, isActive: boolean) => api.patch<CustomerDetail>(`/customers/${id}/active`, { isActive }),
  addresses: (id: ID, signal?: AbortSignal) => api.get<CustomerAddress[]>(`/customers/${id}/addresses`, undefined, signal),
  /** API returns 201 + AddressResponse. */
  addAddress: (id: ID, body: AddressInput) => api.post<CustomerAddress>(`/customers/${id}/addresses`, body),
  /** API returns 200 + AddressResponse. */
  updateAddress: (id: ID, addressId: ID, body: AddressInput) =>
    api.put<CustomerAddress>(`/customers/${id}/addresses/${addressId}`, body),
  deleteAddress: (id: ID, addressId: ID) => api.delete<void>(`/customers/${id}/addresses/${addressId}`),
  /** API returns 204 No Content. */
  proposePrice: (id: ID, body: PriceProposal) => api.post<void>(`/customers/${id}/prices`, body),
};