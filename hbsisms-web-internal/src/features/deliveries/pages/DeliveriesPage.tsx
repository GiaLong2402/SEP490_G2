import { ArrowDown, ArrowUp } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '@/features/auth';
import { deliveryStateMeta, fulfillmentMeta } from '@/shared/domain/enums';
import { date, dateTime, money, num, todayISO } from '@/shared/lib/format';
import { Button, Card, Chip, DataTable, FilterBar, FilterSelect, Input, PageHeader, Pagination, SearchBox, StatusChip, enumOptions, useListParams, type Column } from '@/shared/ui';
import { DeliveryStateActions } from '../components/DeliveryStateActions';
import { useDeliveries } from '../hooks';
import { failureReasonLabels, shipperTypeLabels, type DeliveryListItem } from '../types';

export default function DeliveriesPage() {
  const { user } = useAuth();
  const list = useListParams(['state', 'method', 'date', 'sort'] as const);
  const oldestFirst = list.filters.sort === 'asc';
  const { data, isLoading, error, refetch } = useDeliveries({ q: list.q, page: list.page, state: list.filters.state, fulfillmentMethod: list.filters.method, date: list.filters.date, sort: list.filters.sort });

  const columns: Column<DeliveryListItem>[] = [
    {
      key: 'code',
      header: (
        <button
          type="button"
          className="inline-flex items-center gap-1 uppercase tracking-wide hover:text-ink"
          onClick={() => list.setFilter('sort', oldestFirst ? '' : 'asc')}
          title={oldestFirst ? 'Đang xếp cũ nhất trước — bấm để xếp mới nhất trước' : 'Đang xếp mới nhất trước — bấm để xếp cũ nhất trước'}
          aria-label={oldestFirst ? 'Mã, cũ nhất trước. Bấm để xếp mới nhất trước' : 'Mã, mới nhất trước. Bấm để xếp cũ nhất trước'}
        >
          Mã {oldestFirst ? <ArrowUp size={13} /> : <ArrowDown size={13} />}
        </button>
      ),
      cell: (d) => <div><div className="num">{d.code}</div><div className="text-micro font-normal text-ink-faint">{d.legLabel}</div></div> },
    { key: 'order', header: 'Đơn hàng', cell: (d) => (user?.permissions.includes('orders') ? <Link to={`/orders/${d.orderId}`} className="num whitespace-nowrap text-primary hover:underline">{d.orderCode}</Link> : <span className="num whitespace-nowrap">{d.orderCode}</span>) },
    {
      key: 'customer',
      header: 'Khách · người nhận',
      cell: (d) => {
        const recipientDiffers =
          d.recipientName && d.customerName && d.recipientName.trim() !== d.customerName.trim();
        return (
          <div className="min-w-[200px]">
            <div className="font-medium">{d.customerName}</div>
            {d.recipientName && (
              <div className="text-ink-muted">
                {recipientDiffers ? `Nhận: ${d.recipientName}` : d.recipientName}
                {d.recipientPhone && (
                  <>
                    {' · '}
                    <a href={`tel:${d.recipientPhone}`} className="text-primary hover:underline">
                      {d.recipientPhone}
                    </a>
                  </>
                )}
              </div>
            )}
            <div className="text-ink-faint">{d.addressText ?? 'Nhận tại cửa hàng'}</div>
          </div>
        );
      },
    },
    { key: 'when', header: 'Lịch giao', cell: (d) => <div className="whitespace-nowrap">{date(d.scheduledDate)}<div className="text-ink-faint">{d.timeWindow}</div></div> },
    { key: 'distance', header: 'Khoảng cách', hideOnMobile: true, cell: (d) => (d.distanceKm !== null ? <Chip tone={d.inRadius ? 'green' : 'amber'}>{d.distanceKm} km</Chip> : '—') },
    { key: 'qty', header: 'Khay', align: 'right', cell: (d) => <span className="num">{num(d.totalKhay)}</span> },
    { key: 'method', header: 'Cách giao', cell: (d) => <StatusChip meta={fulfillmentMeta} value={d.fulfillmentMethod} /> },
    {
      key: 'shipper',
      header: 'Người giao',
      hideOnMobile: true,
      cell: (d) =>
        d.shipperName ? (
          <div className="min-w-[120px]">
            <div>{d.shipperName}</div>
            {d.shipperType && (
              <div className="text-micro text-ink-faint">{shipperTypeLabels[d.shipperType]}</div>
            )}
          </div>
        ) : (
          '—'
        ),
    },
    {
      key: 'actualCost',
      header: 'Chi phí thật',
      align: 'right',
      hideOnMobile: true,
      cell: (d) => (d.actualCost != null ? <span className="num">{money(d.actualCost)}</span> : '—'),
    },
    {
      key: 'state', header: 'Trạng thái',
      cell: (d) => (
        <div className="whitespace-nowrap">
          <StatusChip meta={deliveryStateMeta} value={d.state} />
          {d.state === 'going' && d.startedAt && <div className="mt-0.5 text-micro text-ink-faint">Bắt đầu {dateTime(d.startedAt)}</div>}
          {d.state === 'delivered' && d.deliveredAt && <div className="mt-0.5 text-micro text-ink-faint">Lúc {dateTime(d.deliveredAt)}</div>}
          {d.state === 'failed' && d.failureReason && (
            <div className="mt-0.5 text-micro text-coral">{failureReasonLabels[d.failureReason]}</div>
          )}
          {d.redeliveryFee != null && d.redeliveryFee > 0 && (
            <div className="mt-0.5 text-micro text-ink-faint">Phí giao lại {money(d.redeliveryFee)}</div>
          )}
        </div>
      ),
    },
    { key: 'actions', header: '', align: 'right', cell: (d) => <DeliveryStateActions delivery={d} orderState={d.orderState} /> },
  ];

  return (
    <>
      <PageHeader title="Giao hàng" subtitle="Lịch giao và cập nhật trạng thái (một lần / đơn) · Giao tận nơi / Nhận tại cửa hàng" />
      <Card flush>
        <FilterBar
          actions={
            <Button onClick={() => list.setFilter('date', list.filters.date === todayISO() ? '' : todayISO())} variant={list.filters.date === todayISO() ? 'primary' : 'secondary'}>Hôm nay</Button>
          }
        >
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm mã, đơn, khách..." />
          <FilterSelect label="Trạng thái" value={list.filters.state} onChange={(v) => list.setFilter('state', v)}>{enumOptions(deliveryStateMeta)}</FilterSelect>
          <FilterSelect label="Cách giao" value={list.filters.method} onChange={(v) => list.setFilter('method', v)}>{enumOptions(fulfillmentMeta)}</FilterSelect>
          <Input aria-label="Ngày giao" type="date" className="!w-[150px]" value={list.filters.date} onChange={(e) => list.setFilter('date', e.target.value)} />
        </FilterBar>
        <DataTable columns={columns} rows={data?.items} rowKey={(d) => d.id} loading={isLoading} error={error} onRetry={refetch} emptyText="Không có giao hàng phù hợp" />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>
    </>
  );
}
