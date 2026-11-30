import { useMemo, useState } from 'react';
import { Plus } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { useLocations } from '@/features/inventory';
import { useFinishedWarehouses } from '@/features/warehouses';
import { useAction } from '@/shared/api/useAction';
import { stocktakeStatusMeta } from '@/shared/domain/enums';
import { dateTime, num } from '@/shared/lib/format';
import { Button, Card, DataTable, Field, FilterBar, FilterSelect, Input, Modal, PageHeader, Pagination, SearchBox, Select, StatusChip, enumOptions, useListParams, type Column } from '@/shared/ui';
import { stocktakesApi } from '../api';
import { useStocktakes } from '../hooks';
import type { StocktakeListItem } from '../types';

/** Kho thành phẩm mặc định: ưu tiên KHO-TP / finished, rồi kho active đầu tiên. */
function pickFinishedWarehouse<T extends { id: number; code: string; kind?: string | null; isActive: boolean }>(list: T[]) {
  const active = list.filter((w) => w.isActive);
  return (
    active.find((w) => w.code.toUpperCase() === 'KHO-TP')
    ?? active.find((w) => (w.kind ?? '').toLowerCase() === 'finished')
    ?? active[0]
    ?? null
  );
}

export default function StocktakesPage() {
  const list = useListParams(['status'] as const);
  const navigate = useNavigate();
  const { data, isLoading, error, refetch } = useStocktakes({ q: list.q, page: list.page, status: list.filters.status });
  const locations = useLocations().data ?? [];
  const { data: finishedWarehouses = [] } = useFinishedWarehouses();
  const finishedWarehouse = useMemo(() => pickFinishedWarehouse(finishedWarehouses), [finishedWarehouses]);

  const [open, setOpen] = useState(false);
  const [zone, setZone] = useState('');
  const [note, setNote] = useState('');

  const zonesForWarehouse = useMemo(() => {
    const whId = finishedWarehouse?.id ?? null;
    const scoped = whId == null ? [] : locations.filter((l) => l.warehouseId === whId);
    const zoneNames = [...new Set(scoped.map((l) => l.zone).filter(Boolean))] as string[];
    return zoneNames.map((z) => {
      const bins = scoped.filter((l) => l.zone === z).map((l) => l.code);
      const label = bins.length === 1 ? `${z} · ${bins[0]}` : z;
      return { value: z, label };
    });
  }, [locations, finishedWarehouse?.id]);

  const create = useAction(
    () => stocktakesApi.create({
      warehouseId: finishedWarehouse?.id ?? null,
      zone: zone || null,
      note: note.trim() || null,
    }),
    { success: (s) => `Đã tạo phiếu ${s.code}`, onDone: (s) => navigate(`/stocktakes/${s.id}`) },
  );

  const columns: Column<StocktakeListItem>[] = [
    { key: 'code', header: 'Mã phiếu', cell: (s) => <Link to={`/stocktakes/${s.id}`} className="num text-primary hover:underline">{s.code}</Link> },
    { key: 'scope', header: 'Phạm vi', cell: (s) => s.scope ?? '—' },
    { key: 'progress', header: 'Tiến độ', align: 'right', cell: (s) => <span className="num">{num(s.countedCount)} / {num(s.lineCount)}</span> },
    { key: 'diff', header: 'Chênh lệch', align: 'right', cell: (s) => <span className={`num ${s.diffTotal !== 0 ? 'font-semibold text-red-fg' : ''}`}>{s.diffTotal > 0 ? '+' : ''}{num(s.diffTotal)}</span> },
    { key: 'creator', header: 'Người tạo', hideOnMobile: true, cell: (s) => s.creatorName ?? '—' },
    { key: 'by', header: 'Người đếm', hideOnMobile: true, cell: (s) => s.counterName ?? '—' },
    { key: 'note', header: 'Ghi chú', hideOnMobile: true, cell: (s) => (s.note?.trim() ? s.note : '—') },
    { key: 'at', header: 'Bắt đầu', hideOnMobile: true, cell: (s) => dateTime(s.startedAt) },
    { key: 'status', header: 'Trạng thái', cell: (s) => <StatusChip meta={stocktakeStatusMeta} value={s.status === 'counting' && s.pendingApproval ? 'pending_approval' : s.status} /> },
  ];

  const openCreate = () => {
    setZone('');
    setNote('');
    setOpen(true);
  };

  return (
    <>
      <PageHeader
        title="Kiểm kê"
        subtitle="Đối chiếu số đếm với tồn kho thành phẩm — chọn khu hoặc toàn kho"
        actions={<Button variant="primary" icon={<Plus size={15} />} onClick={openCreate}>Tạo phiếu kiểm kê</Button>}
      />
      <Card flush>
        <FilterBar>
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm mã phiếu, phạm vi..." />
          <FilterSelect label="Trạng thái" value={list.filters.status} onChange={(v) => list.setFilter('status', v)}>{enumOptions(stocktakeStatusMeta)}</FilterSelect>
        </FilterBar>
        <DataTable columns={columns} rows={data?.items} rowKey={(s) => s.id} loading={isLoading} error={error} onRetry={refetch} emptyText="Chưa có phiếu kiểm kê" />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>
      <Modal
        open={open}
        title="Tạo phiếu kiểm kê"
        onClose={() => setOpen(false)}
        onSubmit={() => create.mutate()}
        footer={
          <>
            <Button onClick={() => setOpen(false)}>Hủy bỏ</Button>
            <Button type="submit" variant="primary" loading={create.isPending} disabled={!finishedWarehouse}>
              Tạo phiếu
            </Button>
          </>
        }
      >
        <div className="space-y-3">
          <Field label="Kho">
            <div className="flex h-10 items-center rounded-md border border-line bg-rowalt px-3 text-body text-ink">
              {finishedWarehouse
                ? `${finishedWarehouse.code} — ${finishedWarehouse.name}`
                : 'Chưa có kho thành phẩm active'}
            </div>
          </Field>
          <Field label="Phạm vi khu">
            <Select value={zone} onChange={(e) => setZone(e.target.value)} disabled={!finishedWarehouse}>
              <option value="">Toàn kho</option>
              {zonesForWarehouse.map((z) => (
                <option key={z.value} value={z.value}>{z.label}</option>
              ))}
            </Select>
          </Field>
          <Field label="Ghi chú"><Input value={note} maxLength={2000} onChange={(e) => setNote(e.target.value)} /></Field>
        </div>
      </Modal>
    </>
  );
}
