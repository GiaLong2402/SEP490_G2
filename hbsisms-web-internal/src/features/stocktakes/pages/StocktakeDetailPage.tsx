import { useEffect, useMemo, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useAction } from '@/shared/api/useAction';
import { stocktakeStatusMeta } from '@/shared/domain/enums';
import { dateTime, num } from '@/shared/lib/format';
import { Alert, Button, Card, Chip, ConfirmDialog, DataTable, ErrorState, Input, PageHeader, PageLoading, StatCard, StatGrid, StatusChip, type Column } from '@/shared/ui';
import { stocktakesApi } from '../api';
import { useStocktake } from '../hooks';
import type { StocktakeLineView } from '../types';

export default function StocktakeDetailPage() {
  const id = Number(useParams().id);
  const { data: stocktake, isLoading, error, refetch } = useStocktake(id);
  const [counts, setCounts] = useState<Record<number, string>>({});
  const [cancelling, setCancelling] = useState(false);

  useEffect(() => {
    if (stocktake) setCounts(Object.fromEntries(stocktake.lines.map((l) => [l.id, l.countedQty === null ? '' : String(l.countedQty)])));
  }, [stocktake]);

  const toPayload = () => stocktake!.lines.map((l) => ({ lineId: l.id, countedQty: counts[l.id] === '' || counts[l.id] === undefined ? null : Number(counts[l.id]) }));
  const save = useAction(() => stocktakesApi.saveCounts(id, toPayload()), { success: 'Đã lưu số đếm' });
  const complete = useAction(
    async () => {
      await stocktakesApi.saveCounts(id, toPayload());
      return stocktakesApi.complete(id);
    },
    { success: (r) => (r.needsApproval ? 'Có chênh lệch, đã gửi Chủ cửa hàng duyệt' : 'Đã hoàn tất kiểm kê, không có chênh lệch') },
  );
  const resume = useAction(() => stocktakesApi.resumeRecount(id), { success: 'Đã mở vòng kiểm kê lại — nhập số đếm mới' });
  const cancel = useAction((note: string) => stocktakesApi.cancel(id, note), { success: 'Đã hủy phiếu', onDone: () => setCancelling(false) });

  const historyByRound = useMemo(() => {
    const map = new Map<number, NonNullable<typeof stocktake>['countHistory']>();
    for (const row of stocktake?.countHistory ?? []) {
      const list = map.get(row.roundNo) ?? [];
      list.push(row);
      map.set(row.roundNo, list);
    }
    return [...map.entries()].sort((a, b) => a[0] - b[0]);
  }, [stocktake]);

  if (isLoading) return <PageLoading />;
  if (error || !stocktake) return <ErrorState error={error} onRetry={refetch} />;

  const editable = stocktake.status === 'counting' && !stocktake.pendingApproval;
  const awaitingRecount = stocktake.status === 'awaiting_recount';
  const closed = stocktake.status === 'cancelled' || stocktake.status === 'done';
  const invalid = Object.values(counts).some((v) => v !== '' && (!Number.isInteger(Number(v)) || Number(v) < 0));
  const allCounted = stocktake.lines.every((l) => counts[l.id] !== '' && counts[l.id] !== undefined);
  const liveDiff = (l: StocktakeLineView) => (counts[l.id] === '' || counts[l.id] === undefined ? null : Number(counts[l.id]) - l.systemQty);
  const totalDiff = stocktake.lines.reduce((sum, l) => sum + (liveDiff(l) ?? 0), 0);
  const counted = stocktake.lines.filter((l) => liveDiff(l) !== null).length;
  const lineById = Object.fromEntries(stocktake.lines.map((l) => [l.id, l]));
  const cancelReason = stocktake.decisionNote?.trim() || null;
  /** Ghi chú phiếu — bỏ stamp hủy trùng với decisionNote. */
  const displayNote = (() => {
    const raw = stocktake.note?.trim();
    if (!raw) return null;
    if (stocktake.status !== 'cancelled' || !cancelReason) return raw;
    const stripped = raw
      .split(' · ')
      .map((p) => p.trim())
      .filter((p) => p && p !== `Hủy phiếu: ${cancelReason}` && p !== `Chủ hủy phiếu: ${cancelReason}`)
      .join(' · ');
    return stripped || null;
  })();

  const columns: Column<StocktakeLineView>[] = [
    { key: 'loc', header: 'Vị trí', cell: (l) => <span className="num">{l.locationCode}</span> },
    { key: 'product', header: 'Sản phẩm', cell: (l) => <div><div className="font-medium">{l.productName}</div><div className="num text-ink-faint">{l.sku}</div></div> },
    { key: 'lot', header: 'Lô', cell: (l) => <span className="num">{l.lotCode ?? '—'}</span> },
    { key: 'system', header: 'Hệ thống', align: 'right', cell: (l) => <span className="num">{num(l.systemQty)}</span> },
    {
      key: 'counted', header: 'Thực đếm', align: 'right', width: '120px',
      cell: (l) => {
        if (editable) {
          return <Input aria-label={`Số đếm ${l.sku} lô ${l.lotCode}`} type="number" min={0} className="!h-7 text-right" value={counts[l.id] ?? ''} onChange={(e) => setCounts({ ...counts, [l.id]: e.target.value })} />;
        }
        if (l.countedQty == null) return <span className="text-ink-faint">—</span>;
        return <span className="num">{num(l.countedQty)}</span>;
      },
    },
    {
      key: 'diff', header: 'Chênh lệch', align: 'right',
      cell: (l) => {
        const diff = liveDiff(l);
        if (diff === null) {
          // Phiếu đóng: không còn «Chưa đếm» như còn việc phải làm.
          return <span className="text-ink-faint">—</span>;
        }
        if (diff === 0) return <Chip tone="green">Khớp</Chip>;
        return <Chip tone="red">{diff > 0 ? '+' : ''}{num(diff)}</Chip>;
      },
    },
  ];

  return (
    <>
      <PageHeader
        breadcrumb={<><Link to="/stocktakes" className="hover:underline">Kiểm kê</Link> / {stocktake.code}</>}
        title={<span className="flex items-center gap-2"><span className="font-mono">{stocktake.code}</span><StatusChip meta={stocktakeStatusMeta} value={stocktake.status} /></span>}
        subtitle={
          stocktake.status === 'cancelled'
            ? `${stocktake.scope ?? '—'}${stocktake.recountCount ? ` · Đã yêu cầu đếm lại ${stocktake.recountCount}/2` : ''}`
            : `${stocktake.scope} · Tạo bởi ${stocktake.creatorName ?? '—'} · Đếm bởi ${stocktake.counterName ?? '—'} · Bắt đầu ${dateTime(stocktake.startedAt)}${stocktake.closedAt ? ` · Kết thúc ${dateTime(stocktake.closedAt)}` : ''}${stocktake.recountCount ? ` · Đã yêu cầu đếm lại ${stocktake.recountCount}/2` : ''}`
        }
        actions={
          <>
            {awaitingRecount && (
              <Button variant="primary" loading={resume.isPending} onClick={() => resume.mutate()}>Bắt đầu kiểm kê lại</Button>
            )}
            {(editable || awaitingRecount) && (
              <Button variant="danger" onClick={() => setCancelling(true)}>Hủy phiếu</Button>
            )}
            {editable && (
              <>
                <Button loading={save.isPending} disabled={invalid} onClick={() => save.mutate()}>Lưu tạm</Button>
                <Button variant="primary" loading={complete.isPending} disabled={invalid || !allCounted} onClick={() => complete.mutate()}>Hoàn tất đếm</Button>
              </>
            )}
          </>
        }
      />

      {stocktake.status !== 'cancelled' && (
        <>
          <StatGrid cols={3}>
            <StatCard label="Đã đếm" value={`${num(counted)} / ${num(stocktake.lines.length)}`} />
            <StatCard label="Dòng chênh lệch" value={num(stocktake.lines.filter((l) => (liveDiff(l) ?? 0) !== 0).length)} />
            <StatCard label="Tổng chênh lệch (khay)" value={`${totalDiff > 0 ? '+' : ''}${num(totalDiff)}`} tone={totalDiff !== 0 ? 'danger' : undefined} />
          </StatGrid>
          {displayNote && (
            <div className="mb-4"><Alert tone="info">Ghi chú: {displayNote}</Alert></div>
          )}
          {stocktake.decisionNote?.trim() && (stocktake.status === 'done' || stocktake.status === 'awaiting_recount') && (
            <div className="mb-4">
              <Alert tone="warning">
                {stocktake.status === 'done' ? 'Lý do duyệt' : 'Lý do yêu cầu đếm lại'}
                {stocktake.deciderName ? ` (${stocktake.deciderName})` : ''}: {stocktake.decisionNote}
                {stocktake.decidedAt ? ` · ${dateTime(stocktake.decidedAt)}` : ''}
              </Alert>
            </div>
          )}
          {stocktake.pendingApproval && <div className="mb-4"><Alert tone="warning">Phiếu đang chờ Chủ cửa hàng duyệt. Tồn kho chỉ được điều chỉnh sau khi duyệt.</Alert></div>}
          {awaitingRecount && (
            <div className="mb-4">
              <Alert tone="warning">
                Chủ yêu cầu kiểm kê lại — bấm «Bắt đầu kiểm kê lại» để mở vòng đếm mới. Số đếm các vòng trước giữ ở lịch sử bên dưới. Tồn chưa đổi.
              </Alert>
            </div>
          )}
        </>
      )}

      {invalid && !closed && <div className="mb-4"><Alert tone="danger">Số đếm phải là số nguyên không âm.</Alert></div>}
      <Card flush><DataTable columns={columns} rows={stocktake.lines} rowKey={(l) => l.id} emptyText="Phiếu không có dòng nào" /></Card>

      {stocktake.status === 'cancelled' && (
        <p className="mt-3 border-l-2 border-ink-faint pl-3 text-sm leading-relaxed text-ink-muted">
          Phiếu đã hủy — tồn kho không đổi.
          {cancelReason ? (
            <>
              {' '}Lý do{stocktake.deciderName ? ` (${stocktake.deciderName})` : ''}: {cancelReason}
              {stocktake.decidedAt ? ` · ${dateTime(stocktake.decidedAt)}` : ''}.
            </>
          ) : null}
          {' '}Cần kiểm kê đúng phạm vi thì tạo phiếu mới.
          {displayNote ? <> Ghi chú: {displayNote}</> : null}
        </p>
      )}

      {historyByRound.length > 0 && (
        <div className="mt-6 space-y-3">
          <h2 className="text-sm font-semibold text-ink">Lịch sử lần đếm</h2>
          {historyByRound.map(([roundNo, rows]) => (
            <Card key={roundNo} className="p-4">
              <div className="mb-2 text-sm font-medium">Vòng {roundNo} · {dateTime(rows[0]?.recordedAt)} · {rows[0]?.recordedByName ?? '—'}</div>
              <div className="overflow-x-auto">
                <table className="w-full text-sm">
                  <thead>
                    <tr className="text-left text-ink-faint">
                      <th className="py-1 pr-3 font-medium">Vị trí</th>
                      <th className="py-1 pr-3 font-medium">SP / Lô</th>
                      <th className="py-1 pr-3 font-medium text-right">Hệ thống</th>
                      <th className="py-1 pr-3 font-medium text-right">Đếm</th>
                      <th className="py-1 font-medium text-right">Chênh</th>
                    </tr>
                  </thead>
                  <tbody>
                    {rows.map((h) => {
                      const line = lineById[h.lineId];
                      return (
                        <tr key={h.id} className="border-t border-line/60">
                          <td className="py-1.5 pr-3 num">{line?.locationCode ?? '—'}</td>
                          <td className="py-1.5 pr-3">
                            <div className="font-medium">{line?.productName ?? '—'}</div>
                            <div className="num text-ink-faint">{line?.lotCode ?? '—'}</div>
                          </td>
                          <td className="py-1.5 pr-3 text-right num">{num(h.systemQty)}</td>
                          <td className="py-1.5 pr-3 text-right num">{num(h.countedQty)}</td>
                          <td className="py-1.5 text-right">
                            {h.diff === 0 ? <Chip tone="green">Khớp</Chip> : <Chip tone="red">{h.diff > 0 ? '+' : ''}{num(h.diff)}</Chip>}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            </Card>
          ))}
        </div>
      )}

      <ConfirmDialog
        open={cancelling}
        danger
        title={`Hủy phiếu ${stocktake.code}?`}
        message="Hủy khi phiếu sai phạm vi / trùng / không hợp lệ. Không chỉnh tồn. Cần kiểm kê đúng thì tạo phiếu mới."
        withNote
        noteRequired
        noteLabel="Lý do hủy"
        confirmLabel="Hủy phiếu"
        loading={cancel.isPending}
        onConfirm={(note) => cancel.mutate(note)}
        onClose={() => setCancelling(false)}
      />
    </>
  );
}
