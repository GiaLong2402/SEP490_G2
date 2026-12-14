import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { dateTime } from '@/shared/lib/format';
import { Chip, LinkButton } from '@/shared/ui';
import { formatPlannedQty } from '../qtyDisplay';
import type { ProductionOrder } from '../types';

/** Lúc lệnh nháp bắt đầu chờ Chủ duyệt. */
export const awaitingSince = (o: ProductionOrder) => o.createdAt;

/** Các ô lệnh sản xuất trong danh sách Chờ duyệt (chỉ DRAFT). */
export const awaitingApprovalCells: Record<string, (o: ProductionOrder) => ReactNode> = {
  type: () => <Chip tone="neutral">Lệnh sản xuất</Chip>,
  title: (o) => (
    <div className="min-w-[240px] max-w-[420px]">
      <Link to={`/production-orders/${o.id}`} className="font-medium text-primary hover:underline">
        {o.code} · {o.productName}
      </Link>
      <div className="mt-0.5 text-small text-ink-muted">{formatPlannedQty(o)}</div>
      {!o.allMaterialsSufficient && <div className="text-small text-red-fg">Thiếu nguyên liệu</div>}
    </div>
  ),
  by: (o) => o.creatorName ?? '—',
  at: (o) => <span className="whitespace-nowrap">{dateTime(awaitingSince(o))}</span>,
  actions: (o) => <LinkButton to={`/production-orders/${o.id}`}>Xem và duyệt</LinkButton>,
};
