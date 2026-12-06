import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { dateTime, money, num } from '@/shared/lib/format';
import {
  Card,
  Chip,
  DataTable,
  Drawer,
  FilterBar,
  FilterSelect,
  Input,
  PageHeader,
  Pagination,
  SearchBox,
  StatCard,
  type Column,
} from '@/shared/ui';
import { costingApi } from '../api';
import type { CostItemType, CostMovement, CostRunningBalance } from '../types';

const PAGE_SIZE = 20;

const itemTypeLabel: Record<CostItemType, string> = {
  RAW_MATERIAL: 'Nguyên liệu',
  FINISHED: 'Thành phẩm',
};

/** Nhãn chứng từ trên sổ WAC (refType kỹ thuật → tiếng Việt). */
const refTypeLabel: Record<string, string> = {
  goods_receipt: 'Phiếu nhập',
  sales_order: 'Đơn bán (xuất kho)',
  material_issue: 'Xuất NVL sản xuất',
  production_leftover: 'Trả dư NVL',
  production_order: 'Lệnh sản xuất',
};

function labelRef(refType: string | null, refId: number | null) {
  if (!refType && refId == null) return '—';
  const name = refType ? (refTypeLabel[refType] ?? refType) : 'Chứng từ';
  return refId != null ? `${name} #${refId}` : name;
}

function unitOf(r: CostRunningBalance) {
  const u = (r.unit ?? '').trim();
  if (u) return u;
  return r.itemType === 'FINISHED' ? 'khay' : '';
}

function isoDaysAgo(days: number) {
  const d = new Date();
  d.setDate(d.getDate() - days);
  return d.toISOString().slice(0, 10);
}

function todayIso() {
  return new Date().toISOString().slice(0, 10);
}

