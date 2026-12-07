import { lazy } from 'react';
import type { FeatureRoute } from '@/shared/lib/route';

const SuppliersPage = lazy(() => import('./pages/SuppliersPage'));
const SupplierDetailPage = lazy(() => import('./pages/SupplierDetailPage'));

export const supplierRoutes: FeatureRoute[] = [
  { path: 'suppliers', element: <SuppliersPage />, permission: 'inventory' },
  { path: 'suppliers/:id', element: <SupplierDetailPage />, permission: 'inventory' },
];
