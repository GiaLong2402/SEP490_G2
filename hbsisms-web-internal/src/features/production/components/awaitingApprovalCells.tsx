import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { dateTime } from '@/shared/lib/format';
import { Chip, LinkButton } from '@/shared/ui';
import { formatPlannedQty, reviewQtyParts } from '../qtyDisplay';
import type { ProductionOrder } from '../types';

const isDefect = (o: ProductionOrder) => o.status !== 'draft';

/** Lúc lệnh bắt đầu chờ Chủ duyệt. */
export const awaitingSince = (o: ProductionOrder) =>
  (isDefect(o) ? o.defectReview?.submittedAt : null) ?? o.createdAt;

/** Các ô của một lệnh sản xuất trong danh sách Chờ duyệt: mở lệnh để xem nguyên liệu / ảnh rồi duyệt tại đó. */
export const awaitingApprovalCells: Record<string, (o: ProductionOrder) => ReactNode> = {
  type: (o) => (isDefect(o) ? <Chip tone="amber">Hàng hỏng sản xuất</Chip> : <Chip tone="neutral">Lệnh sản xuất</Chip>),
  title: (o) => {
    const review = isDefect(o) ? o.defectReview : null;
    const qty = review ? reviewQtyParts(o, review) : null;
    return (
      <div className="min-w-[240px] max-w-[420px]">
        <Link to={`/production-orders/${o.id}`} className="font-medium text-primary hover:underline">
          {o.code} · {o.productName}
        </Link>
        <div className="mt-0.5 text-small text-ink-muted">
          {review && qty ? `Hỏng ${qty.bad}, đạt ${qty.good} · ${review.defectReason}` : formatPlannedQty(o)}
        </div>
        {!review && !o.allMaterialsSufficient && <div className="text-small text-red-fg">Thiếu nguyên liệu</div>}
      </div>
    );
  },
  by: (o) => (isDefect(o) ? o.defectReview?.submittedByName : o.creatorName) ?? '—',
  at: (o) => <span className="whitespace-nowrap">{dateTime(awaitingSince(o))}</span>,
  actions: (o) => <LinkButton to={`/production-orders/${o.id}`}>Xem và duyệt</LinkButton>,
};
