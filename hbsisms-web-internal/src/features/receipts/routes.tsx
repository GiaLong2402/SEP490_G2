import { lazy } from 'react';
import type { FeatureRoute } from '@/shared/lib/route';

const ReceiptsPage = lazy(() => import('./pages/ReceiptsPage'));
const ReceiptDetailPage = lazy(() => import('./pages/ReceiptDetailPage'));

export const receiptRoutes: FeatureRoute[] = [
  { path: 'receipts', element: <ReceiptsPage />, permission: 'inventory' },
  { path: 'receipts/:id', element: <ReceiptDetailPage />, permission: 'inventory' },
];
