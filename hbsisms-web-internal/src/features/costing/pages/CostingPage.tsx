import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { CalendarPlus, ChevronDown, ChevronUp, Lock, RotateCcw, Trash2 } from 'lucide-react';
import { useAuth } from '@/features/auth';
import { ApiError } from '@/shared/api/client';
import { useAction } from '@/shared/api/useAction';
import { dateTime, money, num } from '@/shared/lib/format';
import {
  Button,
  Card,
  Chip,
  DataTable,
  ErrorState,
  Field,
  FilterBar,
  FilterSelect,
  Input,
  Modal,
  PageHeader,
  Pagination,
  SearchBox,
  StatCard,
  StatGrid,
  Textarea,
  type Column,
} from '@/shared/ui';
import { productionOverheadApi } from '@/features/production-overhead/api';
import { costingApi } from '../api';
import type {
  CostItemBalance,
  CostItemType,
  CostPeriod,
  CostPeriodStatus,
  OverheadAllocationLine,
} from '../types';

const statusMeta: Record<CostPeriodStatus, { label: string; tone: 'green' | 'amber' }> = {
  OPEN: { label: 'Đang mở', tone: 'amber' },
  CLOSED: { label: 'Đã khóa', tone: 'green' },
};

const itemTypeLabel: Record<CostItemType, string> = {
  RAW_MATERIAL: 'Nguyên liệu',
  FINISHED: 'Thành phẩm',
};

const BALANCE_PAGE = 8;
const OH_PAGE = 8;

