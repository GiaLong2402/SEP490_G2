import { useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Check, X } from 'lucide-react';
import { Link } from 'react-router-dom';
import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import { awaitingApprovalCells, awaitingSince, useAwaitingApproval, type ProductionOrder } from '@/features/production';
import { AcceptShortDialog, ReceiptExcessModal, RejectExcessDialog, pendingVarianceCells, usePendingVariance, useUnitLabel, varianceSince, type PendingVariance, type ReceiptListItem } from '@/features/receipts';
import { fetchAllPages } from '@/shared/api/fetchAllPages';
import { useAction } from '@/shared/api/useAction';
import { approvalStatusMeta, approvalTypeLabels } from '@/shared/domain/enums';
import { dateTime } from '@/shared/lib/format';
import { Button, Card, Chip, ConfirmDialog, DataTable, LinkButton, FilterBar, FilterSelect, PageHeader, Pagination, SearchBox, StatusChip, Tabs, enumOptions, useListParams, type Column } from '@/shared/ui';
import { approvalsApi } from '../api';
import { formatApprovalNote } from '../formatNote';
import type { ApprovalListItem } from '../types';

type Tab = 'pending' | 'history';
/** Danh sách Chờ duyệt gộp ba nguồn: yêu cầu phê duyệt, lệnh sản xuất và phiếu nhập còn phần giao thiếu / giao dư. */
type PendingRow =
  | { task: ApprovalListItem; order?: undefined; variance?: undefined }
  | { order: ProductionOrder; task?: undefined; variance?: undefined }
  | { variance: PendingVariance; task?: undefined; order?: undefined };
/** Giá trị bộ lọc Loại dành cho lệnh sản xuất (không phải loại yêu cầu phê duyệt). */
const PRODUCTION = 'production';
/** Giá trị bộ lọc Loại dành cho phần giao thiếu / giao dư của phiếu nhập. */
const SHORT = 'receipt_short';
const EXCESS = 'receipt_excess';
const PAGE_SIZE = 15;
type DecideKind = 'approved' | 'recount' | 'cancel' | 'rejected';

const sentAt = (row: PendingRow) => new Date(row.task ? row.task.createdAt : row.order ? awaitingSince(row.order) : varianceSince(row.variance)).toISOString();

