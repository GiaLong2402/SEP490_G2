import { useQuery } from '@tanstack/react-query';
import { ArrowRightCircle, Pencil, Send } from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useRequest } from '@/features/requests';
import { api } from '@/shared/api/client';
import { useAction } from '@/shared/api/useAction';
import { priceBasisMeta, quoteStatusMeta, saleChannelLabels } from '@/shared/domain/enums';
import { date, money, num } from '@/shared/lib/format';
import { Button, Card, DataTable, ErrorState, InfoList, LinkButton, PageHeader, PageLoading, StatusChip, type Column } from '@/shared/ui';
import { quotesApi } from '../api';
import { useQuote } from '../hooks';
import type { QuoteLineView, QuoteStatus } from '../types';

type PolicySettings = {
  alwaysFreeShipMaxKm: number;
  busHandoffKm: number;
  maxDeliveryKm: number;
  depositPercent: number;
  depositPaymentHours: number;
};

const POLICY_FALLBACK: PolicySettings = {
  alwaysFreeShipMaxKm: 3,
  busHandoffKm: 30,
  maxDeliveryKm: 150,
  depositPercent: 30,
  depositPaymentHours: 24,
};

export default function QuoteDetailPage() {
  const id = Number(useParams().id);
  const navigate = useNavigate();
  const { data: quote, isLoading, error, refetch } = useQuote(id);
  const requestQuery = useRequest(quote?.requestId);
  const policyQ = useQuery({
    queryKey: ['storefront-policy-settings'],
    queryFn: () => api.get<PolicySettings>('/storefront/policy-settings'),
    staleTime: 60_000,
  });
  const policy = { ...POLICY_FALLBACK, ...(policyQ.data ?? {}) };
  const setStatus = useAction(
    async (status: QuoteStatus) => {
      await quotesApi.setStatus(id, status);
      return status;
    },
    {
      success: (status) =>
        status === 'sent' ? 'Đã gửi báo giá — khách thấy trên chuông portal' : 'Đã cập nhật báo giá',
    },
  );
  const convert = useAction(() => quotesApi.convert(id), { success: (r) => `Đã tạo đơn ${r.orderCode}`, onDone: (r) => navigate(`/orders/${r.orderId}`) });
  /** Khách đồng ý = chốt báo giá + tạo đơn (PayOS / cọc) — một bước như portal accept. */
  const acceptAndConvert = useAction(
    async () => {
      await quotesApi.setStatus(id, 'approved');
      return quotesApi.convert(id);
    },
    {
      success: (r) => `Khách đồng ý — đã tạo đơn ${r.orderCode}`,
      onDone: (r) => navigate(`/orders/${r.orderId}`),
    },
  );

  if (isLoading) return <PageLoading />;
  if (error || !quote) return <ErrorState error={error} onRetry={refetch} />;

  const tierSavings = quote.lines.reduce((sum, l) => {
    if (l.priceBasis !== 'tier' || l.listUnitPrice == null) return sum;
    const listLine = Number(l.listUnitPrice) * Number(l.qtyKhay);
    return sum + Math.max(0, listLine - Number(l.lineTotal));
  }, 0);

  const columns: Column<QuoteLineView>[] = [
    { key: 'product', header: 'Sản phẩm', cell: (l) => <div><div className="font-medium">{l.productName}</div><div className="num text-ink-faint">{l.sku} · {l.packLabel}</div></div> },
    {
      key: 'qty',
      header: 'Số lượng',
      align: 'right',
      cell: (l) => <span className="num whitespace-nowrap">{num(l.qtyKhay ?? l.qty)} khay</span>,
    },
    {
      key: 'price',
      header: 'Đơn giá',
      align: 'right',
      cell: (l) => (
        <div className="text-right">
          {l.priceBasis === 'tier' && l.listUnitPrice != null && Number(l.listUnitPrice) > Number(l.unitPrice) && (
            <div className="text-small text-ink-faint line-through tabular-nums">{money(l.listUnitPrice)}</div>
          )}
          <span className="num">{money(l.unitPrice)}</span>
        </div>
      ),
    },
    {
      key: 'basis',
      header: 'Nguồn giá',
      cell: (l) => (
        <div className="flex flex-col items-start gap-0.5">
          <StatusChip meta={priceBasisMeta} value={l.priceBasis} />
          {l.priceBasis === 'tier' && l.discountPercent != null && Number(l.discountPercent) > 0 && (
            <span className="text-small font-medium text-blue-fg">−{Number(l.discountPercent)}%</span>
          )}
        </div>
      ),
    },
    { key: 'total', header: 'Thành tiền', align: 'right', cell: (l) => <span className="num font-medium">{money(l.lineTotal)}</span> },
  ];

  return (
    <>
      <PageHeader
        breadcrumb={<><Link to="/quotes" className="hover:underline">Báo giá</Link> / {quote.code}</>}
        title={<span className="flex items-center gap-2"><span className="font-mono">{quote.code}</span><StatusChip meta={quoteStatusMeta} value={quote.status} /></span>}
        actions={
          <>
            {quote.status === 'draft' && (
              <>
                <LinkButton to={`/quotes/${quote.id}/edit`} icon={<Pencil size={14} />}>Sửa nháp</LinkButton>
                <Button variant="primary" icon={<Send size={14} />} loading={setStatus.isPending} onClick={() => setStatus.mutate('sent')}>Gửi báo giá cho khách</Button>
              </>
            )}
            {quote.status === 'sent' && (
              <>
                <Button variant="danger" loading={setStatus.isPending} onClick={() => setStatus.mutate('rejected')}>Khách từ chối</Button>
                <Button
                  variant="primary"
                  icon={<ArrowRightCircle size={14} />}
                  loading={acceptAndConvert.isPending}
                  onClick={() => acceptAndConvert.mutate()}
                >
                  Khách đồng ý
                </Button>
              </>
            )}
            {quote.status === 'approved' && !quote.convertedOrderId && (
              <Button variant="primary" icon={<ArrowRightCircle size={14} />} loading={convert.isPending} onClick={() => convert.mutate()}>
                Chuyển thành đơn
              </Button>
            )}
          </>
        }
      />
      <div className="grid items-start gap-4 lg:grid-cols-[1fr_300px]">
        <div className="min-w-0 space-y-4">
          {requestQuery.data && (
            <Card title="Nội dung yêu cầu">
              <div className="space-y-2">
                <div className="flex flex-wrap items-center gap-2 text-small">
                  <span className="font-mono font-semibold">{requestQuery.data.code}</span>
                  <span className="text-ink-muted">{saleChannelLabels[requestQuery.data.channel]}</span>
                </div>
                <p className="whitespace-pre-wrap text-body">{requestQuery.data.summary?.trim() || '—'}</p>
              </div>
            </Card>
          )}
          <Card title="Dòng hàng" flush>
            <DataTable
              columns={columns}
              rows={quote.lines}
              rowKey={(l) => l.id}
              footer={
                <tr className="border-t border-line text-h2">
                  <td colSpan={6} className="px-3 py-2 text-right">
                    {tierSavings > 0 && (
                      <div className="mb-1 text-small font-normal text-ink-muted">
                        Đã giảm bậc số lượng: <span className="tabular-nums text-blue-fg">−{money(tierSavings)}</span>
                      </div>
                    )}
                    <span className="mr-3">Tổng cộng</span>
                    <span className="tabular-nums">{money(quote.total)}</span>
                  </td>
                </tr>
              }
            />
          </Card>
          <Card title="Điều kiện đặt cọc & giao hàng">
            <p className="mb-2 text-small text-ink-muted">
              Nội dung khách thấy trên portal khi đơn thuộc nhánh cọc (thiếu hàng / đơn lớn). Cọc mặc định{' '}
              <strong className="text-ink">{policy.depositPercent}%</strong>, hạn nộp khoảng{' '}
              <strong className="text-ink">{policy.depositPaymentHours} giờ</strong>.
              Chi tiết công khai trên web khách: đường dẫn <code className="text-ink">/chinh-sach</code>{' '}
              (mục Đặt cọc, Giao hàng, Hủy đơn) — lấy từ Cài đặt giao hàng / cấu hình cọc.
            </p>
            {requestQuery.data?.shipping?.distanceKm != null && (
              <div className="mb-3 rounded-md border border-green-200 bg-green-50 px-3 py-2.5 text-small">
                {requestQuery.data.shipping.addressText && (
                  <div className="mb-1 flex flex-wrap items-baseline justify-between gap-2">
                    <span className="text-ink-muted">Tính theo địa chỉ</span>
                    <span className="text-right text-ink">{requestQuery.data.shipping.addressText}</span>
                  </div>
                )}
                {requestQuery.data.shipping.addressBasis === 'DEFAULT' && (
                  <p className="mb-1 text-micro text-amber-fg">
                    ⚠ Không khớp địa chỉ khách ghi — đang tạm tính theo địa chỉ mặc định.
                  </p>
                )}
                <div className="flex flex-wrap items-baseline justify-between gap-2">
                  <span className="text-ink-muted">Khoảng cách giao</span>
                  <span className="font-semibold tabular-nums text-ink">
                    {num(requestQuery.data.shipping.distanceKm)} km
                    {requestQuery.data.shipping.distanceEstimated ? ' (ước tính)' : ''}
                  </span>
                </div>
                <div className="mt-1 flex flex-wrap items-baseline justify-between gap-2">
                  <span className="text-ink-muted">
                    {requestQuery.data.shipping.customerPaysCarrier || requestQuery.data.shipping.handler === 'bus'
                      ? 'Cước nhà xe tham chiếu'
                      : 'Phí ship cửa hàng'}
                  </span>
                  <span className="font-semibold tabular-nums text-ink">
                    {requestQuery.data.shipping.waived &&
                    !(requestQuery.data.shipping.customerPaysCarrier || requestQuery.data.shipping.handler === 'bus')
                      ? `${money(0)} (miễn phí)`
                      : money(
                          requestQuery.data.shipping.customerPaysCarrier || requestQuery.data.shipping.handler === 'bus'
                            ? requestQuery.data.shipping.feeBeforeWaiver
                            : requestQuery.data.shipping.fee,
                        )}
                    {(requestQuery.data.shipping.customerPaysCarrier || requestQuery.data.shipping.handler === 'bus') && (
                      <span className="ml-1 text-micro font-normal text-ink-muted">(trả nhà xe ngoài)</span>
                    )}
                  </span>
                </div>
                {requestQuery.data.shipping.notice && (
                  <p className="mt-1.5 text-micro text-ink-muted">{requestQuery.data.shipping.notice}</p>
                )}
              </div>
            )}
            <ul className="mb-2 list-disc space-y-1 pl-5 text-small text-ink">
              <li>
                ≤ {policy.alwaysFreeShipMaxKm} km (freeship): cọc {policy.depositPercent}% tiền hàng.
              </li>
              <li>
                {policy.alwaysFreeShipMaxKm}–{policy.busHandoffKm} km: phí ship cửa hàng tính vào đơn; cọc{' '}
                {policy.depositPercent}% (tiền hàng + phí ship cửa hàng).
              </li>
              <li>
                Trên {policy.busHandoffKm} km (≤ {policy.maxDeliveryKm} km): báo giá ship nhà xe — khách trả nhà xe;
                cọc {policy.depositPercent}% chỉ tiền hàng.
              </li>
              <li>Trên {policy.maxDeliveryKm} km: không giao.</li>
              <li>
                Hủy trước cọc: không mất tiền (theo trạng thái). Đã cọc mà hủy theo yêu cầu khách: mất toàn bộ tiền
                cọc.
              </li>
            </ul>
            <p className="mb-0 text-small text-ink-muted">
              Bảng phí / cước theo km xem chi tiết ở chính sách trên web khách (
              <code className="text-ink">/chinh-sach</code>, mục Giao hàng).
            </p>

          </Card>
        </div>
        <Card title="Thông tin">
          <InfoList
            items={[
              ['Khách hàng', <Link to={`/customers/${quote.customerId}`} className="text-primary hover:underline">{quote.customerName}</Link>],
              ['Ngày lập', date(quote.createdAt)],
              ['Hiệu lực đến', date(quote.validUntil)],
              ['Người lập', quote.creatorName],
              ['Yêu cầu', quote.requestCode],
              ['Đơn hàng', quote.convertedOrderId ? <Link to={`/orders/${quote.convertedOrderId}`} className="text-primary hover:underline">{quote.convertedOrderCode}</Link> : null],
            ]}
          />
          {quote.note && <p className="mt-3 border-t border-line pt-3 text-ink-muted">{quote.note}</p>}
        </Card>
      </div>
    </>
  );
}
