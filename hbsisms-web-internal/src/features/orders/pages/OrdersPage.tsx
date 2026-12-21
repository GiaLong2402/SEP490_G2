import { useEffect, useMemo, useState } from 'react';
import { Download, Plus } from 'lucide-react';
import { Link } from 'react-router-dom';
import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import {
  allocationStatusMeta,
  fulfillmentLabels,
  orderListAllocationStatusMeta,
  orderListOrderStateMeta,
  orderListPaymentStatusMeta,
  orderListSaleChannelLabels,
  orderStateMeta,
  orderTypeLabels,
  paymentStatusMeta,
  saleChannelLabels,
} from '@/shared/domain/enums';
import { dateTime, money } from '@/shared/lib/format';
import {
  Button,
  Card,
  DataTable,
  FilterBar,
  FilterSelect,
  Input,
  LinkButton,
  PageHeader,
  Pagination,
  StatusChip,
  Tabs,
  enumOptions,
  useListParams,
  useToast,
  type Column,
} from '@/shared/ui';
import { ordersApi } from '../api';
import { OrderGroupTabsMenu } from '../components/OrderGroupTabsMenu';
import { OrderSearchField } from '../components/OrderSearchField';
import { OwnerInboxPanel } from '../components/OwnerInboxPanel';
import { useOrderCounts, useOrders } from '../hooks';
import {
  isProfitRecognized,
  isVoidedOrder,
  listRecognizedCogs,
  listRecognizedGross,
  listRecognizedRevenue,
  type OrderCounts,
  type OrderListGroup,
  type OrderListItem,
} from '../types';

type TabKey = 'all' | OrderListGroup;

const ORDER_TABS: { key: TabKey; label: string; countKey?: keyof OrderCounts }[] = [
  { key: 'all', label: 'Tất cả' },
  { key: 'awaiting_payment', label: 'Chờ thanh toán', countKey: 'awaitingPayment' },
  { key: 'awaiting_prepare', label: 'Chờ chuẩn bị', countKey: 'awaitingPrepare' },
  { key: 'preparing', label: 'Đang chuẩn bị', countKey: 'preparing' },
  { key: 'ready', label: 'Chờ giao / lấy', countKey: 'ready' },
  { key: 'delivering', label: 'Đang giao', countKey: 'delivering' },
  { key: 'delivery_failed', label: 'Giao thất bại', countKey: 'deliveryFailed' },
  { key: 'needs_refund', label: 'Cần hoàn tiền', countKey: 'needsRefund' },
  { key: 'completed', label: 'Hoàn tất', countKey: 'completed' },
  { key: 'cancelled', label: 'Đã hủy', countKey: 'cancelled' },
];

const GROUP_TAB_OPTIONS = ORDER_TABS.filter((t): t is { key: OrderListGroup; label: string; countKey: keyof OrderCounts } => t.key !== 'all');
const ALL_GROUP_KEYS = GROUP_TAB_OPTIONS.map((t) => t.key);
const VISIBLE_GROUPS_KEY = 'orders.visibleGroups';

const VOID_OUTCOMES: Record<string, { group: string; label: string }> = {
  forfeit: { group: 'void_forfeit', label: 'Đơn hủy — khách mất cọc / không hoàn' },
  partial: { group: 'void_partial', label: 'Đơn hủy — hoàn một phần' },
  revenue: {
    group: 'revenue',
    label: 'Đơn có doanh thu — hoàn tất + hủy giữ cọc / hoàn một phần',
  },
};

function readVisibleGroups(): OrderListGroup[] {
  try {
    const raw = localStorage.getItem(VISIBLE_GROUPS_KEY);
    if (!raw) return [...ALL_GROUP_KEYS];
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [...ALL_GROUP_KEYS];
    const allowed = new Set<string>(ALL_GROUP_KEYS);
    const next = parsed.filter((k): k is OrderListGroup => typeof k === 'string' && allowed.has(k));
    return next;
  } catch {
    return [...ALL_GROUP_KEYS];
  }
}