export default function ApprovalsPage() {
  const { user } = useAuth();
  const isOwner = isOwnerOrAdmin(user?.roleCode);
  const unitLabel = useUnitLabel();
  const list = useListParams(['approvalType', 'tab'] as const);
  const tab: Tab = list.filters.tab === 'history' ? 'history' : 'pending';
  const type = list.filters.approvalType;
  const query = { q: list.q, page: list.page, approvalType: type };
  const history = useQuery({ queryKey: ['approvals', query], queryFn: ({ signal }) => approvalsApi.list(query, signal), placeholderData: keepPreviousData, enabled: tab === 'history' });
  const wantsTasks = tab === 'pending' && ![PRODUCTION, SHORT, EXCESS].includes(type);
  const wantsOrders = tab === 'pending' && isOwner && (!type || type === PRODUCTION);
  const wantsShort = tab === 'pending' && isOwner && (!type || type === SHORT);
  const wantsExcess = tab === 'pending' && isOwner && (!type || type === EXCESS);
  const tasks = useQuery({
    queryKey: ['approvals', 'pending', list.q, type],
    queryFn: ({ signal }) =>
      fetchAllPages((page, pageSize) => approvalsApi.list({ q: list.q, approvalType: type, status: 'pending', page, pageSize }, signal)),
    placeholderData: keepPreviousData,
    enabled: wantsTasks,
  });
  const orders = useAwaitingApproval(list.q, wantsOrders);
  const shorts = usePendingVariance('short_pending', list.q, wantsShort);
  const excesses = usePendingVariance('excess_pending', list.q, wantsExcess);
  const pendingRows: PendingRow[] = [
    ...(wantsTasks ? (tasks.data ?? []).map((task) => ({ task })) : []),
    ...(wantsOrders ? (orders.data ?? []).map((order) => ({ order })) : []),
    ...(wantsShort ? (shorts.data ?? []).map((receipt) => ({ variance: { kind: 'short' as const, receipt } })) : []),
    ...(wantsExcess ? (excesses.data ?? []).map((receipt) => ({ variance: { kind: 'excess' as const, receipt } })) : []),
  ].sort((a, b) => sentAt(b).localeCompare(sentAt(a)));
  // Duyệt bớt làm danh sách ngắn lại thì lùi về trang cuối còn dữ liệu.
  const pendingPage = Math.min(list.page, Math.max(1, Math.ceil(pendingRows.length / PAGE_SIZE)));

  const [deciding, setDeciding] = useState<{ task: ApprovalListItem; kind: DecideKind } | null>(null);

  const [varianceDialog, setVarianceDialog] = useState<{ kind: 'accept' | 'take' | 'reject'; receipt: ReceiptListItem } | null>(null);
  const varianceCells = pendingVarianceCells(unitLabel, (kind, receipt) => setVarianceDialog({ kind, receipt }));
  const varianceOpened = (kind: 'accept' | 'take' | 'reject') => (varianceDialog?.kind === kind ? varianceDialog.receipt : null);

  const decide = useAction(
    (note: string) => {
      const kind = deciding!.kind;
      if (kind === 'approved') {
        return approvalsApi.decide(deciding!.task.id, { decision: 'approved', note });
      }
      if (kind === 'cancel') {
        return approvalsApi.decide(deciding!.task.id, { decision: 'rejected', note, closeWithoutAdjust: true });
      }
      return approvalsApi.decide(deciding!.task.id, { decision: 'rejected', note, closeWithoutAdjust: false });
    },
    {
      success:
        deciding?.kind === 'approved'
          ? 'Đã duyệt — tồn đã điều chỉnh theo số đếm'
          : deciding?.kind === 'recount'
            ? 'Đã yêu cầu kiểm kê lại — đã thông báo kho'
            : deciding?.kind === 'cancel'
              ? 'Đã hủy phiếu — tồn không đổi'
              : 'Đã từ chối',
      onDone: () => setDeciding(null),
    },
  );

  const columns: Column<ApprovalListItem>[] = [
    {
      key: 'type',
      header: 'Loại',
      cell: (a) => (
        <Chip
          tone={
            a.approvalType === 'over_limit_order' ||
            a.approvalType === 'order_price_override' ||
            a.approvalType === 'credit_terms'
              ? 'amber'
              : 'neutral'
          }
        >
          {approvalTypeLabels[a.approvalType] ?? a.approvalType}
        </Chip>
      ),
    },
    {
      key: 'title',
      header: 'Nội dung',
      cell: (a) => {
        const note = formatApprovalNote(a.note, a.approvalType);
        return (
          <div className="min-w-[240px] max-w-[420px]">
            {a.refLink ? (
              <Link to={a.refLink} className="font-medium text-primary hover:underline">
                {a.title}
              </Link>
            ) : (
              <span className="font-medium">{a.title}</span>
            )}
            {note ? <div className="mt-0.5 text-small text-ink-muted">{note}</div> : null}
          </div>
        );
      },
    },
    { key: 'by', header: 'Người gửi', cell: (a) => a.requesterName ?? '—' },
    { key: 'at', header: 'Gửi lúc', cell: (a) => <span className="whitespace-nowrap">{dateTime(a.createdAt)}</span> },
    ...(tab === 'history'
      ? ([
          { key: 'status', header: 'Kết quả', cell: (a) => <StatusChip meta={approvalStatusMeta} value={a.status} /> },
          { key: 'decider', header: 'Người duyệt', cell: (a) => a.deciderName ?? '—' },
          { key: 'decided', header: 'Duyệt lúc', cell: (a) => <span className="whitespace-nowrap">{dateTime(a.decidedAt)}</span> },
        ] as Column<ApprovalListItem>[])
      : ([
          {
            key: 'actions', header: '', align: 'right',
            cell: (a) => {
              if (a.approvalType === 'stocktake') {
                const canRecount = a.canRequestStocktakeRecount === true;
                return (
                  <div className="flex flex-wrap justify-end gap-1.5">
                    {canRecount && (
                      <Button variant="danger" icon={<X size={14} />} onClick={() => setDeciding({ task: a, kind: 'recount' })}>
                        Yêu cầu kiểm kê lại
                      </Button>
                    )}
                    <Button variant="danger" onClick={() => setDeciding({ task: a, kind: 'cancel' })}>
                      Hủy phiếu
                    </Button>
                    <Button variant="primary" icon={<Check size={14} />} onClick={() => setDeciding({ task: a, kind: 'approved' })}>
                      Duyệt
                    </Button>
                  </div>
                );
              }
              if (a.approvalType === 'raw_receipt' && a.refLink) {
                // Duyệt nhập kho phải xem số thực nhận và chọn cách xử lý dư / thiếu ngay trên phiếu.
                return (
                  <div className="flex justify-end gap-1.5">
                    <Button variant="danger" icon={<X size={14} />} onClick={() => setDeciding({ task: a, kind: 'rejected' })}>Từ chối</Button>
                    <LinkButton to={a.refLink} variant="primary" icon={<Check size={14} />}>Xem và duyệt</LinkButton>
                  </div>
                );
              }
              return (
                <div className="flex justify-end gap-1.5">
                  <Button variant="danger" icon={<X size={14} />} onClick={() => setDeciding({ task: a, kind: 'rejected' })}>Từ chối</Button>
                  <Button variant="primary" icon={<Check size={14} />} onClick={() => setDeciding({ task: a, kind: 'approved' })}>Duyệt</Button>
                </div>
              );
            },
          },
        ] as Column<ApprovalListItem>[])),
  ];

  const pendingColumns: Column<PendingRow>[] = columns.map((c) => ({
    key: c.key,
    header: c.header,
    align: c.align,
    cell: (row) => (row.task ? c.cell(row.task) : row.order ? awaitingApprovalCells[c.key]?.(row.order) : varianceCells[c.key]?.(row.variance)),
  }));

  const dialogTitle =
    deciding?.kind === 'approved'
      ? 'Duyệt kiểm kê'
      : deciding?.kind === 'recount'
        ? 'Yêu cầu kiểm kê lại'
        : deciding?.kind === 'cancel'
          ? 'Hủy phiếu kiểm kê'
          : 'Từ chối yêu cầu';

  const dialogMessage =
    deciding?.task.approvalType === 'stocktake'
      ? deciding.kind === 'approved'
        ? `${deciding.task.title} — Duyệt sẽ chỉnh tồn theo từng dòng/lô đã đếm.`
        : deciding.kind === 'recount'
          ? `${deciding.task.title} — Giữ lịch sử lần đếm, kho đếm lại trên cùng phiếu (tối đa 2 lần). Tồn chưa đổi.`
          : `${deciding.task.title} — Hủy vì phiếu sai phạm vi/không hợp lệ. Không chỉnh tồn; cần kiểm kê thì tạo phiếu mới.`
      : deciding?.task.title;

  const noteLabel =
    deciding?.kind === 'recount'
      ? 'Lý do yêu cầu kiểm kê lại'
      : deciding?.kind === 'cancel'
        ? 'Lý do hủy phiếu'
        : deciding?.kind === 'rejected'
          ? 'Lý do từ chối'
          : 'Ghi chú / lý do điều chỉnh';

  const confirmLabel =
    deciding?.kind === 'approved'
      ? 'Duyệt'
      : deciding?.kind === 'recount'
        ? 'Yêu cầu kiểm kê lại'
        : deciding?.kind === 'cancel'
          ? 'Hủy phiếu'
          : 'Từ chối';

  return (
    <>
      <PageHeader title="Phê duyệt" subtitle="Đơn vượt hạn mức, báo hỏng, giá riêng, chênh lệch kiểm kê, lệnh sản xuất và phiếu nhập giao thiếu, giao dư" />
      <Card flush>
        <Tabs label="Phê duyệt" value={tab} onChange={(next) => list.setFilters({ tab: next === 'pending' ? '' : next, approvalType: '' })} tabs={[
          { key: 'pending', label: 'Chờ duyệt' },
          { key: 'history', label: 'Lịch sử' },
        ]} />
        <FilterBar>
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm nội dung..." />
          <FilterSelect label="Loại" value={type} onChange={(v) => list.setFilter('approvalType', v)}>
            {enumOptions(approvalTypeLabels)}
            {tab === 'pending' && isOwner && <option value={PRODUCTION}>Lệnh sản xuất</option>}
            {tab === 'pending' && isOwner && <option value={SHORT}>Phần giao thiếu</option>}
            {tab === 'pending' && isOwner && <option value={EXCESS}>Phần giao dư</option>}
          </FilterSelect>
        </FilterBar>
        {tab === 'pending' ? (
          <>
            <DataTable
              columns={pendingColumns}
              rows={pendingRows.slice((pendingPage - 1) * PAGE_SIZE, pendingPage * PAGE_SIZE)}
              rowKey={(row) => (row.task ? `task-${row.task.id}` : row.order ? `order-${row.order.id}` : `${row.variance.kind}-${row.variance.receipt.id}`)}
              loading={(wantsTasks && tasks.isLoading) || (wantsOrders && orders.isLoading) || (wantsShort && shorts.isLoading) || (wantsExcess && excesses.isLoading)}
              error={(wantsTasks && tasks.error) || (wantsOrders && orders.error) || (wantsShort && shorts.error) || (wantsExcess && excesses.error) || null}
              onRetry={() => {
                if (wantsTasks) void tasks.refetch();
                if (wantsOrders) void orders.refetch();
                if (wantsShort) void shorts.refetch();
                if (wantsExcess) void excesses.refetch();
              }}
              emptyText="Không còn việc nào chờ duyệt"
            />
            <Pagination page={pendingPage} pageSize={PAGE_SIZE} total={pendingRows.length} onChange={list.setPage} />
          </>
        ) : (
          <>
            <DataTable
              columns={columns}
              rows={history.data?.items.filter((a) => a.status !== 'pending')}
              rowKey={(a) => a.id}
              loading={history.isLoading}
              error={history.error}
              onRetry={history.refetch}
              emptyText="Chưa có lịch sử duyệt"
            />
            {history.data && <Pagination page={history.data.page} pageSize={history.data.pageSize} total={history.data.total} onChange={list.setPage} />}
          </>
        )}
      </Card>
      <ConfirmDialog
        open={!!deciding}
        danger={deciding?.kind !== 'approved'}
        title={dialogTitle}
        message={dialogMessage}
        withNote
        noteRequired={deciding?.kind !== 'approved'}
        noteLabel={noteLabel}
        confirmLabel={confirmLabel}
        loading={decide.isPending}
        onConfirm={(note) => decide.mutate(note)}
        onClose={() => setDeciding(null)}
      />
      <AcceptShortDialog receipt={varianceOpened('accept')} onClose={() => setVarianceDialog(null)} />
      <ReceiptExcessModal receipt={varianceOpened('take')} onClose={() => setVarianceDialog(null)} />
      <RejectExcessDialog receipt={varianceOpened('reject')} onClose={() => setVarianceDialog(null)} />
    </>
  );
}
