import { Calendar, CheckCircle2, FileText, MapPin, Package, Phone, User, XCircle } from 'lucide-react';
import { Link } from 'react-router-dom';
import { requestStatusMeta, saleChannelLabels, sellUnitLabels } from '@/shared/domain/enums';
import { date, dateTimeFull, num } from '@/shared/lib/format';
import { Alert, Button, Chip, LinkButton, Modal, StatusChip } from '@/shared/ui';
import { useRequest } from '../hooks';
import type { RequestListItem } from '../types';
import { quoteNewPath, requestProductLabel, requestShipAddress, requestTrayQty, summaryDetailBody, summaryNotePart } from '../utils';

interface RequestDetailModalProps {
  request: RequestListItem | null;
  onClose: () => void;
  onOpenFeasibility: (id: number) => void;
}

export function RequestDetailModal({ request, onClose, onOpenFeasibility }: RequestDetailModalProps) {
  const detailQuery = useRequest(request?.id ?? null);
  const item = detailQuery.data ?? request;

  const canAct = item ? item.status === 'new' || item.status === 'quoting' : false;
  const productLabel = item ? requestProductLabel(item) : null;
  const trayQty = item ? requestTrayQty(item) : null;
  const address = item ? requestShipAddress(item, []) : null;
  const summaryNote = item ? summaryNotePart(item.summary) : null;
  const hasStructuredHeader = Boolean(item && ((item.lines?.length ?? 0) > 0 || trayQty != null));
  const detailBody = item ? summaryDetailBody(item.summary, hasStructuredHeader) : null;

  return (
    <Modal
      open={request !== null}
      width="lg"
      title={
        item ? (
          <div className="flex flex-wrap items-center gap-2">
            <span>Chi tiết yêu cầu</span>
            <span className="rounded bg-rowalt px-2 py-0.5 font-mono text-body font-semibold text-primary">
              {item.code}
            </span>
          </div>
        ) : (
          'Chi tiết yêu cầu'
        )
      }
      onClose={onClose}
      footer={
        item && (
          <div className="flex w-full flex-wrap items-center justify-between gap-2">
            <div>
              {item.orderCode && (
                <LinkButton to={`/orders?q=${encodeURIComponent(item.orderCode)}`} variant="secondary" onClick={onClose}>
                  Xem đơn {item.orderCode}
                </LinkButton>
              )}
            </div>
            <div className="flex items-center gap-2">
              <Button onClick={onClose}>Đóng</Button>
              {canAct && (
                <>
                  <Button
                    variant="secondary"
                    icon={<CheckCircle2 size={14} />}
                    onClick={() => {
                      onClose();
                      onOpenFeasibility(item.id);
                    }}
                  >
                    Đánh giá đáp ứng
                  </Button>
                  <LinkButton to={quoteNewPath(item)} variant="primary" icon={<FileText size={14} />} onClick={onClose}>
                    Lập báo giá
                  </LinkButton>
                </>
              )}
            </div>
          </div>
        )
      }
    >
      {item && (
        <div className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-line bg-canvas px-3 py-2.5">
            <div className="flex flex-wrap items-center gap-2">
              <StatusChip meta={requestStatusMeta} value={item.status} />
              <Chip tone="neutral">{saleChannelLabels[item.channel]}</Chip>
              {item.feasible === true && item.status !== 'rejected' && (
                <Chip tone="green">Đáp ứng được</Chip>
              )}
              {(item.feasible === false || item.status === 'rejected') && (
                <Chip tone="red">Không đáp ứng</Chip>
              )}
            </div>
            <span className="text-small text-ink-muted">
              Tiếp nhận: <strong className="font-mono font-medium text-ink">{dateTimeFull(item.receivedAt)}</strong>
            </span>
          </div>

          {item.status === 'rejected' && item.rejectReason && (
            <Alert tone="danger" title="Lý do từ chối">
              {item.rejectReason}
            </Alert>
          )}

          <div className="grid gap-3 sm:grid-cols-2">
            <div className="rounded-md border border-line bg-card p-3">
              <div className="mb-2 flex items-center gap-1.5 text-micro font-semibold uppercase tracking-wide text-ink-faint">
                <User size={13} aria-hidden />
                Khách hàng & liên hệ
              </div>
              <dl className="space-y-1.5 text-small">
                <div className="flex items-baseline justify-between gap-3">
                  <dt className="text-ink-muted">Khách hàng</dt>
                  <dd className="text-right font-semibold text-ink">
                    {item.customerId ? (
                      <Link to={`/customers/${item.customerId}`} className="text-primary hover:underline" onClick={onClose}>
                        {item.customerName ?? '—'}
                      </Link>
                    ) : (
                      item.customerName ?? '—'
                    )}
                  </dd>
                </div>
                <div className="flex items-baseline justify-between gap-3">
                  <dt className="flex items-center gap-1 text-ink-muted">
                    <Phone size={12} aria-hidden /> SĐT
                  </dt>
                  <dd className="font-mono text-ink">{item.contactPhone ?? '—'}</dd>
                </div>
                <div className="pt-1">
                  <dt className="mb-0.5 flex items-center gap-1 text-ink-muted">
                    <MapPin size={12} aria-hidden /> Địa chỉ nhận
                  </dt>
                  <dd className="text-ink">{address ?? '—'}</dd>
                </div>
              </dl>
            </div>

            <div className="rounded-md border border-line bg-card p-3">
              <div className="mb-2 flex items-center gap-1.5 text-micro font-semibold uppercase tracking-wide text-ink-faint">
                <Calendar size={13} aria-hidden />
                Tiến độ & đáp ứng
              </div>
              <dl className="space-y-1.5 text-small">
                <div className="flex items-baseline justify-between gap-3">
                  <dt className="text-ink-muted">Ngày cần giao</dt>
                  <dd className="font-medium text-ink">{item.neededDate ? date(item.neededDate) : '—'}</dd>
                </div>
                <div className="flex items-baseline justify-between gap-3">
                  <dt className="text-ink-muted">Dự kiến giao</dt>
                  <dd className="font-medium text-ink">{item.expectedDate ? date(item.expectedDate) : '—'}</dd>
                </div>
                <div className="flex items-baseline justify-between gap-3">
                  <dt className="text-ink-muted">Phụ trách</dt>
                  <dd className="text-ink">{item.handlerName ?? 'Chưa phân công'}</dd>
                </div>
                <div className="flex items-baseline justify-between gap-3">
                  <dt className="text-ink-muted">Khả năng đáp ứng</dt>
                  <dd className="flex items-center gap-1 font-medium">
                    {item.status === 'rejected' || item.feasible === false ? (
                      <span className="inline-flex items-center gap-1 text-red-fg">
                        <XCircle size={13} aria-hidden /> Không
                      </span>
                    ) : item.feasible === true ? (
                      <span className="inline-flex items-center gap-1 text-green-fg">
                        <CheckCircle2 size={13} aria-hidden /> Có
                      </span>
                    ) : (
                      <span className="text-ink-faint">Chưa đánh giá</span>
                    )}
                  </dd>
                </div>
                {item.orderCode && (
                  <div className="flex items-baseline justify-between gap-3">
                    <dt className="text-ink-muted">Đơn đã lên</dt>
                    <dd className="font-mono font-semibold text-primary">{item.orderCode}</dd>
                  </div>
                )}
              </dl>
            </div>
          </div>

          <div className="rounded-md border border-line bg-card p-3">
            <div className="mb-2 flex items-center justify-between gap-2">
              <div className="flex items-center gap-1.5 text-micro font-semibold uppercase tracking-wide text-ink-faint">
                <Package size={13} aria-hidden />
                Nội dung yêu cầu
              </div>
              {trayQty != null && (
                <span className="rounded-full bg-primary-soft px-2.5 py-0.5 font-mono text-small font-semibold text-primary">
                  {num(trayQty)} khay
                </span>
              )}
            </div>
            {productLabel && (hasStructuredHeader || productLabel !== item.summary) && (
              <div className="mb-1.5 text-body font-semibold text-ink">{productLabel}</div>
            )}
            {detailBody ? (
              <p className="whitespace-pre-wrap text-body text-ink-muted">{detailBody}</p>
            ) : (
              !productLabel && <p className="text-body text-ink-muted">—</p>
            )}
            {(item.note || summaryNote) && (
              <div className="mt-2.5 border-t border-line pt-2 text-small">
                <span className="font-medium text-ink-muted">Ghi chú: </span>
                <span className="text-ink">{item.note ?? summaryNote}</span>
              </div>
            )}
          </div>

          {item.lines && item.lines.length > 0 && (
            <div className="overflow-hidden rounded-md border border-line">
              <table className="w-full border-collapse text-small">
                <thead>
                  <tr className="bg-thead text-left text-micro font-semibold uppercase tracking-wide text-ink-muted">
                    <th className="px-3 py-2">Sản phẩm</th>
                    <th className="px-3 py-2">ĐVT</th>
                    <th className="px-3 py-2 text-right">SL yêu cầu</th>
                    <th className="px-3 py-2 text-right">Quy đổi (khay)</th>
                  </tr>
                </thead>
                <tbody>
                  {item.lines.map((line) => (
                    <tr key={line.id} className="border-t border-line">
                      <td className="px-3 py-2">
                        <div className="font-medium text-ink">{line.productName ?? line.sku}</div>
                        {line.packLabel && <div className="text-micro text-ink-muted">{line.packLabel}</div>}
                      </td>
                      <td className="px-3 py-2 text-ink-muted">{sellUnitLabels[line.unit]}</td>
                      <td className="num px-3 py-2 text-right">{num(line.qty)}</td>
                      <td className="num px-3 py-2 text-right">{num(line.qtyKhay)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      )}
    </Modal>
  );
}
