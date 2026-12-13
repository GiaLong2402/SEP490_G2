import { ArrowDown, ArrowUp } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '@/features/auth';
import { deliveryStateMeta, fulfillmentMeta } from '@/shared/domain/enums';
import { date, dateTime, money, num, todayISO } from '@/shared/lib/format';
import { Button, Card, Chip, DataTable, FilterBar, FilterSelect, Input, PageHeader, Pagination, SearchBox, StatusChip, enumOptions, useListParams, type Column } from '@/shared/ui';
import { DeliveryStateActions } from '../components/DeliveryStateActions';
import { useDeliveries } from '../hooks';
import { carrierContactText, failureReasonLabels, shipperTypeLabels, type DeliveryListItem } from '../types';

/** `date=all` = xem mọi ngày; thiếu `date` trên URL = mặc định hôm nay (gồm cả đợt chờ giao). */
function resolveDateFilter(raw: string, today: string) {
  if (raw === 'all') return '';
  return raw || today;
}

export default function DeliveriesPage() {
  const { user } = useAuth();
  const list = useListParams(['state', 'method', 'date', 'sort'] as const);
  const oldestFirst = list.filters.sort === 'asc';
  const today = todayISO();
  const dateFilter = resolveDateFilter(list.filters.date, today);
  const viewingToday = dateFilter === today;

  const { data, isLoading, error, refetch } = useDeliveries({
    q: list.q,
    page: list.page,
    state: list.filters.state,
    fulfillmentMethod: list.filters.method,
    date: dateFilter,
    sort: list.filters.sort,
  });

  const toggleToday = () => {
    if (viewingToday) {
      list.setFilter('date', 'all');
      return;
    }
    // Bật «Hôm nay»: lọc đúng ngày + bỏ lọc trạng thái / cách giao để hiện đủ đợt chờ giao (kể cả quá hạn).
    list.setFilters({ date: today, state: '', method: '' });
  };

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
      cell: (d) => (
        <div>
          <div className="num whitespace-nowrap">{d.code}</div>
          <div className="text-micro font-normal text-ink-faint">{d.legLabel}</div>
        </div>
      ),
    },
    {
      key: 'order',
      header: 'Đơn',
      cell: (d) =>
        user?.permissions.includes('orders') ? (
          <Link to={`/orders/${d.orderId}`} className="num whitespace-nowrap text-primary hover:underline">
            {d.orderCode}
          </Link>
        ) : (
          <span className="num whitespace-nowrap">{d.orderCode}</span>
        ),
    },
    {
      key: 'customer',
      header: 'Khách · giao',
      cell: (d) => {
        const recipientDiffers =
          d.recipientName && d.customerName && d.recipientName.trim() !== d.customerName.trim();
        return (
          <div className="max-w-[240px]">
            <div className="font-medium leading-snug">{d.customerName}</div>
            {d.recipientName && (
              <div className="text-ink-muted leading-snug">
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
            <div className="break-words text-ink-faint leading-snug">{d.addressText ?? 'Nhận tại cửa hàng'}</div>
            <div className="mt-1 flex flex-wrap items-center gap-1.5">
              <StatusChip meta={fulfillmentMeta} value={d.fulfillmentMethod} />
              {d.distanceKm !== null && (
                <Chip tone={d.inRadius ? 'green' : 'amber'}>{d.distanceKm} km</Chip>
              )}
            </div>
          </div>
        );
      },
    },
    {
      key: 'when',
      header: 'Lịch',
      cell: (d) => (
        <div className="whitespace-nowrap">
          {date(d.scheduledDate)}
          <div className="text-ink-faint">{d.timeWindow}</div>
        </div>
      ),
    },
    {
      key: 'qty',
      header: 'Khay',
      align: 'right',
      cell: (d) => <span className="num">{num(d.totalKhay)}</span>,
    },
    {
      key: 'state',
      header: 'Trạng thái',
      cell: (d) => (
        <div className="min-w-[118px]">
          <StatusChip meta={deliveryStateMeta} value={d.state} />
          {d.state === 'going' && d.startedAt && (
            <div className="mt-0.5 text-micro text-ink-faint">Bắt đầu {dateTime(d.startedAt)}</div>
          )}
          {d.state === 'delivered' && d.deliveredAt && (
            <div className="mt-0.5 text-micro text-ink-faint">Lúc {dateTime(d.deliveredAt)}</div>
          )}
          {d.state === 'failed' && d.failureReason && (
            <div className="mt-0.5 text-micro text-coral">{failureReasonLabels[d.failureReason]}</div>
          )}
          {d.shipperName && (
            <div className="mt-0.5 text-micro text-ink-faint">
              {d.shipperName}
              {d.shipperType ? ` · ${shipperTypeLabels[d.shipperType]}` : ''}
            </div>
          )}
          {d.shipperName && carrierContactText(d) && (
            <div className="mt-0.5 text-micro text-ink-faint">{carrierContactText(d)}</div>
          )}
          {d.redeliveryFee != null && d.redeliveryFee > 0 && (
            <div className="mt-0.5 text-micro text-ink-faint">Phí giao lại {money(d.redeliveryFee)}</div>
          )}
        </div>
      ),
    },
    {
      key: 'actions',
      header: 'Thao tác',
      align: 'right',
      sticky: 'right',
      width: '168px',
      cell: (d) => {
        const siblings = (data?.items ?? []).filter((x) => x.orderId === d.orderId);
        const hasActive = siblings.some((x) => x.state === 'ready' || x.state === 'going');
        const latestFailedId = [...siblings]
          .filter((x) => x.state === 'failed')
          .sort((a, b) => a.id - b.id)
          .at(-1)?.id;
        const receiveBackSuperseded =
          d.state === 'failed'
          && (hasActive || (latestFailedId != null && d.id !== latestFailedId));
        return (
          <DeliveryStateActions
            delivery={d}
            orderState={d.orderState}
            receiveBackSuperseded={receiveBackSuperseded}
          />
        );
      },
    },
  ];

  return (
    <>
      <PageHeader title="Giao hàng" subtitle="Lịch giao và cập nhật trạng thái (một lần / đơn) · Hôm nay gồm cả đợt chờ giao" />
      <Card flush>
        <FilterBar
          actions={
            <Button onClick={toggleToday} variant={viewingToday ? 'primary' : 'secondary'}>Hôm nay</Button>
          }
        >
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm mã, đơn, khách..." />
          <FilterSelect label="Trạng thái" value={list.filters.state} onChange={(v) => list.setFilter('state', v)}>{enumOptions(deliveryStateMeta)}</FilterSelect>
          <FilterSelect label="Cách giao" value={list.filters.method} onChange={(v) => list.setFilter('method', v)}>{enumOptions(fulfillmentMeta)}</FilterSelect>
          <Input
            aria-label="Ngày giao"
            type="date"
            className="!w-[150px]"
            value={dateFilter}
            onChange={(e) => list.setFilter('date', e.target.value || 'all')}
          />
        </FilterBar>
        <DataTable columns={columns} rows={data?.items} rowKey={(d) => d.id} loading={isLoading} error={error} onRetry={refetch} emptyText="Không có giao hàng phù hợp" />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>
    </>
  );
}
