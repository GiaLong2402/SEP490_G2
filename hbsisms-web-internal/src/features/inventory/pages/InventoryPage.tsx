import { useState, type ReactNode } from 'react';
import { AlertTriangle, ArrowRightLeft, Factory, PackagePlus, PackageX, SlidersHorizontal, TimerReset } from 'lucide-react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useAuth } from '@/features/auth';
import { useAction } from '@/shared/api/useAction';
import { ledgerEntryMeta } from '@/shared/domain/enums';
import { date, dateTime, money, num } from '@/shared/lib/format';
import {
  Button,
  Card,
  Chip,
  DataTable,
  Field,
  FilterBar,
  FilterSelect,
  IconButton,
  Input,
  LinkButton,
  Modal,
  PageHeader,
  Pagination,
  SearchBox,
  Select,
  StatCard,
  StatGrid,
  StatusChip,
  Tabs,
  Textarea,
  enumOptions,
  useListParams,
  type Column,
} from '@/shared/ui';
import { inventoryApi } from '../api';
import { useExpiredLots, useInventorySummary, useLedger, useLocations, useLots, useNearExpiry, useVariantStock } from '../hooks';
import type { LedgerRow, LotStockRow, VariantStockRow } from '../types';

type Tab = 'variants' | 'lots' | 'expiry' | 'expired' | 'ledger';

function damageHref(l: LotStockRow) {
  const q = new URLSearchParams({
    new: '1',
    variantId: String(l.variantId),
    lotId: String(l.lotId),
    locationId: String(l.locationId),
    stockId: String(l.stockId),
    reason: 'expired',
  });
  return `/damage?${q}`;
}

function ExpiryChip({ daysLeft }: { daysLeft: number | null }) {
  if (daysLeft === null) return <Chip>Không có HSD</Chip>;
  if (daysLeft < 0) return <Chip tone="red">Quá hạn {-daysLeft} ngày</Chip>;
  if (daysLeft === 0) return <Chip tone="red">Hết hạn hôm nay</Chip>;
  if (daysLeft <= 5) return <Chip tone="amber">Còn {daysLeft} ngày</Chip>;
  return <Chip tone="green">Còn {daysLeft} ngày</Chip>;
}

function isAdjustQtyValid(qtyDelta: string, available: number) {
  if (!Number.isInteger(Number(qtyDelta)) || Number(qtyDelta) === 0) return false;
  const delta = Number(qtyDelta);
  if (delta < 0 && Math.abs(delta) > available) return false;
  return true;
}

function TabLabel({ children, count, tone }: { children: ReactNode; count?: number; tone?: 'amber' | 'red' | 'blue' }) {
  return (
    <span className="inline-flex items-center gap-1.5">
      {children}
      {count != null && count > 0 ? <Chip tone={tone ?? 'neutral'}>{count}</Chip> : null}
    </span>
  );
}

function StatShell({ active, children }: { active?: boolean; children: ReactNode }) {
  return (
    <div className={active ? 'rounded-md ring-2 ring-primary/35 ring-offset-2 ring-offset-canvas' : undefined}>
      {children}
    </div>
  );
}

function unitCostCell(l: LotStockRow) {
  return (
    <span className="num" title={l.unitCostFinal != null ? `Tạm ${money(l.unitCost)}` : 'Giá vốn tạm lúc nhập'}>
      {l.unitCostFinal != null ? money(l.unitCostFinal) : l.unitCost != null ? money(l.unitCost) : '—'}
      {l.unitCostFinal != null ? <span className="ml-1 font-sans text-micro text-ink-faint">chốt</span> : null}
    </span>
  );
}

function firstFefoStockId(lots: LotStockRow[]) {
  return lots.find((x) => x.available > 0 && (x.daysLeft == null || x.daysLeft >= 0))?.stockId;
}

