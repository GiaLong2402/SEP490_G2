import { lazy } from 'react';
import type { FeatureRoute } from '@/shared/lib/route';

const ProductionOverheadPage = lazy(() => import('./pages/ProductionOverheadPage'));

export const productionOverheadRoutes: FeatureRoute[] = [
  {
    path: 'production-overhead',
    element: <ProductionOverheadPage />,
    permission: ['inventory', 'admin', 'reports'],
  },
];
