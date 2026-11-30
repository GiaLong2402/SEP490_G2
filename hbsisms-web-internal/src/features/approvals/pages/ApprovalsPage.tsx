import { useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Check, X } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAction } from '@/shared/api/useAction';
import { approvalStatusMeta, approvalTypeLabels } from '@/shared/domain/enums';
import { dateTime } from '@/shared/lib/format';
import { Button, Card, Chip, ConfirmDialog, DataTable, FilterBar, FilterSelect, PageHeader, Pagination, SearchBox, StatusChip, Tabs, enumOptions, useListParams, type Column } from '@/shared/ui';
import { approvalsApi } from '../api';
import { formatApprovalNote } from '../formatNote';
import type { ApprovalListItem } from '../types';

type Tab = 'pending' | 'history';
type DecideKind = 'approved' | 'recount' | 'cancel' | 'rejected';

export default function ApprovalsPage() {
  const [tab, setTab] = useState<Tab>('pending');
  const list = useListParams(['approvalType'] as const);
  const query = { q: list.q, page: list.page, approvalType: list.filters.approvalType, status: tab === 'pending' ? 'pending' : undefined };
  const { data, isLoading, error, refetch } = useQuery({ queryKey: ['approvals', query], queryFn: ({ signal }) => approvalsApi.list(query, signal), placeholderData: keepPreviousData });
  const [deciding, setDeciding] = useState<{ task: ApprovalListItem; kind: DecideKind } | null>(null);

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

  const rows = tab === 'history' ? data?.items.filter((a) => a.status !== 'pending') : data?.items;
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
    { key: 'by', header: 'Người gửi', hideOnMobile: true, cell: (a) => a.requesterName ?? '—' },
    { key: 'at', header: 'Gửi lúc', hideOnMobile: true, cell: (a) => <span className="whitespace-nowrap">{dateTime(a.createdAt)}</span> },
    ...(tab === 'history'
      ? ([
          { key: 'status', header: 'Kết quả', cell: (a) => <StatusChip meta={approvalStatusMeta} value={a.status} /> },
          { key: 'decider', header: 'Người duyệt', hideOnMobile: true, cell: (a) => a.deciderName ?? '—' },
          { key: 'decided', header: 'Duyệt lúc', hideOnMobile: true, cell: (a) => <span className="whitespace-nowrap">{dateTime(a.decidedAt)}</span> },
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
      <PageHeader title="Phê duyệt" subtitle="Đơn vượt hạn mức, báo hỏng, giá riêng và chênh lệch kiểm kê" />
      <Card flush>
        <Tabs label="Phê duyệt" value={tab} onChange={(next) => { setTab(next); list.setPage(1); }} tabs={[{ key: 'pending', label: 'Chờ duyệt' }, { key: 'history', label: 'Lịch sử' }]} />
        <FilterBar>
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm nội dung..." />
          <FilterSelect label="Loại" value={list.filters.approvalType} onChange={(v) => list.setFilter('approvalType', v)}>{enumOptions(approvalTypeLabels)}</FilterSelect>
        </FilterBar>
        <DataTable columns={columns} rows={rows} rowKey={(a) => a.id} loading={isLoading} error={error} onRetry={refetch} emptyText={tab === 'pending' ? 'Không còn việc nào chờ duyệt' : 'Chưa có lịch sử duyệt'} />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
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
    </>
  );
}
