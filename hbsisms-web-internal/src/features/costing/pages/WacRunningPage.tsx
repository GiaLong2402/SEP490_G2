import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { date, dateTime, money, num } from '@/shared/lib/format';
import {
  Card,
  Chip,
  DataTable,
  Drawer,
  FilterBar,
  FilterSelect,
  InfoTip,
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

/** Nhãn chứng từ trên sổ (refType kỹ thuật → tiếng Việt). */
const refTypeLabel: Record<string, string> = {
  goods_receipt: 'Phiếu nhập',
  sales_order: 'Đơn bán (xuất kho)',
  material_issue: 'Xuất NVL sản xuất',
  production_leftover: 'Trả dư NVL',
  production_order: 'Lệnh sản xuất',
  raw_lot_discard: 'Bỏ lô NVL',
  piece_fraction_scrap: 'Hủy phần lẻ',
  stocktake: 'Kiểm kê',
  sales_return: 'Trả hàng',
  damage_report: 'Báo hỏng',
  expire_job: 'Hết hạn',
  opening_balance: 'Tồn đầu kỳ',
};

function labelRef(m: CostMovement) {
  if (!m.refType && m.refId == null) return '—';
  const name = m.refType ? (refTypeLabel[m.refType] ?? m.refType) : 'Chứng từ';
  if (m.refCode) return `${name} ${m.refCode}`;
  return m.refId != null ? `${name} #${m.refId}` : name;
}

function unitOf(r: CostRunningBalance) {
  const u = (r.unit ?? '').trim();
  if (u) return u;
  return r.itemType === 'FINISHED' ? 'khay' : '';
}

/** yyyy-MM-dd theo giờ máy (VN) — toISOString() là UTC, lệch 1 ngày trước 7h sáng. */
function localIso(d: Date) {
  const mm = String(d.getMonth() + 1).padStart(2, '0');
  const dd = String(d.getDate()).padStart(2, '0');
  return `${d.getFullYear()}-${mm}-${dd}`;
}

function isoDaysAgo(days: number) {
  const d = new Date();
  d.setDate(d.getDate() - days);
  return localIso(d);
}

function todayIso() {
  return localIso(new Date());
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

  const selectedUnit = selected ? unitOf(selected) : '';

  const columns: Column<CostRunningBalance>[] = [
    {
      key: 'type',
      header: 'Loại',
      hideOnMobile: true,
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
      key: 'avg',
      header: 'Đơn giá vốn BQ',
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
          {m.docDate ? <div className="text-micro text-ink-faint">Ngày CT {m.docDate}</div> : null}
        </div>
      ),
    },
    {
      key: 'dir',
      header: 'Loại',
      cell: (m) => (
        <Chip tone={m.direction === 'IN' ? 'green' : m.direction === 'ADJUST' ? 'blue' : 'amber'}>
          {m.direction === 'IN' ? 'Nhập' : m.direction === 'ADJUST' ? 'Điều chỉnh' : 'Xuất'}
        </Chip>
      ),
    },
    {
      key: 'qty',
      header: 'SL',
      hideOnMobile: true,
      align: 'right',
      cell: (m) => (
        <span className="num">
          {num(m.qty)}
          {selectedUnit ? <span className="ml-1 font-sans text-micro text-ink-faint">{selectedUnit}</span> : null}
        </span>
      ),
    },
    {
      key: 'uc',
      header: 'Giá giao dịch',
      align: 'right',
      cell: (m) => (
        <div className="text-right">
          <div className="num text-ink-muted">{money(m.unitCost)}</div>
          <div className="text-micro text-ink-faint">
            {m.direction === 'IN' ? 'giá nhập' : m.direction === 'OUT' ? 'giá xuất' : 'đơn giá'}
          </div>
        </div>
      ),
    },
    {
      key: 'val',
      header: 'Thành tiền',
      hideOnMobile: true,
      align: 'right',
      cell: (m) => <span className="num text-ink-muted">{money(m.value)}</span>,
    },
    {
      key: 'avg',
      header: 'ĐG vốn sau',
      align: 'right',
      cell: (m) => {
        const raw = m.docDate || m.movedAt;
        const from = raw ? date(raw) : null;
        return (
          <div className="text-right">
            <div className="num font-semibold text-ink">{m.avgAfter == null ? '—' : money(m.avgAfter)}</div>
            <div className="text-micro text-ink-faint">
              {from && from !== '—' ? `hiệu lực từ ${from}` : 'hiệu lực cho xuất sau'}
            </div>
          </div>
        );
      },
    },
    {
      key: 'ref',
      header: 'Chứng từ',
      cell: (m) =>
        m.refLink ? (
          <Link to={m.refLink} className="text-small text-primary hover:underline">
            {labelRef(m)}
          </Link>
        ) : (
          <span className="text-small text-ink-muted">{labelRef(m)}</span>
        ),
    },
  ];

  return (
    <>
      <PageHeader
        title={
          <span className="inline-flex items-center gap-2">
            Giá vốn tồn kho
            <InfoTip label="Giá vốn bình quân">
              Mỗi lần nhập lưu giá đầu vào + ngày chứng từ; hệ thống tính lại ĐG vốn bình quân ngay sau giao dịch.
              ĐG sau GD có hiệu lực từ ngày CT của dòng đó cho các lần xuất tiếp theo. Bấm mặt hàng để xem lịch sử.
            </InfoTip>
          </span>
        }
        subtitle="Lịch sử giá nhập/xuất theo chứng từ · ĐG bình quân cập nhật sau mỗi lần nhập — dùng làm giá vốn xuất."
      />

      <div className="mb-4 max-w-sm">
        <StatCard label="Tổng giá trị tồn (theo bộ lọc)" value={money(inventoryValue)} />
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
          emptyText="Chưa có đơn giá vốn — nhập NVL hoặc nhập thành phẩm sau SX để tạo"
        />
        <Pagination page={page} pageSize={PAGE_SIZE} total={filtered.length} onChange={setPage} />
      </Card>

      <Drawer
        open={selected != null}
        title={selected ? `Sổ đơn giá vốn · ${selected.itemName}` : 'Sổ đơn giá vốn'}
        onClose={() => setSelected(null)}
        width={960}
      >
        {selected && (
          <div className="space-y-4">
            <div className="rounded-lg border border-line bg-rowalt/50 px-4 py-3">
              <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="min-w-0 space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <Chip tone={selected.itemType === 'RAW_MATERIAL' ? 'amber' : 'green'}>
                      {itemTypeLabel[selected.itemType]}
                    </Chip>
                    <span className="font-mono text-small text-ink-faint">{selected.itemCode}</span>
                  </div>
                  <p className="text-small text-ink-muted">
                    Lịch sử giá theo chứng từ: giá nhập từng lần; ĐG vốn sau có hiệu lực từ ngày CT của dòng đó cho xuất tiếp theo.
                  </p>
                </div>
                <div className="text-right">
                  <div className="text-micro uppercase tracking-wide text-ink-muted">Đơn giá vốn hiện hành</div>
                  <div className="text-h1 tabular-nums text-ink">
                    {selected.avgUnitCost == null ? '—' : money(selected.avgUnitCost)}
                  </div>
                </div>
              </div>
              <div className="mt-3 grid grid-cols-2 gap-3 border-t border-line pt-3">
                <div>
                  <div className="text-micro text-ink-muted">SL tồn</div>
                  <div className="tabular-nums font-medium text-ink">
                    {num(selected.qtyOnHand)}
                    {selectedUnit ? ` ${selectedUnit}` : ''}
                  </div>
                </div>
                <div>
                  <div className="text-micro text-ink-muted">GT tồn</div>
                  <div className="tabular-nums font-medium text-ink">{money(selected.inventoryValue)}</div>
                </div>
              </div>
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

            <div>
              <div className="mb-2 flex items-baseline justify-between gap-2 px-0.5">
                <h3 className="text-small font-semibold text-ink">Lịch sử giao dịch</h3>
                <span className="text-micro text-ink-faint">Mới nhất ở trên</span>
              </div>
              <Card flush>
                <DataTable
                  columns={movementColumns}
                  rows={movementRows}
                  rowKey={(m) => m.id}
                  loading={movementsQ.isLoading}
                  error={movementsQ.error}
                  onRetry={movementsQ.refetch}
                  emptyText="Chưa có giao dịch trong khoảng ngày đã chọn"
                />
              </Card>
            </div>
          </div>
        )}
      </Drawer>
    </>
  );
}
