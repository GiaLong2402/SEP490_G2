import { useState } from 'react';
import {
  ArrowDown,
  ArrowUp,
  CheckCircle2,
  Clock,
  FileText,
  Globe,
  MapPin,
  MessageCircle,
  Phone,
  Plus,
  RefreshCw,
  RotateCcw,
  Store,
  XCircle,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { CustomerSearchField } from '@/features/customers';
import { useAction } from '@/shared/api/useAction';
import {
  orderListSaleChannelLabels,
  requestStatusMeta,
  saleChannelLabels,
  staffSaleChannelLabels,
  type RequestStatus,
  type SaleChannel,
} from '@/shared/domain/enums';
import { date, dateTimeFull, daysUntil, num } from '@/shared/lib/format';
import {
  Button,
  Card,
  DataTable,
  Field,
  FilterBar,
  FilterSelect,
  IconButton,
  LinkButton,
  Modal,
  PageHeader,
  Pagination,
  SearchBox,
  Select,
  StatusChip,
  Tabs,
  Textarea,
  enumOptions,
  useListParams,
  type Column,
} from '@/shared/ui';
import { requestsApi } from '../api';
import { RequestDetailModal } from '../components/RequestDetailModal';
import { RequestFeasibilityModal } from '../components/RequestFeasibilityModal';
import { useRequests } from '../hooks';
import type { RequestListItem } from '../types';
import {
  quoteNewPath,
  requestProductLabel,
  requestShipAddress,
  requestTrayQty,
  summaryContactPhone,
  summaryNotePart,
} from '../utils';

type StatusTabKey = 'all' | RequestStatus;

const STATUS_TABS: { key: StatusTabKey; label: JSX.Element | string }[] = [
  { key: 'all', label: 'Tất cả' },
  {
    key: 'new',
    label: (
      <span className="inline-flex items-center gap-1.5">
        <span className="h-2 w-2 rounded-full bg-blue-fg" aria-hidden />
        Mới
      </span>
    ),
  },
  {
    key: 'quoting',
    label: (
      <span className="inline-flex items-center gap-1.5">
        <span className="h-2 w-2 rounded-full bg-amber-fg" aria-hidden />
        Đang báo giá
      </span>
    ),
  },
  {
    key: 'ordered',
    label: (
      <span className="inline-flex items-center gap-1.5">
        <span className="h-2 w-2 rounded-full bg-green-fg" aria-hidden />
        Đã lên đơn
      </span>
    ),
  },
  {
    key: 'rejected',
    label: (
      <span className="inline-flex items-center gap-1.5">
        <span className="h-2 w-2 rounded-full bg-red-fg" aria-hidden />
        Từ chối
      </span>
    ),
  },
  {
    key: 'closed',
    label: (
      <span className="inline-flex items-center gap-1.5">
        <span className="h-2 w-2 rounded-full bg-ink-faint" aria-hidden />
        Đã đóng
      </span>
    ),
  },
];

const emptyForm = {
  walkIn: false,
  customerId: null as number | null,
  customerName: '',
  contactPhone: '',
  contactAddress: '',
  channel: 'phone' as SaleChannel,
  summary: '',
};

function ChannelBadge({ channel }: { channel: SaleChannel }) {
  const Icon =
    channel === 'web' || channel === 'app'
      ? Globe
      : channel === 'phone'
        ? Phone
        : channel === 'counter'
          ? Store
          : MessageCircle;
  return (
    <span className="inline-flex items-center gap-1 whitespace-nowrap rounded bg-rowalt px-1.5 py-0.5 text-micro font-medium text-ink-muted">
      <Icon size={10} aria-hidden />
      {saleChannelLabels[channel]}
    </span>
  );
}

function RequestSummaryCell({ row }: { row: RequestListItem }) {
  const productLabel = requestProductLabel(row);
  const trayQty = requestTrayQty(row);
  const summaryPhone = summaryContactPhone(row.summary);
  const showAltPhone = summaryPhone && summaryPhone !== row.contactPhone;
  const note = summaryNotePart(row.summary);
  const addr = requestShipAddress(row, []);
  const subline = addr || (note ? `Ghi chú: ${note}` : null);
  const isStructured = !!productLabel && (trayQty != null || (row.lines && row.lines.length > 0));

  if (isStructured) {
    return (
      <div className="min-w-0">
        <div className="flex items-center justify-between gap-2">
          <div className="flex min-w-0 flex-wrap items-center gap-1.5">
            <span className="font-medium leading-5 text-ink">{productLabel}</span>
            {showAltPhone && (
              <span className="inline-flex items-center gap-1 whitespace-nowrap rounded bg-rowalt px-1.5 py-0.5 font-mono text-micro text-ink-muted">
                <Phone size={10} aria-hidden />
                {summaryPhone}
              </span>
            )}
          </div>
          {trayQty != null && (
            <span className="shrink-0 whitespace-nowrap rounded bg-primary-soft px-2 py-0.5 font-mono text-micro font-semibold text-primary">
              {num(trayQty)} khay
            </span>
          )}
        </div>
        {subline && (
          <div className="mt-0.5 flex min-w-0 items-start gap-1 text-micro leading-[18px] text-ink-muted">
            {addr && <MapPin size={11} className="mt-[3px] shrink-0 text-red-fg" aria-hidden />}
            {/* Cho xuống dòng (tối đa 2 dòng) thay vì ép 1 dòng: địa chỉ dài không kéo bảng rộng ra → không có thanh cuộn ngang. */}
            <span className="line-clamp-2 min-w-0" title={subline}>{subline}</span>
          </div>
        )}
      </div>
    );
  }

  return <p className="line-clamp-2 text-body leading-5 text-ink">{row.summary || '—'}</p>;
}

function NeededDateHint({ neededDate, status }: { neededDate: string | null; status: RequestStatus }) {
  if (!neededDate) {
    return <span className="text-micro text-ink-faint">Chưa hẹn giao</span>;
  }
  const open = status === 'new' || status === 'quoting';
  const diff = open ? daysUntil(neededDate) : null;
  const badge =
    diff == null
      ? null
      : diff < 0
        ? { text: 'Quá hạn', cls: 'bg-red-bg text-red-fg' }
        : diff === 0
          ? { text: 'Hôm nay', cls: 'bg-amber-bg text-amber-fg' }
          : diff === 1
            ? { text: 'Ngày mai', cls: 'bg-amber-bg text-amber-fg' }
            : null;

  return (
    <div className="flex flex-wrap items-center gap-1 text-micro text-ink-muted">
      <span className="whitespace-nowrap">Giao: {date(neededDate)}</span>
      {badge && (
        <span className={`rounded px-1 py-px text-[10px] font-semibold leading-tight ${badge.cls}`}>
          {badge.text}
        </span>
      )}
    </div>
  );
}

export default function RequestsPage() {
  const list = useListParams(['status', 'channel', 'sort'] as const);
  const oldestFirst = list.filters.sort === 'asc';
  const { data, isLoading, isFetching, error, refetch } = useRequests({
    q: list.q,
    page: list.page,
    status: list.filters.status,
    channel: list.filters.channel,
    sort: list.filters.sort,
  });

  const [creating, setCreating] = useState(false);
  const [touched, setTouched] = useState(false);
  const [form, setForm] = useState(emptyForm);
  const [detailRequest, setDetailRequest] = useState<RequestListItem | null>(null);
  const [feasibilityId, setFeasibilityId] = useState<number | null>(null);
  const [viewingReject, setViewingReject] = useState<RequestListItem | null>(null);

  const activeTab: StatusTabKey = (
    STATUS_TABS.some((t) => t.key === list.filters.status) ? list.filters.status : 'all'
  ) as StatusTabKey;

  const hasActiveFilter = !!(list.q || list.filters.status || list.filters.channel);
  const feasibilityFallback = data?.items.find((r) => r.id === feasibilityId) ?? null;

  const customerOk = form.customerId != null;
  const summaryOk = form.summary.trim().length > 0;

  const create = useAction(
    () =>
      requestsApi.create({
        customerId: form.walkIn ? null : form.customerId,
        customerName: form.walkIn ? form.customerName.trim() || 'Khách vãng lai' : null,
        contactPhone: form.walkIn ? form.contactPhone.trim() || null : null,
        contactAddress: form.walkIn ? form.contactAddress.trim() || null : null,
        channel: form.channel,
        summary: form.summary.trim(),
      }),
    {
      success: (r) => `Đã tạo yêu cầu ${r.code}`,
      onDone: () => setCreating(false),
    },
  );

  const columns: Column<RequestListItem>[] = [
    {
      key: 'code',
      header: (
        <button
          type="button"
          className="inline-flex items-center gap-1 uppercase tracking-wide hover:text-ink"
          onClick={() => list.setFilter('sort', oldestFirst ? '' : 'asc')}
          title={oldestFirst ? 'Đang xếp cũ nhất trước. Bấm để xếp mới nhất trước' : 'Đang xếp mới nhất trước. Bấm để xếp cũ nhất trước'}
          aria-label={oldestFirst ? 'Mã, cũ nhất trước. Bấm để xếp mới nhất trước' : 'Mã, mới nhất trước. Bấm để xếp cũ nhất trước'}
        >
          Mã {oldestFirst ? <ArrowUp size={13} aria-hidden /> : <ArrowDown size={13} aria-hidden />}
        </button>
      ),
      width: '148px',
      cell: (r) => (
        <div className="whitespace-nowrap">
          <button
            type="button"
            onClick={() => setDetailRequest(r)}
            className="num font-semibold text-primary hover:underline"
          >
            {r.code}
          </button>
          <div className="mt-0.5 font-mono text-micro text-ink-faint">{dateTimeFull(r.receivedAt)}</div>
        </div>
      ),
    },
    {
      key: 'customer',
      header: 'Khách hàng',
      width: '165px',
      cell: (r) => (
        <div className="min-w-0">
          <div className="font-medium text-ink">{r.customerName ?? '—'}</div>
          <div className="mt-0.5 flex flex-wrap items-center gap-1">
            {r.contactPhone && <span className="font-mono text-micro text-ink-muted">{r.contactPhone}</span>}
            <ChannelBadge channel={r.channel} />
          </div>
        </div>
      ),
    },
    {
      key: 'summary',
      header: 'Nội dung yêu cầu',
      cell: (r) => <RequestSummaryCell row={r} />,
    },
    {
      key: 'feasibility',
      header: 'Đáp ứng & Giao',
      width: '126px',
      hideOnMobile: true,
      cell: (r) => (
        <div className="flex flex-col gap-0.5">
          {r.status === 'rejected' || r.feasible === false ? (
            <span className="inline-flex items-center gap-1 whitespace-nowrap text-small font-medium text-red-fg">
              <XCircle size={13} aria-hidden />
              Không đáp ứng
            </span>
          ) : r.feasible === true ? (
            <span className="inline-flex items-center gap-1 whitespace-nowrap text-small font-medium text-green-fg">
              <CheckCircle2 size={13} aria-hidden />
              Đáp ứng được
            </span>
          ) : (
            <span className="inline-flex items-center gap-1 whitespace-nowrap text-small text-ink-faint">
              <Clock size={13} aria-hidden />
              Chưa đánh giá
            </span>
          )}
          <NeededDateHint neededDate={r.neededDate} status={r.status} />
        </div>
      ),
    },
    {
      key: 'handler',
      header: 'Phụ trách',
      width: '124px',
      hideOnMobile: true,
      cell: (r) =>
        r.handlerName ? (
          <span className="text-small text-ink">{r.handlerName}</span>
        ) : (
          <span className="text-small italic text-ink-faint">Chưa phân công</span>
        ),
    },
    {
      key: 'status',
      header: 'Trạng thái',
      width: '104px',
      cell: (r) => (
        <div className="flex flex-col items-start gap-1">
          <StatusChip meta={requestStatusMeta} value={r.status} />
          {r.status === 'rejected' && r.rejectReason && (
            <button
              type="button"
              onClick={() => setViewingReject(r)}
              className="text-micro font-medium text-red-fg underline-offset-2 hover:underline"
            >
              Xem lý do
            </button>
          )}
          {r.status === 'ordered' && r.orderCode && (
            <Link
              to={`/orders?q=${encodeURIComponent(r.orderCode)}`}
              className="font-mono text-micro font-medium text-primary hover:underline"
            >
              {r.orderCode}
            </Link>
          )}
        </div>
      ),
    },
    {
      key: 'actions',
      header: 'Thao tác',
      align: 'right',
      width: '146px',
      cell: (r) => {
        const canAct = r.status === 'new' || r.status === 'quoting';
        if (!canAct) {
          return <span className="text-micro text-ink-faint">—</span>;
        }
        return (
          <div className="flex items-center justify-end gap-1 whitespace-nowrap">
            <Button
              variant="secondary"
              className="h-7 px-2 text-small"
              title="Đánh giá khả năng đáp ứng"
              icon={<CheckCircle2 size={13} />}
              onClick={() => setFeasibilityId(r.id)}
            >
              Đáp ứng
            </Button>
            <LinkButton
              to={quoteNewPath(r)}
              variant="primary"
              className="h-7 px-2 text-small"
              icon={<FileText size={13} />}
            >
              Báo giá
            </LinkButton>
          </div>
        );
      },
    },
  ];

  return (
    <>
      <PageHeader
        title="Yêu cầu khách hàng"
        subtitle="Tiếp nhận và đánh giá khả năng đáp ứng từ điện thoại, Zalo, website và tại quầy"
        actions={
          <Button
            variant="primary"
            icon={<Plus size={15} />}
            onClick={() => {
              setForm(emptyForm);
              setTouched(false);
              setCreating(true);
            }}
          >
            Ghi nhận yêu cầu
          </Button>
        }
      />

      <Card flush>
        <Tabs
          label="Lọc theo trạng thái yêu cầu"
          tabs={STATUS_TABS}
          value={activeTab}
          onChange={(key) => list.setFilter('status', key === 'all' ? '' : key)}
        />

        <FilterBar
          actions={
            <div className="flex items-center gap-2">
              {data && (
                <span className="text-small text-ink-muted tabular-nums">
                  {num(data.total)} yêu cầu
                </span>
              )}
              <IconButton label="Làm mới danh sách" onClick={() => refetch()} disabled={isFetching}>
                <RefreshCw size={15} className={isFetching ? 'animate-spin' : ''} />
              </IconButton>
            </div>
          }
        >
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm mã, khách, SĐT, nội dung..." />
          <FilterSelect
            label="Kênh"
            value={list.filters.channel}
            onChange={(v) => list.setFilter('channel', v)}
          >
            {enumOptions(orderListSaleChannelLabels)}
          </FilterSelect>
          {hasActiveFilter && (
            <Button variant="ghost" icon={<RotateCcw size={13} />} onClick={list.clearFilters}>
              Xóa lọc
            </Button>
          )}
        </FilterBar>

        <DataTable
          columns={columns}
          rows={data?.items}
          rowKey={(r) => r.id}
          loading={isLoading}
          error={error}
          onRetry={refetch}
          onRowClick={(r) => setDetailRequest(r)}
          emptyText={hasActiveFilter ? 'Không có yêu cầu khớp bộ lọc hiện tại' : 'Chưa có yêu cầu nào'}
          emptyAction={
            hasActiveFilter ? (
              <Button variant="secondary" onClick={list.clearFilters}>
                Xóa bộ lọc
              </Button>
            ) : undefined
          }
        />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>

      <Modal
        open={creating}
        title="Ghi nhận yêu cầu"
        onClose={() => setCreating(false)}
        onSubmit={() => {
          setTouched(true);
          if (customerOk && summaryOk) create.mutate();
        }}
        footer={
          <>
            <Button onClick={() => setCreating(false)}>Hủy bỏ</Button>
            <Button type="submit" variant="primary" loading={create.isPending}>
              Lưu
            </Button>
          </>
        }
      >
        <div className="space-y-3">
          <Field label="Tìm khách hàng" required error={touched && !customerOk ? 'Chọn khách trên hệ thống' : undefined}>
            <CustomerSearchField
              value={form.customerId}
              onChange={(customerId) => setForm({ ...form, customerId })}
              placeholder="Tìm SĐT, tên, mã KH hoặc MST…"
            />
          </Field>

          <Field label="Kênh" required>
            <Select value={form.channel} onChange={(e) => setForm({ ...form, channel: e.target.value as SaleChannel })}>
              {enumOptions(staffSaleChannelLabels)}
            </Select>
          </Field>
          <Field label="Nội dung yêu cầu" required error={touched && !summaryOk ? 'Vui lòng nhập nội dung' : undefined}>
            <Textarea
              value={form.summary}
              onChange={(e) => setForm({ ...form, summary: e.target.value })}
              placeholder="Ví dụ: số lượng, sản phẩm, ngày nhận…"
            />
          </Field>
        </div>
      </Modal>

      <RequestDetailModal
        request={detailRequest}
        onClose={() => setDetailRequest(null)}
        onOpenFeasibility={(id) => setFeasibilityId(id)}
      />

      <RequestFeasibilityModal
        requestId={feasibilityId}
        fallbackItem={feasibilityFallback}
        onClose={() => setFeasibilityId(null)}
      />

      <Modal
        open={viewingReject !== null}
        title={viewingReject ? `Lý do từ chối · ${viewingReject.code}` : 'Lý do từ chối'}
        onClose={() => setViewingReject(null)}
        footer={
          <Button variant="primary" onClick={() => setViewingReject(null)}>
            Đóng
          </Button>
        }
      >
        <p className="whitespace-pre-wrap text-body text-ink">{viewingReject?.rejectReason?.trim() || '—'}</p>
      </Modal>
    </>
  );
}