function currentYearMonth() {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

type FlowTone = 'open' | 'in' | 'out' | 'close';

const flowToneClass: Record<FlowTone, { box: string; label: string }> = {
  open: { box: 'border-line bg-neutral-bg', label: 'text-ink-muted' },
  in: { box: 'border-blue-fg/20 bg-blue-bg', label: 'text-blue-fg' },
  out: { box: 'border-amber-fg/20 bg-amber-bg', label: 'text-amber-fg' },
  close: { box: 'border-green-fg/20 bg-green-bg', label: 'text-green-fg' },
};

/** Ô SL + giá trị, màu theo dòng chảy tồn. */
function QtyValueCell({
  label,
  qty,
  value,
  tone,
}: {
  label: string;
  qty: number;
  value: number;
  tone: FlowTone;
}) {
  const t = flowToneClass[tone];
  return (
    <div className={`min-w-0 rounded-md border px-2 py-1.5 ${t.box}`}>
      <div className={`text-micro font-semibold uppercase tracking-wide ${t.label}`}>{label}</div>
      <div className="num mt-0.5 text-small font-semibold text-ink">{num(qty)}</div>
      <div className="num text-micro text-ink-muted">{money(value)}</div>
    </div>
  );
}

export default function CostingPage() {
  const { can } = useAuth();
  const canOpen = can('admin') || can('approve');
  const periodsQ = useQuery({ queryKey: ['cost-periods'], queryFn: costingApi.list });
  const openPeriod = periodsQ.data?.find((p) => p.status === 'OPEN') ?? null;
  const latestYm = periodsQ.data?.[0]?.yearMonth ?? null;

  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [itemType, setItemType] = useState<'' | CostItemType>('');
  const [openModal, setOpenModal] = useState(false);
  const [yearMonth, setYearMonth] = useState(currentYearMonth);
  const [closingId, setClosingId] = useState<number | null>(null);
  const closingPeriod = periodsQ.data?.find((p) => p.id === closingId) ?? null;
  const [confirmZeroOh, setConfirmZeroOh] = useState(false);
  const [reopening, setReopening] = useState<CostPeriod | null>(null);
  const [reopenReason, setReopenReason] = useState('');
  const [discarding, setDiscarding] = useState<CostPeriod | null>(null);
  const [discardReason, setDiscardReason] = useState('');
  const [ohExpanded, setOhExpanded] = useState(true);
  const [balancePage, setBalancePage] = useState(1);
  const [ohPage, setOhPage] = useState(1);
  const [ohSearch, setOhSearch] = useState('');

  const selected = periodsQ.data?.find((p) => p.id === selectedId) ?? null;

  const selectPeriod = (id: number | null) => {
    setSelectedId(id);
    setBalancePage(1);
    setOhPage(1);
    setOhSearch('');
    setItemType('');
    setOhExpanded(true);
  };
  const balancesQ = useQuery({
    queryKey: ['cost-period-balances', selectedId, itemType || null],
    queryFn: () => costingApi.balances(selectedId!, itemType || undefined),
    enabled: selectedId != null,
  });

  const ohQ = useQuery({
    queryKey: ['cost-period-overhead', selectedId],
    queryFn: () => costingApi.overheadAllocations(selectedId!),
    enabled: selectedId != null && selected?.status === 'CLOSED',
  });

  const closeOhBagQ = useQuery({
    queryKey: ['production-overhead', closingPeriod?.yearMonth, 'close-gate'],
    queryFn: async () => {
      try {
        return await productionOverheadApi.get(closingPeriod!.yearMonth);
      } catch (e) {
        if (e instanceof ApiError && e.status === 404) return null;
        throw e;
      }
    },
    enabled: closingId != null && !!closingPeriod?.yearMonth,
    retry: false,
  });
  const closeOhReady =
    !!closeOhBagQ.data?.lines?.length && (closeOhBagQ.data.totalAmount ?? 0) > 0;
  const closeOhMissing = closeOhBagQ.isSuccess && !closeOhReady;

  useEffect(() => {
    if (closingId == null) setConfirmZeroOh(false);
  }, [closingId]);

  const open = useAction((ym: string) => costingApi.openPeriod(ym), {
    success: (p) => `Đã mở kỳ ${p.yearMonth}`,
    onDone: (p) => {
      setOpenModal(false);
      setSelectedId(p.id);
      selectPeriod(p.id);
    },
  });

  const close = useAction(
    ({ id, confirmZeroOverhead }: { id: number; confirmZeroOverhead?: boolean }) =>
      costingApi.closePeriod(id, confirmZeroOverhead ? { confirmZeroOverhead: true } : {}),
    {
      success: (p) => `Đã khóa sổ kỳ ${p.yearMonth}`,
      onDone: () => {
        setClosingId(null);
        setConfirmZeroOh(false);
      },
    },
  );

  const reopen = useAction(
    ({ id, reason }: { id: number; reason: string }) => costingApi.reopenPeriod(id, reason),
    {
      success: (p) => `Đã mở lại kỳ ${p.yearMonth}`,
      onDone: (p) => {
        setReopening(null);
        setReopenReason('');
        selectPeriod(p.id);
      },
    },
  );

  const discard = useAction(
    ({ id, reason }: { id: number; reason: string }) => costingApi.discardOpenPeriod(id, reason),
    {
      success: () => 'Đã hủy kỳ mở nhầm',
      onDone: () => {
        const discardedId = discarding?.id;
        setDiscarding(null);
        setDiscardReason('');
        if (selectedId === discardedId) selectPeriod(null);
      },
    },
  );

  const totals = useMemo(() => {
    const rows = balancesQ.data ?? [];
    return {
      openingValue: rows.reduce((s, r) => s + Number(r.openingValue), 0),
      inboundValue: rows.reduce((s, r) => s + Number(r.inboundValue), 0),
      outboundValue: rows.reduce((s, r) => s + Number(r.outboundValue), 0),
      closingValue: rows.reduce((s, r) => s + Number(r.closingValue), 0),
    };
  }, [balancesQ.data]);

  const balanceRows = balancesQ.data ?? [];
  const balancePageRows = useMemo(() => {
    const start = (balancePage - 1) * BALANCE_PAGE;
    return balanceRows.slice(start, start + BALANCE_PAGE);
  }, [balanceRows, balancePage]);

  const ohFiltered = useMemo(() => {
    const lines = ohQ.data?.lines ?? [];
    const q = ohSearch.trim().toLowerCase();
    if (!q) return lines;
    return lines.filter((l) => l.productionOrderCode.toLowerCase().includes(q));
  }, [ohQ.data?.lines, ohSearch]);

  const ohPageRows = useMemo(() => {
    const start = (ohPage - 1) * OH_PAGE;
    return ohFiltered.slice(start, start + OH_PAGE);
  }, [ohFiltered, ohPage]);

  const canReopenSelected =
    canOpen && selected?.status === 'CLOSED' && !openPeriod && selected.yearMonth === latestYm;
  const canDiscardSelected =
    canOpen && selected?.status === 'OPEN' && selected.yearMonth === latestYm;

  const periodColumns: Column<CostPeriod>[] = [
    {
      key: 'ym',
      header: 'Kỳ',
      cell: (p) => (
        <button type="button" className="font-medium text-primary hover:underline" onClick={() => selectPeriod(p.id)}>
          {p.yearMonth}
        </button>
      ),
    },
    {
      key: 'status',
      header: 'Trạng thái',
      cell: (p) => <Chip tone={statusMeta[p.status].tone}>{statusMeta[p.status].label}</Chip>,
    },
    { key: 'opened', header: 'Mở lúc', hideOnMobile: true, cell: (p) => dateTime(p.openedAt) },
    { key: 'closed', header: 'Khóa lúc', hideOnMobile: true, cell: (p) => dateTime(p.closedAt) },
  ];

  const ohColumns: Column<OverheadAllocationLine>[] = [
    {
      key: 'code',
      header: 'Lệnh SX',
      cell: (r) => (
        <Link
          to={`/production-orders/${r.productionOrderId}`}
          className="font-medium text-primary hover:underline"
          title="Xem giá vốn tạm / chốt trên lệnh"
        >
          {r.productionOrderCode}
        </Link>
      ),
    },
    {
      key: 'kg',
      header: 'Kg NVL',
      align: 'right',
      cell: (r) => (
        <span className="num text-ink-muted">
          {num(r.kgConsumed)}
          <span className="ml-0.5 font-sans text-micro text-ink-faint">kg</span>
        </span>
      ),
    },
    {
      key: 'share',
      header: 'Tỷ trọng',
      align: 'right',
      cell: (r) => <span className="num text-ink-muted">{num(r.sharePercent)}%</span>,
    },
    {
      key: 'oh',
      header: (
        <span title="Túi chi phí SX (25→hết 24 cùng nhãn) × (kg NVL lệnh ÷ tổng kg mọi lệnh)">Chi phí SX chia</span>
      ),
      align: 'right',
      cell: (r) => <span className="num">{money(r.overheadAllocated)}</span>,
    },
    {
      key: 'material',
      header: (
        <span title="kg NVL lệnh × đơn giá NVL bình quân cả tháng">NVL chốt</span>
      ),
      align: 'right',
      cell: (r) => (
        <span className="num">{r.materialCostFinal == null ? '—' : money(r.materialCostFinal)}</span>
      ),
    },
    {
      key: 'trays',
      header: (
        <span title="actualQty quy đổi khay 1 kg">Kg quy đổi</span>
      ),
      align: 'right',
      cell: (r) => <span className="num">{r.actualQty == null ? '—' : num(r.actualQty)}</span>,
    },
    {
      key: 'unit',
      header: (
        <span title="(NVL chốt + Chi phí SX chia) ÷ kg quy đổi. Đ/khay lô = × cân nặng khay.">
          Vốn/kg chốt
        </span>
      ),
      align: 'right',
      cell: (r) => (
        <span className="num font-semibold text-ink">
          {r.unitCostFinal == null ? '—' : money(r.unitCostFinal)}
        </span>
      ),
    },
  ];

  return (
    <>
      <PageHeader
        title="Giá vốn theo kỳ"
        subtitle="ĐG mặt hàng theo tháng lịch (1→cuối tháng). Chi phí SX + lệnh xong cùng khung 25 tháng trước → hết 24 tháng nhãn. Khóa sổ cần đã nhập chi phí SX (hoặc xác nhận 0đ); sau khóa phải mở kỳ mới mới nhập/xuất."
        actions={
          canOpen ? (
            <div className="flex flex-wrap gap-2">
              {openPeriod && (
                <>
                  <Button variant="primary" icon={<Lock size={15} />} onClick={() => setClosingId(openPeriod.id)}>
                    Khóa sổ
                  </Button>
                  {openPeriod.yearMonth === latestYm && (
                    <Button
                      variant="danger"
                      icon={<Trash2 size={15} />}
                      onClick={() => {
                        setDiscardReason('');
                        setDiscarding(openPeriod);
                      }}
                    >
                      Hủy kỳ mở nhầm
                    </Button>
                  )}
                </>
              )}
              <Button
                icon={<CalendarPlus size={15} />}
                disabled={!!openPeriod}
                title={openPeriod ? `Đang mở kỳ ${openPeriod.yearMonth} — khóa sổ trước` : undefined}
                onClick={() => {
                  setYearMonth(currentYearMonth());
                  setOpenModal(true);
                }}
              >
                Mở kỳ
              </Button>
            </div>
          ) : undefined
        }
      />

      {openPeriod && (
        <StatGrid cols={2}>
          <StatCard label="Kỳ đang mở" value={openPeriod.yearMonth} />
          <StatCard label="Mở lúc" value={dateTime(openPeriod.openedAt)} />
        </StatGrid>
      )}

      <Card flush>
        <DataTable
          columns={periodColumns}
          rows={periodsQ.data}
          rowKey={(p) => p.id}
          loading={periodsQ.isLoading}
          error={periodsQ.error}
          onRetry={periodsQ.refetch}
          emptyText="Chưa có kỳ giá vốn — Chủ/Admin bấm Mở kỳ để bắt đầu"
        />
      </Card>

      <Modal
        open={selectedId != null}
        title={selected ? `Kỳ ${selected.yearMonth}` : 'Chi tiết kỳ'}
        onClose={() => selectPeriod(null)}
        width="xl"
      >
        {selected && (
          <div className="space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-2">
                <Chip tone={statusMeta[selected.status].tone}>{statusMeta[selected.status].label}</Chip>
                <span className="text-small text-ink-muted">Mở {dateTime(selected.openedAt)}</span>
                {selected.closedAt && (
                  <span className="text-small text-ink-muted">· Khóa {dateTime(selected.closedAt)}</span>
                )}
                {selected.reopenReason && (
                  <span className="text-small text-ink-muted">· Lý do mở lại: {selected.reopenReason}</span>
                )}
              </div>
              <div className="flex flex-wrap gap-2">
                {canOpen && selected.status === 'OPEN' && (
                  <Button icon={<Lock size={14} />} onClick={() => setClosingId(selected.id)}>
                    Khóa sổ
                  </Button>
                )}
                {canDiscardSelected && (
                  <Button
                    variant="danger"
                    icon={<Trash2 size={14} />}
                    onClick={() => {
                      setDiscardReason('');
                      setDiscarding(selected);
                    }}
                  >
                    Hủy kỳ
                  </Button>
                )}
                {canReopenSelected && (
                  <Button
                    icon={<RotateCcw size={14} />}
                    onClick={() => {
                      setReopenReason('');
                      setReopening(selected);
                    }}
                  >
                    Mở lại kỳ
                  </Button>
                )}
              </div>
            </div>
            <div className="mb-4 grid grid-cols-2 gap-2.5">
              {(
                [
                  ['Giá trị đầu', totals.openingValue],
                  ['Nhập trong kỳ', totals.inboundValue],
                  ['Xuất trong kỳ', totals.outboundValue],
                  [selected.status === 'OPEN' ? 'GT hiện tại' : 'Giá trị cuối', totals.closingValue],
                ] as const
              ).map(([label, value]) => {
                const display = money(value);
                return (
                  <div key={label} className="min-w-0 rounded-md border border-line bg-card p-3 shadow-card">
                    <div className="text-small text-ink-muted">{label}</div>
                    <div className="mt-1 truncate text-body font-semibold tabular-nums text-ink" title={display}>
                      {display}
                    </div>
                  </div>
                );
              })}
            </div>

            <section className="space-y-2">
              <div>
                <h3 className="text-body font-medium text-ink">Sổ đơn giá bình quân trong kỳ</h3>
                <p className="mt-0.5 text-small text-ink-muted">
                  {selected.status === 'OPEN' ? 'ĐG tạm' : 'ĐG chốt'} = (GT đầu + GT nhập) ÷ (SL đầu + SL nhập)
                  {selected.status === 'OPEN' ? ' — cập nhật khi nhập/xuất; khóa sổ mới chốt chính thức.' : '.'}
                </p>
              </div>
              <FilterBar>
                <FilterSelect
                  label="Loại"
                  value={itemType}
                  onChange={(v) => {
                    setItemType((v as CostItemType) || '');
                    setBalancePage(1);
                  }}
                >
                  <option value="">Tất cả</option>
                  <option value="RAW_MATERIAL">Nguyên liệu</option>
                  <option value="FINISHED">Thành phẩm</option>
                </FilterSelect>
              </FilterBar>
              {balancesQ.isLoading && (
                <div className="space-y-2">
                  {Array.from({ length: 3 }).map((_, i) => (
                    <div key={i} className="h-24 animate-pulse rounded-md border border-line bg-rowalt/80" />
                  ))}
                </div>
              )}
              {!!balancesQ.error && <ErrorState error={balancesQ.error} onRetry={balancesQ.refetch} />}
              {!balancesQ.isLoading && !balancesQ.error && balanceRows.length === 0 && (
                <p className="rounded-md border border-dashed border-line px-3 py-8 text-center text-small text-ink-muted">
                  Kỳ này chưa có số dư mặt hàng
                </p>
              )}
              {!balancesQ.isLoading && !balancesQ.error && balancePageRows.length > 0 && (
                <div className="space-y-2">
                  {balancePageRows.map((r) => {
                    const isRaw = r.itemType === 'RAW_MATERIAL';
                    return (
                      <article
                        key={r.id}
                        className={`rounded-md border border-line bg-card p-2.5 shadow-card ${
                          isRaw ? 'border-l-[3px] border-l-blue-fg' : 'border-l-[3px] border-l-green-fg'
                        }`}
                      >
                        <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
                          <div className="min-w-0">
                            <div className="flex flex-wrap items-center gap-2">
                              <Chip tone={isRaw ? 'blue' : 'green'}>{itemTypeLabel[r.itemType]}</Chip>
                              <span className="font-medium text-ink">{r.itemName}</span>
                              <span className="num text-micro text-ink-faint">{r.itemCode}</span>
                            </div>
                          </div>
                          <div className="rounded-md bg-primary-soft px-2.5 py-1 text-right">
                            <div className="text-micro font-semibold uppercase tracking-wide text-primary">
                              {selected.status === 'OPEN' ? 'ĐG tạm kỳ' : 'ĐG chốt kỳ'}
                            </div>
                            <div className="num text-small font-bold text-primary">
                              {r.avgUnitCost == null ? '—' : money(r.avgUnitCost)}
                            </div>
                          </div>
                        </div>
                        <div className="grid grid-cols-2 gap-1.5 sm:grid-cols-4">
                          <QtyValueCell label="Đầu" qty={r.openingQty} value={r.openingValue} tone="open" />
                          <QtyValueCell label="Nhập" qty={r.inboundQty} value={r.inboundValue} tone="in" />
                          <QtyValueCell label="Xuất" qty={r.outboundQty} value={r.outboundValue} tone="out" />
                          <QtyValueCell
                            label={selected.status === 'OPEN' ? 'Hiện tại' : 'Cuối'}
                            qty={r.closingQty}
                            value={r.closingValue}
                            tone="close"
                          />
                        </div>
                      </article>
                    );
                  })}
                  <Pagination
                    page={balancePage}
                    pageSize={BALANCE_PAGE}
                    total={balanceRows.length}
                    onChange={setBalancePage}
                  />
                </div>
              )}
            </section>

            <section className="space-y-2 rounded-md border border-line bg-line/30 p-3">
              {selected.status === 'OPEN' ? (
                <div className="space-y-1">
                  <h3 className="text-body font-medium text-ink">Phân bổ chi phí SX theo lệnh</h3>
                  <p className="text-small text-ink-muted">
                    Sau khi khóa sổ kỳ này, hệ thống chia túi chi phí SX tháng vào từng lệnh đã hoàn thành
                    (theo kg NVL). Hiện chưa có số — khóa sổ để xem bảng phân bổ.
                  </p>
                </div>
              ) : (
                <>
                  <div className="flex flex-wrap items-start justify-between gap-3">
                    <div className="min-w-0 flex-1">
                      <button
                        type="button"
                        className="flex w-full items-start gap-2 text-left"
                        aria-expanded={ohExpanded}
                        onClick={() => setOhExpanded((v) => !v)}
                      >
                        <span className="mt-0.5 text-ink-muted" aria-hidden>
                          {ohExpanded ? <ChevronUp size={16} /> : <ChevronDown size={16} />}
                        </span>
                        <span className="min-w-0">
                          <h3 className="text-body font-medium text-ink">Phân bổ chi phí SX theo lệnh</h3>
                          <p className="mt-0.5 text-small text-ink-muted">
                            Túi chi phí SX cùng nhãn tháng (25 tháng trước → hết 24) chia vào lệnh xong trong cùng khung ngày, theo kg NVL.
                          </p>
                        </span>
                      </button>
                    </div>
                    <StatCard
                      label="Tổng chi phí SX tháng"
                      value={money(ohQ.data?.overheadTotalAllocated ?? 0)}
                    />
                  </div>
                  {ohExpanded && (
                    <>
                      <div className="rounded-md border border-line bg-card px-3 py-2 text-small text-ink">
                        <p className="font-medium text-ink">Công thức</p>
                        <ul className="mt-1 list-disc space-y-0.5 pl-4 text-ink-muted">
                          <li>
                            <span className="text-ink">Chi phí SX chia</span>
                            {' = '}
                            Túi chi phí SX (25→hết 24 cùng nhãn) × (kg NVL lệnh ÷ tổng kg mọi lệnh)
                          </li>
                          <li>
                            <span className="text-ink">NVL chốt</span>
                            {' = '}
                            kg NVL lệnh × đơn giá NVL bình quân cả tháng
                          </li>
                          <li>
                            <span className="text-ink">Vốn/khay chốt</span>
                            {' = '}
                            (NVL chốt + Chi phí SX chia) ÷ số khay
                          </li>
                        </ul>
                      </div>
                      <Card flush>
                        <FilterBar>
                          <SearchBox
                            value={ohSearch}
                            onChange={(v) => {
                              setOhSearch(v);
                              setOhPage(1);
                            }}
                            placeholder="Tìm mã lệnh SX…"
                          />
                        </FilterBar>
                        <DataTable
                          columns={ohColumns}
                          rows={ohPageRows}
                          rowKey={(r) => r.productionOrderId}
                          loading={ohQ.isLoading}
                          error={ohQ.error}
                          onRetry={ohQ.refetch}
                          emptyText="Kỳ này chưa có lệnh SX được chia chi phí sản xuất"
                        />
                        <Pagination
                          page={ohPage}
                          pageSize={OH_PAGE}
                          total={ohFiltered.length}
                          onChange={setOhPage}
                        />
                      </Card>
                    </>
                  )}
                </>
              )}
            </section>
          </div>
        )}
      </Modal>

      <Modal
        open={openModal}
        title="Mở kỳ giá vốn"
        onClose={() => setOpenModal(false)}
        onSubmit={() => open.mutate(yearMonth)}
        footer={
          <>
            <Button onClick={() => setOpenModal(false)}>Hủy</Button>
            <Button type="submit" variant="primary" loading={open.isPending}>
              Mở kỳ
            </Button>
          </>
        }
      >
        <Field
          label="Tháng"
          required
          hint="Tồn đầu ưu tiên từ giá vốn tồn kho hiện hành; không có thì kỳ trước đã khóa hoặc snapshot kho."
        >
          <Input type="month" value={yearMonth} onChange={(e) => setYearMonth(e.target.value)} required />
        </Field>
      </Modal>

      <Modal
        open={reopening != null}
        title={reopening ? `Mở lại kỳ ${reopening.yearMonth}` : 'Mở lại kỳ'}
        onClose={() => {
          setReopening(null);
          setReopenReason('');
        }}
        onSubmit={() => reopening && reopen.mutate({ id: reopening.id, reason: reopenReason.trim() })}
        footer={
          <>
            <Button onClick={() => { setReopening(null); setReopenReason(''); }}>Hủy</Button>
            <Button type="submit" variant="primary" loading={reopen.isPending} disabled={reopenReason.trim().length < 3}>
              Mở lại
            </Button>
          </>
        }
      >
        <Field label="Lý do mở lại" required hint="Bắt buộc theo task 58 — ví dụ: khóa nhầm, còn phiếu tháng này chưa ghi.">
          <Textarea
            value={reopenReason}
            onChange={(e) => setReopenReason(e.target.value)}
            placeholder="VD: Khóa nhầm — còn phiếu nhập NVL ngày 27/11"
            maxLength={500}
            required
          />
        </Field>
      </Modal>

      <Modal
        open={discarding != null}
        title={discarding ? `Hủy kỳ ${discarding.yearMonth}` : 'Hủy kỳ'}
        onClose={() => {
          setDiscarding(null);
          setDiscardReason('');
        }}
        onSubmit={() => discarding && discard.mutate({ id: discarding.id, reason: discardReason.trim() })}
        footer={
          <>
            <Button onClick={() => { setDiscarding(null); setDiscardReason(''); }}>Đóng</Button>
            <Button type="submit" variant="danger" loading={discard.isPending} disabled={discardReason.trim().length < 3}>
              Hủy kỳ
            </Button>
          </>
        }
      >
        <p className="mb-3 text-small text-ink-muted">
          Xóa kỳ đang mở và số dư mirror của kỳ đó (giá vốn tồn kho vẫn giữ). Dùng khi mở nhầm tháng sau trong khi vẫn làm việc tháng trước.
          Phiếu kho không bị xóa.
        </p>
        <Field label="Lý do hủy" required>
          <Textarea
            value={discardReason}
            onChange={(e) => setDiscardReason(e.target.value)}
            placeholder="VD: Mở 2026-12 sớm — vẫn đang demo tháng 11"
            maxLength={500}
            required
          />
        </Field>
      </Modal>

      <Modal
        open={closingId != null}
        title="Khóa sổ cuối kỳ"
        onClose={() => {
          setClosingId(null);
          setConfirmZeroOh(false);
        }}
        onSubmit={() => {
          if (closingId == null) return;
          if (closeOhMissing && !confirmZeroOh) return;
          close.mutate({
            id: closingId,
            confirmZeroOverhead: closeOhMissing ? true : undefined,
          });
        }}
        footer={
          <>
            <Button
              onClick={() => {
                setClosingId(null);
                setConfirmZeroOh(false);
              }}
            >
              Hủy bỏ
            </Button>
            <Button
              type="submit"
              variant="primary"
              loading={close.isPending}
              disabled={
                closeOhBagQ.isLoading || closeOhBagQ.isError || (closeOhMissing && !confirmZeroOh)
              }
            >
              Khóa sổ
            </Button>
          </>
        }
      >
        {closingPeriod && (
          <div className="space-y-3 text-body text-ink-muted">
            <div className="space-y-1.5">
              <p>
                Khóa kỳ <span className="font-medium text-ink">{closingPeriod.yearMonth}</span>? Hệ thống sẽ:
              </p>
              <ul className="list-disc space-y-0.5 pl-5 text-small">
                <li>Chốt đơn giá vốn bình quân (NVL & thành phẩm)</li>
                <li>Chia chi phí SX tháng vào lệnh đã hoàn thành</li>
                <li>Cập nhật giá vốn tồn — không đổi giá bán</li>
              </ul>
              <p className="text-small">
                Sau khóa cần <span className="font-medium text-ink">mở kỳ mới</span> mới nhập/xuất tiếp được.
              </p>
            </div>
            {closeOhBagQ.isLoading && <p className="text-small">Đang kiểm tra chi phí SX tháng…</p>}
            {closeOhBagQ.isError && (
              <p className="text-small text-red-fg">
                Không kiểm tra được chi phí SX — thử lại hoặc tải lại trang.
              </p>
            )}
            {closeOhReady && (
              <p className="text-small text-ink">
                Chi phí SX tháng {closingPeriod.yearMonth}:{' '}
                <b className="tabular-nums">{money(closeOhBagQ.data?.totalAmount ?? 0)}</b>
              </p>
            )}
            {closeOhMissing && (
              <div className="rounded-md border border-amber-fg/30 bg-amber-bg/40 px-3 py-2.5 text-small text-ink">
                <p>
                  Chưa có chi phí SX tháng {closingPeriod.yearMonth}.{' '}
                  <Link
                    to="/production-overhead"
                    className="font-medium text-primary underline-offset-2 hover:underline"
                  >
                    Nhập chi phí sản xuất
                  </Link>{' '}
                  trước, hoặc xác nhận khóa với 0đ.
                </p>
                <label className="mt-2 flex cursor-pointer items-start gap-2">
                  <input
                    type="checkbox"
                    className="mt-1"
                    checked={confirmZeroOh}
                    onChange={(e) => setConfirmZeroOh(e.target.checked)}
                  />
                  <span>Xác nhận khóa với chi phí SX = 0đ</span>
                </label>
              </div>
            )}
          </div>
        )}
      </Modal>
    </>
  );
}