export default function InventoryPage() {
  const navigate = useNavigate();
  const { can } = useAuth();
  const adjustNeedsApproval = !can('approve');
  const [params, setParams] = useSearchParams();
  const tab = (params.get('tab') as Tab) ?? 'variants';
  const lowOnly = params.get('lowOnly') === '1' || params.get('lowOnly') === 'true';
  const list = useListParams(['locationId', 'entryType', 'from', 'to'] as const);
  const summary = useInventorySummary().data;
  const locations = useLocations().data ?? [];
  const query = { q: list.q, page: list.page, locationId: list.filters.locationId };
  const variants = useVariantStock({ ...query, lowOnly: lowOnly || undefined }, tab === 'variants');
  const lots = useLots(query, tab === 'lots');
  const expiry = useNearExpiry({ q: list.q, page: list.page }, tab === 'expiry');
  const expired = useExpiredLots({ q: list.q, page: list.page }, tab === 'expired');
  const ledger = useLedger(
    { q: list.q, page: list.page, entryType: list.filters.entryType, from: list.filters.from, to: list.filters.to },
    tab === 'ledger',
  );

  const runExpireJob = useAction(() => inventoryApi.runExpireJob(), {
    success: (r) =>
      r.expired > 0
        ? `Đã chuyển ${r.expired} dòng tồn quá HSD sang hết hạn`
        : 'Không có lô nào cần chuyển hết hạn',
  });

  const [moving, setMoving] = useState<LotStockRow | null>(null);
  const [moveForm, setMoveForm] = useState({ toLocationId: '', qty: '' });
  const [moveTouched, setMoveTouched] = useState(false);
  const moveValid =
    moving &&
    Number(moveForm.toLocationId) > 0 &&
    Number.isInteger(Number(moveForm.qty)) &&
    Number(moveForm.qty) > 0 &&
    Number(moveForm.qty) <= moving.available;
  const move = useAction(
    () => inventoryApi.move({ stockId: moving!.stockId, toLocationId: Number(moveForm.toLocationId), qty: Number(moveForm.qty) }),
    { success: 'Đã chuyển vị trí', onDone: () => setMoving(null) },
  );

  const [adjusting, setAdjusting] = useState<LotStockRow | null>(null);
  const [adjustForm, setAdjustForm] = useState({ qtyDelta: '', note: '' });
  const [adjustTouched, setAdjustTouched] = useState(false);
  const adjustValid = adjusting && isAdjustQtyValid(adjustForm.qtyDelta, adjusting.available) && adjustForm.note.trim().length > 0;
  const adjust = useAction(
    () => inventoryApi.adjust({ stockId: adjusting!.stockId, qtyDelta: Number(adjustForm.qtyDelta), note: adjustForm.note.trim() }),
    {
      success: (r) => (r?.pendingApproval ? 'Đã gửi yêu cầu điều chỉnh, chờ Chủ cửa hàng duyệt' : 'Đã điều chỉnh tồn'),
      onDone: () => setAdjusting(null),
    },
  );

  const openMove = (row: LotStockRow) => {
    setMoveForm({ toLocationId: '', qty: String(row.available) });
    setMoveTouched(false);
    setMoving(row);
  };

  const openAdjust = (row: LotStockRow) => {
    setAdjustForm({ qtyDelta: '', note: '' });
    setAdjustTouched(false);
    setAdjusting(row);
  };

  const setTab = (next: Tab) => {
    const nextParams: Record<string, string> = { tab: next };
    if (next === 'variants' && lowOnly) nextParams.lowOnly = '1';
    setParams(nextParams);
  };

  const clearLowOnly = () => {
    const next = new URLSearchParams(params);
    next.delete('lowOnly');
    next.delete('page');
    setParams(next);
  };

  /** Tab thường: điều chỉnh / chuyển vị trí; báo hỏng icon khi còn qty hết hạn. Tab Hết hạn dùng nút riêng — không gọi với showAdjust. */
  const lotActions = (
    l: LotStockRow,
    opts?: { showDamage?: boolean; showAdjust?: boolean; showMove?: boolean },
  ) => {
    const showDamage = opts?.showDamage ?? l.expired > 0;
    const showAdjust = opts?.showAdjust ?? true;
    const showMove = opts?.showMove ?? l.available > 0;
    return (
      <span className="inline-flex items-center gap-0.5">
        {showDamage && (
          <IconButton
            label={`Báo hỏng lô ${l.lotCode}`}
            className="text-red-fg hover:bg-red-bg hover:text-red-fg"
            onClick={() => navigate(damageHref(l))}
          >
            <PackageX size={14} />
          </IconButton>
        )}
        {showAdjust && (
          <IconButton label={`Điều chỉnh tồn lô ${l.lotCode}`} onClick={() => openAdjust(l)}>
            <SlidersHorizontal size={14} />
          </IconButton>
        )}
        {showMove && (
          <IconButton label={`Chuyển vị trí lô ${l.lotCode}`} onClick={() => openMove(l)}>
            <ArrowRightLeft size={14} />
          </IconButton>
        )}
      </span>
    );
  };

  const lotColumns: Column<LotStockRow>[] = [
    { key: 'lot', header: 'Mã lô', cell: (l) => <span className="num font-medium">{l.lotCode}</span> },
    {
      key: 'product',
      header: 'Sản phẩm',
      cell: (l) => (
        <div>
          <div className="font-medium text-ink">{l.productName}</div>
          <div className="num text-ink-faint">{l.sku}</div>
        </div>
      ),
    },
    { key: 'loc', header: 'Vị trí', cell: (l) => <Chip>{l.locationCode}</Chip> },
    { key: 'exp', header: 'HSD', cell: (l) => <span className="whitespace-nowrap">{date(l.expDate)}</span> },
    { key: 'left', header: 'Thời hạn', cell: (l) => <ExpiryChip daysLeft={l.daysLeft} /> },
    {
      key: 'avail',
      header: 'Khả dụng',
      align: 'right',
      cell: (l) => <span className={`num font-medium ${l.available <= 0 ? 'text-ink-faint' : ''}`}>{num(l.available)}</span>,
    },
    { key: 'cost', header: 'Vốn / khay', align: 'right', cell: unitCostCell },
    {
      key: 'held',
      header: 'Đang giữ',
      align: 'right',
      cell: (l) =>
        l.held > 0 && l.daysLeft != null && l.daysLeft < 0 ? (
          <span
            className="num inline-flex items-center justify-end gap-1 font-semibold text-amber-fg"
            title="Lô đã quá hạn nhưng vẫn đang giữ cho đơn — cần đổi lô hoặc hủy giữ"
          >
            <AlertTriangle size={13} aria-hidden />
            {num(l.held)}
          </span>
        ) : (
          <span className="num">{num(l.held)}</span>
        ),
    },
    {
      key: 'expQty',
      header: 'Hết hạn',
      align: 'right',
      cell: (l) => <span className={`num ${l.expired > 0 ? 'font-medium text-red-fg' : ''}`}>{num(l.expired)}</span>,
    },
    { key: 'actions', header: '', align: 'right', cell: (l) => lotActions(l) },
  ];

  const nearExpiryRows = (expiry.data?.items ?? []).filter((l) => l.available > 0);
  const firstNearExpiryId = nearExpiryRows[0]?.stockId;
  const nearExpiryColumns: Column<LotStockRow>[] = [
    {
      key: 'lot',
      header: 'Mã lô',
      cell: (l) => (
        <span className="inline-flex flex-wrap items-center gap-1.5">
          <span className="num font-medium">{l.lotCode}</span>
          <Chip tone="blue">{l.stockId === firstNearExpiryId ? 'Xuất trước (FEFO)' : 'Ưu tiên xuất'}</Chip>
        </span>
      ),
    },
    ...lotColumns.filter((c) => c.key !== 'lot'),
  ];

  const expiredColumns: Column<LotStockRow>[] = [
    { key: 'lot', header: 'Mã lô', cell: (l) => <span className="num font-medium">{l.lotCode}</span> },
    {
      key: 'product',
      header: 'Sản phẩm',
      cell: (l) => (
        <div>
          <div className="font-medium">{l.productName}</div>
          <div className="num text-ink-faint">{l.sku}</div>
        </div>
      ),
    },
    { key: 'loc', header: 'Vị trí', cell: (l) => <Chip>{l.locationCode}</Chip> },
    { key: 'exp', header: 'HSD', cell: (l) => <span className="whitespace-nowrap">{date(l.expDate)}</span> },
    { key: 'left', header: 'Thời hạn', cell: (l) => <ExpiryChip daysLeft={l.daysLeft} /> },
    {
      key: 'expQty',
      header: 'SL hết hạn',
      align: 'right',
      cell: (l) => <span className="num font-semibold text-red-fg">{num(l.expired)}</span>,
    },
    {
      key: 'actions',
      header: 'Xử lý',
      align: 'right',
      cell: (l) => (
        <LinkButton to={damageHref(l)} variant="primary" className="!h-8 !px-2.5 !text-small" icon={<PackageX size={14} />}>
          Báo hỏng
        </LinkButton>
      ),
    },
  ];

  const variantColumns: Column<VariantStockRow>[] = [
    { key: 'sku', header: 'SKU', cell: (v) => <span className="num text-ink-muted">{v.sku}</span> },
    {
      key: 'product',
      header: 'Sản phẩm',
      cell: (v) => (
        <div>
          <div className="font-medium text-ink">{v.productName}</div>
          <div className="text-small text-ink-faint">{v.packLabel}</div>
        </div>
      ),
    },
    {
      key: 'avail',
      header: 'Khả dụng',
      align: 'right',
      cell: (v) => (
        <div>
          <span className={`num text-h2 font-semibold leading-none ${v.isLow ? 'text-red-fg' : 'text-ink'}`}>{num(v.available)}</span>
          {v.sellable < v.available && (
            <div className="text-micro text-ink-faint">Bán được {num(v.sellable)}</div>
          )}
        </div>
      ),
    },
    { key: 'held', header: 'Đang giữ', align: 'right', cell: (v) => <span className="num">{num(v.held)}</span> },
    {
      key: 'status',
      header: 'Tình trạng',
      cell: (v) =>
        v.isLow ? (
          <div className="space-y-0.5">
            <Chip tone="red">Tồn thấp</Chip>
            {summary && <div className="text-micro text-ink-faint">Ngưỡng &lt; {summary.lowStockThreshold} khay</div>}
          </div>
        ) : (
          <Chip tone="green">Đủ hàng</Chip>
        ),
    },
    {
      key: 'actions',
      header: '',
      align: 'right',
      cell: (v) =>
        v.isLow ? (
          <LinkButton
            to={`/production-orders/new?productId=${v.productId}`}
            variant="primary"
            className="!h-8 !px-2.5 !text-small"
            icon={<Factory size={14} />}
          >
            Tạo lệnh SX
          </LinkButton>
        ) : (
          <span className="text-micro text-ink-faint">Mở hàng để xem lô</span>
        ),
    },
  ];

  const ledgerColumns: Column<LedgerRow>[] = [
    { key: 'at', header: 'Thời gian', cell: (e) => <span className="whitespace-nowrap text-small">{dateTime(e.createdAt)}</span> },
    { key: 'type', header: 'Loại', cell: (e) => <StatusChip meta={ledgerEntryMeta} value={e.entryType} /> },
    {
      key: 'product',
      header: 'Sản phẩm',
      cell: (e) => (
        <div>
          <div className="font-medium">{e.productName}</div>
          <div className="num text-ink-faint">{e.sku}</div>
        </div>
      ),
    },
    { key: 'lot', header: 'Lô', cell: (e) => <span className="num">{e.lotCode ?? '—'}</span> },
    {
      key: 'loc',
      header: 'Vị trí',
      cell: (e) => (
        <span className="num whitespace-nowrap">
          {e.locationCode ?? '—'}
          {e.toLocationCode ? ` → ${e.toLocationCode}` : ''}
        </span>
      ),
    },
    {
      key: 'qty',
      header: 'Biến động',
      align: 'right',
      cell: (e) => (
        <span className={`num font-medium ${e.qtyDelta > 0 ? 'text-green-fg' : e.qtyDelta < 0 ? 'text-red-fg' : ''}`}>
          {e.qtyDelta > 0 ? '+' : ''}
          {num(e.qtyDelta)}
        </span>
      ),
    },
    { key: 'bal', header: 'Số dư', align: 'right', cell: (e) => <span className="num">{num(e.balanceAfter)}</span> },
    { key: 'note', header: 'Ghi chú', cell: (e) => <span className="text-ink-muted">{e.note ?? '—'}</span> },
    { key: 'by', header: 'Người ghi', cell: (e) => e.creatorName ?? '—' },
  ];

  const active = { variants, lots, expiry, expired, ledger }[tab];
  const expiredCount = summary?.expiredLots ?? expired.data?.total ?? 0;
  const showExpireJob = tab === 'expiry' || tab === 'expired' || (summary?.expiredLots ?? 0) > 0 || (summary?.nearExpiryLots ?? 0) > 0;

  const contextBanner =
    tab === 'variants' && lowOnly ? (
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-red-bg bg-red-bg/70 px-4 py-2.5 text-small text-red-fg">
        <span>
          Đang lọc <strong>quy cách tồn thấp</strong>
          {summary ? ` (dưới ${summary.lowStockThreshold} khay)` : ''}. Nên tạo lệnh sản xuất để bổ sung.
        </span>
        <Button className="!h-8 !px-2.5 !text-small" onClick={clearLowOnly}>
          Xóa lọc
        </Button>
      </div>
    ) : tab === 'expiry' ? (
      <div className="border-b border-amber-bg bg-amber-bg/80 px-4 py-2.5 text-small text-amber-fg">
        Lô còn bán được nhưng sắp chạm hạn — ưu tiên xuất trước (hạn sớm trước). Dòng đầu danh sách nên xuất trước.
        Lô còn dưới {summary?.onlineMinShelfLifeDays ?? 15} ngày hạn dùng không còn bán (web, quầy và Sales) và không tính
        vào tồn để xét tồn thấp. Số ngày này chỉnh được ở Quản trị → Cấu hình.
      </div>
    ) : tab === 'expired' ? (
      <div className="border-b border-red-bg bg-red-bg/70 px-4 py-2.5 text-small text-red-fg">
        Lô đã hết hạn còn số lượng chưa hủy. Lập <strong>phiếu báo hỏng</strong> để đưa ra khỏi khả dụng bán.
      </div>
    ) : tab === 'lots' ? (
      <div className="border-b border-line bg-rowalt/60 px-4 py-2.5 text-small text-ink-muted">
        Xem từng lô theo vị trí. Dùng nút điều chỉnh / chuyển vị trí khi kiểm tra kho thực tế.
      </div>
    ) : tab === 'ledger' ? (
      <div className="border-b border-line bg-rowalt/60 px-4 py-2.5 text-small text-ink-muted">
        Nhật ký nhập–xuất–điều chỉnh. Lọc theo loại và khoảng ngày để đối soát.
      </div>
    ) : null;

  return (
    <>
      <PageHeader
        title="Tồn kho"
        subtitle="Theo dõi khả dụng, giữ đơn và hạn dùng — xuất theo FEFO (hạn sớm trước)"
        actions={
          <>
            {showExpireJob && (
              <Button
                icon={<TimerReset size={15} />}
                loading={runExpireJob.isPending}
                onClick={() => runExpireJob.mutate()}
                title="Chuyển các dòng tồn đã quá HSD sang trạng thái hết hạn"
              >
                Đồng bộ lô hết hạn
              </Button>
            )}
            <LinkButton to="/receipts?new=1" variant="primary" icon={<PackagePlus size={15} />}>
              Nhập kho
            </LinkButton>
          </>
        }
      />

      <StatGrid cols={5}>
        <StatShell>
          <StatCard label="Khả dụng" value={<>{num(summary?.available)} <span className="text-small font-normal text-ink-faint">khay</span></>} hint="Có thể bán / xuất" />
        </StatShell>
        <StatShell>
          <StatCard label="Đang giữ" value={num(summary?.held)} hint="Giữ cho đơn chưa giao" />
        </StatShell>
        <StatShell active={tab === 'variants' && lowOnly}>
          <StatCard
            label="Tồn thấp"
            value={num(summary?.lowStockVariants)}
            hint={summary ? `Dưới ${summary.lowStockThreshold} khay · bấm lọc` : undefined}
            tone={summary?.lowStockVariants ? 'danger' : undefined}
            to="/inventory?tab=variants&lowOnly=1"
          />
        </StatShell>
        <StatShell active={tab === 'expiry'}>
          <StatCard
            label="Sắp hết hạn"
            value={num(summary?.nearExpiryLots)}
            hint={summary ? `Trong ${summary.expiryWarningDays} ngày` : undefined}
            tone={summary?.nearExpiryLots ? 'warning' : undefined}
            to="/inventory?tab=expiry"
          />
        </StatShell>
        <StatShell active={tab === 'expired'}>
          <StatCard
            label="Hết hạn chưa hủy"
            value={num(expiredCount)}
            hint="Cần lập phiếu báo hỏng"
            tone={expiredCount > 0 ? 'danger' : undefined}
            to="/inventory?tab=expired"
          />
        </StatShell>
      </StatGrid>

      <Card flush>
        <Tabs
          label="Góc nhìn tồn kho"
          value={tab}
          onChange={setTab}
          tabs={[
            { key: 'variants', label: <TabLabel count={lowOnly ? summary?.lowStockVariants : undefined} tone="red">Theo sản phẩm</TabLabel> },
            { key: 'lots', label: 'Theo lô' },
            {
              key: 'expiry',
              label: <TabLabel count={summary?.nearExpiryLots} tone="amber">Sắp hết hạn</TabLabel>,
            },
            {
              key: 'expired',
              label: <TabLabel count={expiredCount} tone="red">Hết hạn</TabLabel>,
            },
            { key: 'ledger', label: 'Sổ kho' },
          ]}
        />

        {contextBanner}

        <FilterBar
          actions={
            tab === 'variants' && lowOnly ? (
              <Button className="!h-9" onClick={clearLowOnly}>
                Hiện tất cả
              </Button>
            ) : undefined
          }
        >
          <SearchBox
            value={list.q}
            onChange={list.setQ}
            placeholder={tab === 'variants' ? 'Tìm SKU, tên sản phẩm…' : tab === 'ledger' ? 'Tìm SKU, lô, ghi chú…' : 'Tìm mã lô, SKU, sản phẩm…'}
          />
          {(tab === 'variants' || tab === 'lots') && (
            <FilterSelect label="Vị trí" value={list.filters.locationId} onChange={(v) => list.setFilter('locationId', v)}>
              {locations.map((l) => (
                <option key={l.id} value={l.id}>
                  {l.label}
                </option>
              ))}
            </FilterSelect>
          )}
          {tab === 'variants' && (
            <FilterSelect
              label="Tồn"
              value={lowOnly ? 'low' : ''}
              onChange={(v) => {
                const next = new URLSearchParams(params);
                next.set('tab', 'variants');
                if (v === 'low') next.set('lowOnly', '1');
                else next.delete('lowOnly');
                next.delete('page');
                setParams(next);
              }}
            >
              <option value="low">Chỉ tồn thấp</option>
            </FilterSelect>
          )}
          {tab === 'ledger' && (
            <>
              <FilterSelect label="Loại" value={list.filters.entryType} onChange={(v) => list.setFilter('entryType', v)}>
                {enumOptions(ledgerEntryMeta)}
              </FilterSelect>
              <Input
                type="date"
                aria-label="Từ ngày"
                className="w-full sm:w-[160px]"
                value={list.filters.from}
                onChange={(e) => list.setFilter('from', e.target.value)}
              />
              <Input
                type="date"
                aria-label="Đến ngày"
                className="w-full sm:w-[160px]"
                value={list.filters.to}
                onChange={(e) => list.setFilter('to', e.target.value)}
              />
            </>
          )}
        </FilterBar>

        {tab === 'variants' && (
          <DataTable
            columns={variantColumns}
            rows={variants.data?.items}
            rowKey={(v) => v.variantId}
            loading={variants.isLoading}
            error={variants.error}
            onRetry={variants.refetch}
            emptyText={lowOnly ? 'Không còn quy cách tồn thấp' : 'Không có quy cách phù hợp'}
            expandable={(v) => {
              const fefoId = firstFefoStockId(v.lots);
              return v.lots.length === 0 ? (
                <p className="px-1 py-2 text-ink-muted">Không còn lô nào có hàng cho quy cách này.</p>
              ) : (
                <div className="overflow-x-auto rounded-md border border-line bg-canvas/80">
                  <div className="flex items-center justify-between gap-2 border-b border-line px-3 py-2">
                    <span className="text-small font-medium text-ink">Lô theo FEFO</span>
                    <span className="text-micro text-ink-faint">Hạn sớm xuất trước · {v.lots.length} lô</span>
                  </div>
                  <table className="w-full text-small">
                    <thead>
                      <tr className="text-left text-micro font-semibold uppercase tracking-wide text-ink-muted">
                        <th className="px-3 py-2">Lô</th>
                        <th className="px-2 py-2">Vị trí</th>
                        <th className="px-2 py-2">Ngày SX</th>
                        <th className="px-2 py-2">HSD</th>
                        <th className="px-2 py-2">Thời hạn</th>
                        <th className="px-2 py-2 text-right">Khả dụng</th>
                        <th className="px-2 py-2 text-right">Vốn/khay</th>
                        <th className="px-2 py-2 text-right">Giữ</th>
                        <th className="px-3 py-2" />
                      </tr>
                    </thead>
                    <tbody>
                      {v.lots.map((l) => {
                        const isFirst = l.stockId === fefoId;
                        return (
                          <tr
                            key={l.stockId}
                            className={`border-t border-line ${isFirst ? 'bg-primary/5' : 'bg-card'}`}
                          >
                            <td className="px-3 py-2">
                              <span className="inline-flex flex-wrap items-center gap-1.5">
                                <span className="num font-medium">{l.lotCode}</span>
                                {isFirst && <Chip tone="blue">Xuất trước</Chip>}
                              </span>
                            </td>
                            <td className="px-2 py-2">
                              <Chip>{l.locationCode}</Chip>
                            </td>
                            <td className="px-2 py-2 whitespace-nowrap">{date(l.mfgDate)}</td>
                            <td className="px-2 py-2 whitespace-nowrap">{date(l.expDate)}</td>
                            <td className="px-2 py-2">
                              <ExpiryChip daysLeft={l.daysLeft} />
                            </td>
                            <td className="num px-2 py-2 text-right font-medium">{num(l.available)}</td>
                            <td className="num px-2 py-2 text-right">{unitCostCell(l)}</td>
                            <td className="num px-2 py-2 text-right">{num(l.held)}</td>
                            <td className="px-3 py-2 text-right">{lotActions(l)}</td>
                          </tr>
                        );
                      })}
                    </tbody>
                  </table>
                </div>
              );
            }}
          />
        )}
        {tab === 'lots' && (
          <DataTable
            columns={lotColumns}
            rows={lots.data?.items}
            rowKey={(l) => l.stockId}
            loading={lots.isLoading}
            error={lots.error}
            onRetry={lots.refetch}
            emptyText="Không có lô phù hợp"
          />
        )}
        {tab === 'expiry' && (
          <DataTable
            columns={nearExpiryColumns}
            rows={nearExpiryRows}
            rowKey={(l) => l.stockId}
            loading={expiry.isLoading}
            error={expiry.error}
            onRetry={expiry.refetch}
            emptyText="Không có lô còn khả dụng sắp hết hạn — thử tab Hết hạn hoặc Đồng bộ lô hết hạn"
          />
        )}
        {tab === 'expired' && (
          <DataTable
            columns={expiredColumns}
            rows={expired.data?.items}
            rowKey={(l) => l.stockId}
            loading={expired.isLoading}
            error={expired.error}
            onRetry={expired.refetch}
            emptyText="Không còn lô hết hạn chưa xử lý"
          />
        )}
        {tab === 'ledger' && (
          <DataTable
            columns={ledgerColumns}
            rows={ledger.data?.items}
            rowKey={(e) => e.id}
            loading={ledger.isLoading}
            error={ledger.error}
            onRetry={ledger.refetch}
            emptyText="Chưa có biến động kho"
          />
        )}
        {active.data && (
          <Pagination page={active.data.page} pageSize={active.data.pageSize} total={active.data.total} onChange={list.setPage} />
        )}
      </Card>

      <Modal
        open={!!moving}
        title={`Chuyển vị trí · ${moving?.lotCode ?? ''}`}
        onClose={() => setMoving(null)}
        onSubmit={() => {
          setMoveTouched(true);
          if (moveValid) move.mutate();
        }}
        footer={
          <>
            <Button onClick={() => setMoving(null)}>Hủy bỏ</Button>
            <Button type="submit" variant="primary" loading={move.isPending}>
              Chuyển
            </Button>
          </>
        }
      >
        {moving && (
          <div className="space-y-3">
            <p className="text-ink-muted">
              {moving.productName} ({moving.sku}), đang ở <span className="num">{moving.locationCode}</span>, khả dụng{' '}
              {num(moving.available)} khay.
            </p>
            <Field label="Vị trí đích" required error={moveTouched && !Number(moveForm.toLocationId) ? 'Vui lòng chọn vị trí' : undefined}>
              <Select value={moveForm.toLocationId} onChange={(e) => setMoveForm({ ...moveForm, toLocationId: e.target.value })}>
                <option value="">Chọn...</option>
                {locations
                  .filter((l) => l.id !== moving.locationId)
                  .map((l) => (
                    <option key={l.id} value={l.id}>
                      {l.label}
                    </option>
                  ))}
              </Select>
            </Field>
            <Field
              label="Số khay"
              required
              error={
                moveTouched && !(Number(moveForm.qty) > 0 && Number(moveForm.qty) <= moving.available && Number.isInteger(Number(moveForm.qty)))
                  ? `Nhập số nguyên từ 1 đến ${moving.available}`
                  : undefined
              }
            >
              <Input
                type="number"
                min={1}
                max={moving.available}
                value={moveForm.qty}
                onChange={(e) => setMoveForm({ ...moveForm, qty: e.target.value })}
              />
            </Field>
          </div>
        )}
      </Modal>

      <Modal
        open={!!adjusting}
        title={`Điều chỉnh tồn · ${adjusting?.lotCode ?? ''}`}
        onClose={() => setAdjusting(null)}
        onSubmit={() => {
          setAdjustTouched(true);
          if (adjustValid) adjust.mutate();
        }}
        footer={
          <>
            <Button onClick={() => setAdjusting(null)}>Hủy bỏ</Button>
            <Button type="submit" variant="primary" loading={adjust.isPending}>
              {adjustNeedsApproval ? 'Gửi duyệt' : 'Điều chỉnh'}
            </Button>
          </>
        }
      >
        {adjusting && (
          <div className="space-y-3">
            <p className="text-ink-muted">
              {adjusting.productName} ({adjusting.sku}), vị trí <span className="num">{adjusting.locationCode}</span>, khả dụng{' '}
              {num(adjusting.available)} khay. Nhập số âm để trừ, số dương để cộng.
            </p>
            {adjustNeedsApproval && (
              <p className="rounded-md border border-amber-fg/25 bg-amber-bg px-3 py-2 text-small text-amber-fg">
                Điều chỉnh cần Chủ cửa hàng duyệt — tồn chỉ thay đổi sau khi được duyệt.
              </p>
            )}
            <Field
              label="Số khay (+/−)"
              required
              error={
                adjustTouched && !isAdjustQtyValid(adjustForm.qtyDelta, adjusting.available)
                  ? Number(adjustForm.qtyDelta) === 0 || !Number.isInteger(Number(adjustForm.qtyDelta))
                    ? 'Nhập số nguyên khác 0'
                    : `Không trừ quá ${adjusting.available} khay`
                  : undefined
              }
            >
              <Input
                type="number"
                step={1}
                value={adjustForm.qtyDelta}
                onChange={(e) => setAdjustForm({ ...adjustForm, qtyDelta: e.target.value })}
                placeholder="-2 hoặc 3"
              />
            </Field>
            <Field
              label="Lý do"
              required
              error={adjustTouched && !adjustForm.note.trim() ? 'Vui lòng nhập lý do điều chỉnh' : undefined}
            >
              <Textarea
                value={adjustForm.note}
                onChange={(e) => setAdjustForm({ ...adjustForm, note: e.target.value })}
                placeholder="Ví dụ: Hao hụt kiểm kê tay"
              />
            </Field>
          </div>
        )}
      </Modal>
    </>
  );
}
