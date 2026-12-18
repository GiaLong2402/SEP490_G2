import type { FeatureRoute } from '@/shared/lib/route';

// Tạm ẩn Voucher và Đánh giá: BE chưa có endpoint /vouchers, /reviews.
// Khi BE xong: bỏ comment bên dưới và thêm lại 2 mục trong app/navigation.ts
// (Vai trò kho cũng có quyền products để xem hàng, nên gắn voucher và đánh giá với quyền customers).
//
// import { lazy } from 'react';
// const VouchersPage = lazy(() => import('./pages/VouchersPage'));
// const ReviewsPage = lazy(() => import('./pages/ReviewsPage'));
//
// export const marketingRoutes: FeatureRoute[] = [
//   { path: 'vouchers', element: <VouchersPage />, permission: 'customers' },
//   { path: 'reviews', element: <ReviewsPage />, permission: 'customers' },
// ];
export const marketingRoutes: FeatureRoute[] = [];
