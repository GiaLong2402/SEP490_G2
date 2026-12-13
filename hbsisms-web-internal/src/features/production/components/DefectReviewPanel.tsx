import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Check, X } from 'lucide-react';
import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, num } from '@/shared/lib/format';
import { Button, ConfirmDialog } from '@/shared/ui';
import { productionApi } from '../api';
import { REJECT_REASONS } from '../defectReject';
import { useMaterialIssue } from '../hooks';
import { packLabelOf, plannedTrayCount, reviewQtyParts } from '../qtyDisplay';
import type { DefectReview, ProductionOrder } from '../types';
import { DefectProofGallery } from './DefectProofGallery';
import { ActionBar, HistoryCard, OverviewCard, Section, StepLayout, orderHistory } from './OrderShell';
import { ReasonModal } from './ReasonModal';

/** Bước 03 khi kho đã gửi hàng hỏng: số liệu và ảnh khóa lại, Chủ duyệt hoặc từ chối cả lệnh. */
export function DefectReviewPanel({ order, review }: { order: ProductionOrder; review: DefectReview }) {
  const queryClient = useQueryClient();
  const { user } = useAuth();
  const canReview = isOwnerOrAdmin(user?.roleCode);
  const issue = useMaterialIssue(order.materialIssueId);
  const [deciding, setDeciding] = useState<'approve' | 'reject' | null>(null);
  const qty = reviewQtyParts(order, review);

  const decide = useAction(
    (note: string) => productionApi.reviewDefect(order.id, deciding === 'approve', note.trim() || null),
    {
      success: (r) =>
        r.status === 'awaiting_receipt'
          ? `Đã duyệt, tạo phiếu nhập ${r.finishedReceiptCode ?? ''} chờ nhập kho`
          : 'Đã từ chối, kho sẽ sửa và gửi lại',
      onDone: (r) => {
        setDeciding(null);
        queryClient.setQueryData(['production-order', order.id], r);
        void queryClient.invalidateQueries({ queryKey: ['production-orders'], refetchType: 'all' });
        void queryClient.invalidateQueries({ queryKey: ['receipt'], refetchType: 'all' });
      },
    },
  );

  const cells: { label: string; main: string; sub: string | null; tone?: string }[] = [
    { label: 'Kế hoạch', main: `${num(plannedTrayCount(order))} khay`, sub: packLabelOf(order) },
    { label: 'Đạt', main: qty.good, sub: qty.goodSub },
    { label: 'Hỏng', main: qty.bad, sub: qty.badSub, tone: 'text-red-fg' },
  ];

  return (
    <StepLayout
      aside={
        <>
          <OverviewCard
            items={[
              ['Trạng thái', 'Chờ duyệt hàng hỏng'],
              ['Thành phẩm', order.productName],
              ['Ngày làm xong', date(review.finishedDate)],
              ['Người gửi', review.submittedByName ?? '—'],
              ['Gửi lúc', dateTimeFull(review.submittedAt)],
            ]}
          />
          <HistoryCard events={orderHistory(order, issue.data)} />
        </>
      }
    >
      <Section flush title="Sản lượng kho đã báo">
        <div className="grid grid-cols-1 gap-px bg-line sm:grid-cols-3">
          {cells.map((c) => (
            <div key={c.label} className="bg-card px-4 py-3">
              <div className="text-small text-ink-muted">{c.label}</div>
              <div className={`text-h1 tabular-nums ${c.tone ?? 'text-ink'}`}>{c.main}</div>
              {c.sub && <div className="mt-0.5 text-small text-ink-muted">{c.sub}</div>}
            </div>
          ))}
        </div>
      </Section>

      <Section flush title="Hàng hỏng">
        <DefectProofGallery
          order={{ ...order, defectReason: review.defectReason, defectProofImageUrls: review.defectProofImageUrls }}
        />
      </Section>

      <ActionBar
        actions={
          canReview ? (
            <>
              <Button variant="danger" icon={<X size={15} />} onClick={() => setDeciding('reject')}>
                Từ chối
              </Button>
              <Button variant="primary" icon={<Check size={15} strokeWidth={2.6} />} onClick={() => setDeciding('approve')}>
                Duyệt
              </Button>
            </>
          ) : undefined
        }
      >
        {canReview ? (
          <span>Duyệt thì {qty.good} đạt được chuyển sang chờ nhập kho. Từ chối thì kho sửa rồi gửi lại.</span>
        ) : (
          <span>Đã gửi Chủ duyệt. Cả lệnh chờ đến khi Chủ trả lời, số liệu và ảnh tạm khóa.</span>
        )}
      </ActionBar>

      <ConfirmDialog
        open={deciding === 'approve'}
        title="Duyệt hàng hỏng"
        message={`Lệnh ${order.code}: ${qty.bad} hỏng, ${qty.good} đạt chuyển sang chờ nhập kho.`}
        confirmLabel="Duyệt"
        loading={decide.isPending}
        onConfirm={() => decide.mutate('')}
        onClose={() => setDeciding(null)}
      />
      <ReasonModal
        open={deciding === 'reject'}
        title="Từ chối hàng hỏng"
        message={`Lệnh ${order.code} trả về kho để sửa rồi gửi lại. Kho sẽ thấy lý do này.`}
        reasonLabel="Lý do từ chối"
        reasons={REJECT_REASONS}
        noteMissing="Vui lòng ghi chú để kho biết cách xử lý"
        confirmLabel="Từ chối"
        loading={decide.isPending}
        onConfirm={(reason) => decide.mutate(reason)}
        onClose={() => setDeciding(null)}
      />
    </StepLayout>
  );
}