export default function OrdersPage() {
  const { can, user } = useAuth();
  const canSeeProfit = isOwnerOrAdmin(user?.roleCode);
  const toast = useToast();
  const filterKeys = [
    'group',
    'state',
    'orderType',
    'paymentStatus',
    'channel',
    'allocationStatus',
    'fulfillmentMethod',
    'customerId',
    'variantId',
    'placedFrom',
    'placedTo',
    'fromReport',
    'excludeRefunded',
    'voidOutcome',
  ] as const;
  const list = useListParams(filterKeys);
  const [searchKey, setSearchKey] = useState(0);
  const [exporting, setExporting] = useState(false);
  const [visibleGroups, setVisibleGroups] = useState<OrderListGroup[]>(readVisibleGroups);

  const requestedTab: TabKey = (ORDER_TABS.some((t) => t.key === list.filters.group)
    ? list.filters.group
    : 'all') as TabKey;
  const activeTab: TabKey =
    requestedTab === 'all' || visibleGroups.includes(requestedTab) ? requestedTab : 'all';

  useEffect(() => {
    try {
      localStorage.setItem(VISIBLE_GROUPS_KEY, JSON.stringify(visibleGroups));
    } catch {
      /* ignore quota / private mode */
    }
  }, [visibleGroups]);

  // URL đang trỏ group đã ẩn → xóa group, về Tất cả.
  useEffect(() => {
    if (requestedTab !== 'all' && !visibleGroups.includes(requestedTab)) {
      list.setFilters({ group: '', state: list.filters.state });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [requestedTab, visibleGroups]);

  // Link/URL lệch khoảng ngày → bỏ "Đến" để tránh lọc trống sai.
  useEffect(() => {
    const { placedFrom, placedTo } = list.filters;
    if (placedFrom && placedTo && placedFrom > placedTo) {
      list.setFilter('placedTo', '');
    }
  }, [list.filters.placedFrom, list.filters.placedTo]);

  const fromReport = list.filters.fromReport === '1' || list.filters.excludeRefunded === 'true';
  // Link từ Báo cáo: nhóm đơn hủy giữ tiền (mất cọc / hoàn một phần) — ưu tiên hơn tab.
  const voidOutcome = VOID_OUTCOMES[list.filters.voidOutcome ?? ''];
  // Nhóm voidOutcome tự loại đơn hoàn hết; đơn hủy hoàn một phần có thể mang trạng thái "đã hoàn".
  const hideRefunded = fromReport && !list.filters.paymentStatus && !voidOutcome;

  const sharedQuery = useMemo(
    () => ({
      q: list.q || undefined,
      orderType: list.filters.orderType || undefined,
      paymentStatus: list.filters.paymentStatus || undefined,
      channel: list.filters.channel || undefined,
      allocationStatus: list.filters.allocationStatus || undefined,
      fulfillmentMethod: list.filters.fulfillmentMethod || undefined,
      customerId: list.filters.customerId || undefined,
      variantId: list.filters.variantId || undefined,
      placedFrom: list.filters.placedFrom || undefined,
      placedTo: list.filters.placedTo || undefined,
      excludeRefunded: hideRefunded ? true : undefined,
    }),
    [list.q, list.filters, hideRefunded],
  );

  const groupQuery = voidOutcome
    ? { group: voidOutcome.group, state: undefined }
    : {
        // Tab nhóm dùng group; filter "Trạng thái" chỉ khi đang ở Tất cả.
        group: activeTab === 'all' ? undefined : activeTab,
        state: activeTab === 'all' ? (list.filters.state || undefined) : undefined,
      };

  const listQuery = {
    ...sharedQuery,
    page: list.page,
    ...groupQuery,
  };

  const { data, isLoading, isFetching, error, refetch } = useOrders(listQuery);
  const counts = useOrderCounts(sharedQuery);

  const hasFilters =
    !!list.q
    || filterKeys.some((key) => key !== 'group' && !!list.filters[key])
    || activeTab !== 'all';

  const clearFilters = () => {
    list.clearFilters();
    setSearchKey((k) => k + 1);
  };

  const setTab = (key: TabKey) => {
    if (key === 'all') {
      list.setFilters({ group: '', state: list.filters.state });
    } else {
      list.setFilters({ group: key, state: '' });
    }
  };

  const exportExcel = async () => {
    setExporting(true);
    try {
      await ordersApi.export({
        ...sharedQuery,
        ...groupQuery,
      });
      toast.success('Đã tải file Excel');
    } catch (err) {
      toast.error(err instanceof Error ? err : new Error('Không xuất được Excel'));
    } finally {
      setExporting(false);
    }
  };

  const columns: Column<OrderListItem>[] = [
    { key: 'code', header: 'Mã đơn', cell: (o) => <Link to={`/orders/${o.id}`} className="num whitespace-nowrap text-primary hover:underline">{o.code}</Link> },
    {
      key: 'customer', header: 'Khách hàng',
      cell: (o) => (
        <div>
          <div className="font-medium">{o.customerName}</div>
          {o.isOverLimit && !o.approvedBy && o.state !== 'cancelled' && o.state !== 'expired' && <span className="text-micro text-coral">Vượt hạn mức, chờ duyệt</span>}
        </div>
      ),
    },
    { key: 'type', header: 'Loại', cell: (o) => orderTypeLabels[o.orderType] },
    { key: 'channel', header: 'Kênh', cell: (o) => (o.channel ? saleChannelLabels[o.channel] : '—') },
    { key: 'placed', header: 'Ngày đặt', cell: (o) => <span className="whitespace-nowrap">{dateTime(o.placedAt)}</span> },
    {
      key: 'total',
      header: fromReport ? 'Doanh thu' : 'Tổng tiền',
      align: 'right',
      cell: (o) => {
        // Danh sách đơn thường: luôn hiện tổng tiền đơn hàng, không ghi chú.
        if (!fromReport) {
          return <span className="num whitespace-nowrap">{money(o.total)}</span>;
        }
        const revenue = listRecognizedRevenue(o);
        const refunded = o.refundedAmount ?? 0;
        if (isVoidedOrder(o) && revenue > 0.5) {
          return (
            <div className="text-right">
              <div className="num whitespace-nowrap">{money(revenue)}</div>
              <div className="text-micro text-ink-muted">
                {refunded > 0.5
                  ? 'Hủy — hoàn một phần'
                  : o.paymentStatus === 'deposited'
                    ? 'Hủy — giữ cọc'
                    : 'Hủy — không hoàn'}{' '}
                · Gốc {money(o.total)}
              </div>
            </div>
          );
        }
        const showRefund = refunded > 0.5 || revenue + 0.5 < o.total;
        const main = fromReport || showRefund ? revenue : o.total;
        return (
          <div className="text-right">
            <div className="num whitespace-nowrap">{money(main)}</div>
            {showRefund ? (
              <div className="text-micro text-ink-muted">
                {revenue <= 0
                  ? 'Đã hoàn — 0 DT'
                  : fromReport
                    ? `Gốc ${money(o.total)}`
                    : `DT ${money(revenue)}`}
              </div>
            ) : null}
          </div>
        );
      },
    },
    ...(fromReport && canSeeProfit
      ? [{
          key: 'cogs',
          header: 'Vốn hàng',
          align: 'right' as const,
          cell: (o: OrderListItem) => (
            <span className="num whitespace-nowrap" title="Vốn thành phẩm đã bán (scale theo DT sau hoàn)">
              {money(listRecognizedCogs(o))}
            </span>
          ),
        }]
      : []),
    ...(canSeeProfit
      ? [{
          key: 'grossProfit',
          header: 'Lợi nhuận gộp',
          align: 'right' as const,
          cell: (o: OrderListItem) => {
            if (!isProfitRecognized(o)) {
              return (
                <span className="num whitespace-nowrap text-ink-muted" title="Chưa ghi nhận lãi — đơn chưa hoàn tất">
                  —
                </span>
              );
            }
            const scaled = listRecognizedGross(o);
            const raw = o.grossProfit ?? 0;
            const refunded = o.refundedAmount ?? 0;
            const voided = isVoidedOrder(o);
            return (
              <span
                className="num whitespace-nowrap"
                title={
                  voided
                    ? 'Đơn hủy: lãi = tiền giữ lại (đã thu − đã hoàn), không tính vốn vì không giao hàng'
                    : refunded > 0.5
                      ? 'Lợi nhuận gộp đã nhân theo doanh thu sau hoàn (cùng báo cáo)'
                      : 'Thành tiền dòng − vốn (chốt ưu tiên, không thì tạm)'
                }
              >
                {money(voided || fromReport || refunded > 0.5 ? scaled : raw)}
              </span>
            );
          },
        }]
      : []),
    { key: 'payment', header: 'Thanh toán', cell: (o) => <StatusChip meta={paymentStatusMeta} value={o.paymentStatus} /> },
    { key: 'alloc', header: 'Giữ hàng', cell: (o) => <StatusChip meta={allocationStatusMeta} value={o.allocationStatus} /> },
    { key: 'state', header: 'Trạng thái', cell: (o) => <StatusChip meta={orderStateMeta} value={o.state} /> },
  ];

  const visibleSet = useMemo(() => new Set(visibleGroups), [visibleGroups]);
  const tabItems = ORDER_TABS
    .filter((tab) => tab.key === 'all' || visibleSet.has(tab.key))
    .map((tab) => {
      const n = tab.countKey && counts.data ? counts.data[tab.countKey] : undefined;
      return {
        key: tab.key,
        label: (
          <span className="inline-flex items-center gap-1.5">
            {tab.label}
            {tab.countKey != null && (
              <span className={`rounded-full px-1.5 text-micro tabular-nums ${activeTab === tab.key ? 'bg-primary/10 text-primary' : 'bg-thead text-ink-muted'}`}>
                {n ?? '—'}
              </span>
            )}
          </span>
        ),
      };
    });

  const setVisibleGroupsSafe = (next: OrderListGroup[]) => {
    // Giữ thứ tự theo ORDER_TABS, không theo thứ tự tick.
    const order = new Set(next);
    setVisibleGroups(ALL_GROUP_KEYS.filter((k) => order.has(k)));
  };

  return (
    <>
      <PageHeader
        title="Đơn hàng"
        subtitle={
          voidOutcome
            ? 'Đơn tạo doanh thu trong kỳ báo cáo'
            : fromReport
            ? 'Đơn hoàn tất trong kỳ báo cáo'
            : 'Đơn bán lẻ, B2B và online'
        }
        actions={
          <>
            {can('approve') && <OwnerInboxPanel />}
            <Button type="button" icon={<Download size={15} />} loading={exporting} onClick={exportExcel}>
              Xuất Excel
            </Button>
            <LinkButton to="/orders/new" variant="primary" icon={<Plus size={15} />}>Tạo đơn</LinkButton>
          </>
        }
      />
      <Card flush>
        <Tabs
          label="Nhóm đơn"
          tabs={tabItems}
          value={activeTab}
          onChange={setTab}
          trailing={
            <OrderGroupTabsMenu
              options={GROUP_TAB_OPTIONS}
              visible={visibleGroups}
              onChange={setVisibleGroupsSafe}
            />
          }
        />
        {voidOutcome && (
          <div className="flex flex-wrap items-center gap-x-2 border-b border-line bg-amber-bg/50 px-3 py-1.5 text-small text-ink-muted">
            <span>
              Đang xem: <span className="font-medium text-ink">{voidOutcome.label}</span>
              {data && (
                <>
                  {' '}
                  · <span className="tabular-nums">{data.total}</span> đơn
                </>
              )}
            </span>
            <button
              type="button"
              className="font-medium text-primary hover:underline"
              onClick={() => list.setFilter('voidOutcome', '')}
            >
              Bỏ lọc
            </button>
          </div>
        )}
        {!voidOutcome && activeTab !== 'all' && (
          <div className="border-b border-line bg-thead/40 px-3 py-1.5 text-small text-ink-muted">
            Đang xem:{' '}
            <span className="font-medium text-ink">
              {ORDER_TABS.find((t) => t.key === activeTab)?.label}
            </span>
            {data && (
              <>
                {' '}
                · <span className="tabular-nums">{data.total}</span> đơn
              </>
            )}
          </div>
        )}
        <FilterBar
          actions={
            hasFilters ? (
              <Button type="button" variant="ghost" onClick={clearFilters}>
                Xóa bộ lọc
              </Button>
            ) : undefined
          }
        >
          <OrderSearchField
            key={searchKey}
            q={list.q}
            customerId={list.filters.customerId ? Number(list.filters.customerId) : null}
            onQChange={list.setQ}
            onCustomerChange={(id) => list.setFilter('customerId', id == null ? '' : String(id))}
            placeholder="Tìm mã đơn, tên, SĐT, mã khách…"
          />
          {activeTab === 'all' && (
            <FilterSelect label="Trạng thái" value={list.filters.state} onChange={(v) => list.setFilter('state', v)}>{enumOptions(orderListOrderStateMeta)}</FilterSelect>
          )}
          <FilterSelect label="Loại đơn" value={list.filters.orderType} onChange={(v) => list.setFilter('orderType', v)}>{enumOptions(orderTypeLabels)}</FilterSelect>
          <FilterSelect label="Thanh toán" value={list.filters.paymentStatus} onChange={(v) => list.setFilter('paymentStatus', v)}>{enumOptions(orderListPaymentStatusMeta)}</FilterSelect>
          <FilterSelect label="Kênh" value={list.filters.channel} onChange={(v) => list.setFilter('channel', v)}>{enumOptions(orderListSaleChannelLabels)}</FilterSelect>
          <FilterSelect label="Giữ hàng" value={list.filters.allocationStatus} onChange={(v) => list.setFilter('allocationStatus', v)}>{enumOptions(orderListAllocationStatusMeta)}</FilterSelect>
          <FilterSelect label="Cách nhận" value={list.filters.fulfillmentMethod} onChange={(v) => list.setFilter('fulfillmentMethod', v)}>{enumOptions(fulfillmentLabels)}</FilterSelect>
          <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto" role="group" aria-label="Ngày đặt">
            <span className="text-small text-ink-muted">Ngày đặt</span>
            <label className="flex items-center gap-1.5 text-small text-ink-muted">
              <span>Từ</span>
              <Input
                aria-label="Từ ngày đặt"
                type="date"
                className="w-[150px]"
                value={list.filters.placedFrom}
                max={list.filters.placedTo || undefined}
                onChange={(e) => {
                  const value = e.target.value;
                  if (value && list.filters.placedTo && value > list.filters.placedTo) {
                    list.setFilters({ placedFrom: value, placedTo: '' });
                  } else {
                    list.setFilter('placedFrom', value);
                  }
                }}
              />
            </label>
            <label className="flex items-center gap-1.5 text-small text-ink-muted">
              <span>Đến</span>
              <Input
                aria-label="Đến ngày đặt"
                type="date"
                className="w-[150px]"
                value={list.filters.placedTo}
                min={list.filters.placedFrom || undefined}
                onChange={(e) => {
                  const value = e.target.value;
                  if (value && list.filters.placedFrom && value < list.filters.placedFrom) {
                    list.setFilters({ placedTo: value, placedFrom: '' });
                  } else {
                    list.setFilter('placedTo', value);
                  }
                }}
              />
            </label>
          </div>
        </FilterBar>
        <DataTable
          columns={columns}
          rows={
            hideRefunded
              ? data?.items.filter((o) => o.paymentStatus !== 'refunded')
              : data?.items
          }
          rowKey={(o) => o.id}
          loading={isLoading || isFetching}
          error={error}
          onRetry={refetch}
          emptyText="Không có đơn hàng phù hợp"
          emptyAction={<LinkButton to="/orders/new">Tạo đơn đầu tiên</LinkButton>}
        />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>
    </>
  );
}