export default function WacRunningPage() {
  const [itemType, setItemType] = useState<'' | CostItemType>('');
  const [qText, setQText] = useState('');
  const [page, setPage] = useState(1);
  const [selected, setSelected] = useState<CostRunningBalance | null>(null);
  const [fromDate, setFromDate] = useState(() => isoDaysAgo(90));
  const [toDate, setToDate] = useState(() => todayIso());

  const q = useQuery({
    queryKey: ['cost-running-balances', itemType || null],
    queryFn: () => costingApi.runningBalances(itemType || undefined),
  });

  const movementsQ = useQuery({
    queryKey: ['cost-movements', selected?.itemType, selected?.itemId, fromDate, toDate],
    queryFn: () =>
      costingApi.movements({
        itemType: selected!.itemType,
        itemId: selected!.itemId,
        fromDate: fromDate || undefined,
        toDate: toDate || undefined,
      }),
    enabled: selected != null,
  });

  /** Mới nhất trên cùng (API desc; fallback sort nếu bản BE cũ). */
  const movementRows = useMemo(() => {
    const rows = movementsQ.data ?? [];
    return [...rows].sort((a, b) => {
      const ta = new Date(a.movedAt).getTime();
      const tb = new Date(b.movedAt).getTime();
      if (tb !== ta) return tb - ta;
      return b.id - a.id;
    });
  }, [movementsQ.data]);

  const rows = q.data ?? [];

  const filtered = useMemo(() => {
    const needle = qText.trim().toLowerCase();
    if (!needle) return rows;
    return rows.filter(
      (r) =>
        r.itemCode.toLowerCase().includes(needle) ||
        r.itemName.toLowerCase().includes(needle),
    );
  }, [rows, qText]);

  useEffect(() => {
    setPage(1);
  }, [itemType, qText]);

  useEffect(() => {
    const pages = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
    if (page > pages) setPage(pages);
  }, [filtered.length, page]);

  const pageRows = useMemo(() => {
    const start = (page - 1) * PAGE_SIZE;
    return filtered.slice(start, start + PAGE_SIZE);
  }, [filtered, page]);

  const inventoryValue = useMemo(
    () => filtered.reduce((s, r) => s + Number(r.inventoryValue), 0),
    [filtered],
  );

  const columns: Column<CostRunningBalance>[] = [
    {
      key: 'type',
      header: 'Loại',
      cell: (r) => (
        <Chip tone={r.itemType === 'RAW_MATERIAL' ? 'amber' : 'green'}>{itemTypeLabel[r.itemType]}</Chip>
      ),
    },
    {
      key: 'item',
      header: 'Mặt hàng',
      cell: (r) => (
        <button type="button" className="text-left" onClick={() => setSelected(r)}>
          <div className="font-medium text-primary hover:underline">{r.itemName}</div>
          <div className="text-micro text-ink-faint">{r.itemCode}</div>
        </button>
      ),
    },
    {
      key: 'wac',
      header: 'Đơn giá vốn',
      align: 'right',
      cell: (r) => (
        <span className="num text-body font-semibold text-ink">
          {r.avgUnitCost == null ? '—' : money(r.avgUnitCost)}
        </span>
      ),
    },
    {
      key: 'qty',
      header: 'SL tồn',
      align: 'right',
      cell: (r) => {
        const u = unitOf(r);
        return (
          <span className="num text-ink-muted">
            {num(r.qtyOnHand)}
            {u ? <span className="ml-1 font-sans text-micro text-ink-faint">{u}</span> : null}
          </span>
        );
      },
    },
    {
      key: 'gt',
      header: 'GT tồn',
      align: 'right',
      cell: (r) => <span className="num text-ink-muted">{money(r.inventoryValue)}</span>,
    },
    {
      key: 'updated',
      header: 'Cập nhật',
      hideOnMobile: true,
      cell: (r) => <span className="text-small text-ink-faint">{dateTime(r.updatedAt)}</span>,
    },
  ];

  const movementColumns: Column<CostMovement>[] = [
    {
      key: 'when',
      header: 'Thời điểm',
      cell: (m) => (
        <div>
          <div className="text-small font-medium text-ink">{dateTime(m.movedAt)}</div>
          {m.docDate ? <div className="text-micro text-ink-faint">Ngày chứng từ {m.docDate}</div> : null}
        </div>
      ),
    },
    {
      key: 'dir',
      header: 'Nhập / Xuất',
      cell: (m) => (
        <Chip tone={m.direction === 'IN' ? 'green' : m.direction === 'ADJUST' ? 'blue' : 'amber'}>
          {m.direction === 'IN' ? 'Nhập' : m.direction === 'ADJUST' ? 'ĐG lại' : 'Xuất'}
        </Chip>
      ),
    },
    {
      key: 'qty',
      header: 'SL',
      align: 'right',
      cell: (m) => <span className="num">{num(m.qty)}</span>,
    },
    {
      key: 'uc',
      header: 'Đơn giá GD',
      align: 'right',
      cell: (m) => <span className="num text-ink-muted">{money(m.unitCost)}</span>,
    },
    {
      key: 'val',
      header: 'Giá trị',
      align: 'right',
      cell: (m) => <span className="num text-ink-muted">{money(m.value)}</span>,
    },
    {
      key: 'avg',
      header: 'ĐG vốn sau',
      align: 'right',
      cell: (m) => (
        <span className="num font-semibold text-ink">{m.avgAfter == null ? '—' : money(m.avgAfter)}</span>
      ),
    },
    {
      key: 'ref',
      header: 'Chứng từ',
      hideOnMobile: true,
      cell: (m) => <span className="text-small text-ink-muted">{labelRef(m.refType, m.refId)}</span>,
    },
  ];

  return (
    <>
      <PageHeader
        title="Giá vốn tồn kho"
        subtitle="Đơn giá vốn bình quân hiện hành (NVL & thành phẩm) — cập nhật mỗi lần nhập/xuất, không cần mở kỳ. Bấm mặt hàng để xem sổ lịch sử WAC."
      />

      <div className="mb-4 max-w-sm">
        <StatCard label="Tổng GT tồn (theo bộ lọc)" value={money(inventoryValue)} />
      </div>

      <Card flush>
        <FilterBar>
          <SearchBox value={qText} onChange={setQText} placeholder="Tìm mã, tên mặt hàng..." />
          <FilterSelect label="Loại" value={itemType} onChange={(v) => setItemType((v as CostItemType) || '')}>
            <option value="">Tất cả</option>
            <option value="RAW_MATERIAL">Nguyên liệu</option>
            <option value="FINISHED">Thành phẩm</option>
          </FilterSelect>
        </FilterBar>
        <DataTable
          columns={columns}
          rows={pageRows}
          rowKey={(r) => r.id}
          loading={q.isLoading}
          error={q.error}
          onRetry={q.refetch}
          emptyText="Chưa có giá vốn tồn — nhập NVL hoặc nhập thành phẩm sau SX để tạo đơn giá"
        />
        <Pagination page={page} pageSize={PAGE_SIZE} total={filtered.length} onChange={setPage} />
      </Card>

      <Drawer
        open={selected != null}
        title={selected ? `Sổ WAC · ${selected.itemName}` : 'Sổ WAC'}
        onClose={() => setSelected(null)}
        width={920}
      >
        {selected && (
          <div className="space-y-4">
            <div className="space-y-1">
              <div className="flex flex-wrap items-center gap-2">
                <Chip tone={selected.itemType === 'RAW_MATERIAL' ? 'amber' : 'green'}>
                  {itemTypeLabel[selected.itemType]}
                </Chip>
                <span className="num text-small text-ink-faint">{selected.itemCode}</span>
                <span className="text-small text-ink-muted">
                  ĐG vốn hiện hành:{' '}
                  <span className="font-medium text-ink">
                    {selected.avgUnitCost == null ? '—' : money(selected.avgUnitCost)}
                  </span>
                </span>
              </div>
              <p className="text-small text-ink-muted">
                Nhật ký mỗi lần nhập/xuất làm đổi đơn giá vốn. <b className="font-medium text-ink">Nhập</b> =
                phiếu nhập kho; <b className="font-medium text-ink">Xuất</b> = xuất NVL vào SX hoặc xuất TP bán.
                Dòng mới nhất ở trên.
              </p>
            </div>
            <FilterBar>
              <label className="flex flex-col gap-1 text-small text-ink-muted">
                Từ ngày
                <Input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} />
              </label>
              <label className="flex flex-col gap-1 text-small text-ink-muted">
                Đến ngày
                <Input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} />
              </label>
            </FilterBar>
            <Card flush>
              <DataTable
                columns={movementColumns}
                rows={movementRows}
                rowKey={(m) => m.id}
                loading={movementsQ.isLoading}
                error={movementsQ.error}
                onRetry={movementsQ.refetch}
                emptyText="Chưa có giao dịch WAC trong khoảng ngày"
              />
            </Card>
          </div>
        )}
      </Drawer>
    </>
  );
}
