import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { CustomerSearchField, useCustomerOptions } from '@/features/customers';
import { LineItemsEditor, isCompleteLine, newLine, roundToThousand, toPricingLines, usePricing, type EditableLine } from '@/features/pricing';
import { useVariantOptions } from '@/features/products';
import { useRequest } from '@/features/requests';
import { useAction } from '@/shared/api/useAction';
import { requestStatusMeta, saleChannelLabels, sellUnitLabels } from '@/shared/domain/enums';
import { date, dateTime, money, num, todayISO } from '@/shared/lib/format';
import { Alert, Button, Card, Chip, Field, Input, PageHeader, PageLoading, Select, StatusChip, Textarea } from '@/shared/ui';
import { quotesApi } from '../api';
import { useQuote } from '../hooks';

export default function QuoteFormPage() {
  const navigate = useNavigate();
  const { id: routeId } = useParams();
  const editId = routeId ? Number(routeId) : null;
  const isEdit = editId != null && Number.isFinite(editId);
  const [params] = useSearchParams();
  const customers = useCustomerOptions();
  const variants = useVariantOptions();

  const quoteQuery = useQuote(isEdit ? editId : null);
  const existing = isEdit ? quoteQuery.data : undefined;

  const requestIdFromQuery = params.get('requestId') ? Number(params.get('requestId')) : null;
  const requestId = existing?.requestId ?? requestIdFromQuery;
  const [customerId, setCustomerId] = useState<number | null>(params.get('customerId') ? Number(params.get('customerId')) : null);
  const [validUntil, setValidUntil] = useState(() => todayISO(7));
  const [note, setNote] = useState('');
  const [lines, setLines] = useState<EditableLine[]>([newLine()]);
  const [touched, setTouched] = useState(false);
  const prefilledRef = useRef(false);
  const customerFromRequestRef = useRef(false);
  const editLoadedRef = useRef(false);

  const requestQuery = useRequest(requestId);
  const request = requestQuery.data;
  const walkInRequest = request != null && request.customerId == null;

  useEffect(() => {
    if (!isEdit || !existing || editLoadedRef.current) return;
    if (existing.status !== 'draft') {
      navigate(`/quotes/${existing.id}`, { replace: true });
      return;
    }
    editLoadedRef.current = true;
    prefilledRef.current = true;
    customerFromRequestRef.current = true;
    setCustomerId(existing.customerId);
    setValidUntil(existing.validUntil ?? todayISO(7));
    setNote(existing.note ?? '');
    setLines(
      existing.lines.length > 0
        ? existing.lines.map((l) => {
            const row = newLine(l.variantId, String(l.qty));
            row.unit = l.unit;
            row.manualPrice = String(l.unitPrice);
            return row;
          })
        : [newLine()],
    );
  }, [isEdit, existing, navigate]);

  useEffect(() => {
    if (isEdit || !request || customerFromRequestRef.current || customerId != null) return;
    if (request.customerId != null) {
      customerFromRequestRef.current = true;
      setCustomerId(request.customerId);
    }
  }, [isEdit, request, customerId]);

  useEffect(() => {
    if (isEdit || !request || prefilledRef.current) return;
    const reqLines = request.lines ?? [];
    if (reqLines.length === 0) return;
    prefilledRef.current = true;
    const lockPack = request.channel === 'web';
    setLines(
      reqLines.map((l) => {
        const row = newLine(l.variantId, String(l.fulfillableQty ?? l.qty));
        row.unit = lockPack ? 'pack' : l.unit;
        row.manualPrice = '';
        return row;
      }),
    );
  }, [isEdit, request]);

  /** Yêu cầu từ portal web: không thêm dòng, đơn vị khay, giá hệ thống không sửa tay. */
  const webRequestQuote = request?.channel === 'web';
  const webNormalizedRef = useRef(false);

  useEffect(() => {
    if (!webRequestQuote || webNormalizedRef.current) return;
    webNormalizedRef.current = true;
    setLines((prev) => prev.map((l) => ({ ...l, unit: 'pack' as const, manualPrice: '' })));
  }, [webRequestQuote]);

  const editorLines = useMemo(
    () => (webRequestQuote ? lines.map((l) => ({ ...l, unit: 'pack' as const, manualPrice: '' })) : lines),
    [lines, webRequestQuote],
  );
  const pricing = usePricing({ customerId, lines: toPricingLines(editorLines.filter(isCompleteLine)) });
  const linesValid = editorLines.every(isCompleteLine);

  /** Báo giá web: chốt đơn giá đã làm tròn 1000 ₫ để lưu đúng số hiện trên form. */
  const saveLines = useMemo(() => {
    const complete = editorLines.filter(isCompleteLine);
    if (!webRequestQuote) return toPricingLines(complete);
    return complete.map((l) => {
      const hit = pricing.data?.lines.find(
        (p) => p.variantId === l.variantId && p.unit === l.unit && p.qty === Number(l.qty),
      );
      const rounded = hit != null ? roundToThousand(hit.unitPrice) : null;
      return {
        variantId: l.variantId,
        unit: 'pack' as const,
        qty: Number(l.qty),
        manualPrice: rounded,
      };
    });
  }, [editorLines, webRequestQuote, pricing.data?.lines]);

  const displayTotal = useMemo(() => {
    if (!webRequestQuote || !pricing.data?.lines.length) return pricing.data?.total ?? 0;
    return pricing.data.lines.reduce((s, p) => s + roundToThousand(p.unitPrice) * p.qtyKhay, 0);
  }, [webRequestQuote, pricing.data]);

  const save = useAction(
    () => {
      const body = {
        customerId: customerId!,
        requestId: requestId ?? null,
        validUntil: validUntil || null,
        note: note.trim() || null,
        lines: saveLines,
      };
      return isEdit ? quotesApi.update(editId!, body) : quotesApi.create(body);
    },
    {
      success: (q) => (isEdit ? `Đã cập nhật báo giá ${q.code}` : `Đã lập báo giá ${q.code}`),
      onDone: (q) => navigate(`/quotes/${q.id}`),
    },
  );

  if (isEdit && quoteQuery.isLoading) return <PageLoading />;

  return (
    <>
      <PageHeader
        breadcrumb={
          <>
            <Link to="/quotes" className="hover:underline">Báo giá</Link>
            {isEdit && existing ? (
              <> / <Link to={`/quotes/${existing.id}`} className="hover:underline font-mono">{existing.code}</Link> / Sửa</>
            ) : (
              <> / Lập báo giá</>
            )}
          </>
        }
        title={isEdit ? `Sửa báo giá${existing ? ` ${existing.code}` : ''}` : 'Lập báo giá'}
      />
      <div className="space-y-4">
        {requestId != null && (
          <Card title="Nội dung yêu cầu khách hàng">
            {requestQuery.isLoading && <p className="text-ink-muted">Đang tải yêu cầu…</p>}
            {requestQuery.error && (
              <Alert tone="danger" title="Không tải được yêu cầu">
                {requestQuery.error.message}
              </Alert>
            )}
            {request && (
              <div className="space-y-3">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-mono font-semibold">{request.code}</span>
                  <StatusChip meta={requestStatusMeta} value={request.status} />
                  <Chip tone="neutral">{saleChannelLabels[request.channel]}</Chip>
                </div>
                <p className="whitespace-pre-wrap text-body text-ink">{request.summary?.trim() || '—'}</p>
                {(request.lines?.length ?? 0) > 0 && (
                  <ul className="space-y-1 text-small text-ink-muted">
                    {request.lines!.map((l) => (
                      <li key={l.id}>
                        {l.productName ?? l.sku}
                        {l.packLabel ? ` · ${l.packLabel}` : ''} × {num(l.qty)} {sellUnitLabels[l.unit] ?? l.unit}
                        {l.fulfillableQty != null ? ` (đáp ứng ${num(l.fulfillableQty)})` : ''}
                      </li>
                    ))}
                  </ul>
                )}
                <dl className="grid gap-2 text-small text-ink-muted sm:grid-cols-2">
                  <div>
                    <dt className="text-ink-faint">Khách</dt>
                    <dd className="font-medium text-ink">{request.customerName ?? '—'}</dd>
                  </div>
                  <div>
                    <dt className="text-ink-faint">Tiếp nhận</dt>
                    <dd>{dateTime(request.receivedAt)}</dd>
                  </div>
                  <div>
                    <dt className="text-ink-faint">Khả thi</dt>
                    <dd>
                      {request.feasible == null
                        ? 'Chưa đánh giá'
                        : request.feasible
                          ? `Có${request.fulfillableQty != null ? ` · ${num(request.fulfillableQty)} khay` : ''}`
                          : 'Không'}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-ink-faint">Ngày dự kiến</dt>
                    <dd>{request.expectedDate ? date(request.expectedDate) : '—'}</dd>
                  </div>
                </dl>
                {request.note && <p className="border-t border-line pt-3 text-small text-ink-muted">{request.note}</p>}
              </div>
            )}
          </Card>
        )}

        <Card title="Thông tin chung">
          <div className="grid gap-3 md:grid-cols-3">
            <Field
              label="Khách hàng"
              required
              error={touched && !customerId ? 'Vui lòng chọn khách trên hệ thống' : undefined}
            >
              {walkInRequest || (!customerId && requestId != null) ? (
                <div className="space-y-1.5">
                  {walkInRequest && (
                    <p className="text-small text-ink-muted">
                      Yêu cầu khách vãng lai
                      {request?.customerName ? ` · ${request.customerName}` : ''}
                      {request?.contactPhone ? ` · ${request.contactPhone}` : ''}
                      . Chọn hoặc tìm khách trên hệ thống để lập báo giá.
                    </p>
                  )}
                  <CustomerSearchField
                    value={customerId}
                    onChange={setCustomerId}
                    placeholder="Tìm SĐT, tên, mã KH hoặc MST…"
                  />
                </div>
              ) : (
                <Select
                  value={customerId ?? ''}
                  disabled={isEdit && !!existing?.requestId}
                  onChange={(e) => setCustomerId(e.target.value ? Number(e.target.value) : null)}
                >
                  <option value="">Chọn khách hàng...</option>
                  {customers.data?.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.name} ({c.code})
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            <Field label="Hiệu lực đến"><Input type="date" min={todayISO()} value={validUntil} onChange={(e) => setValidUntil(e.target.value)} /></Field>
            <Field label="Ghi chú"><Textarea rows={1} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
          </div>
        </Card>
        <Card title="Dòng hàng" flush>
          <LineItemsEditor
            lines={editorLines}
            onChange={setLines}
            variants={variants.data ?? []}
            priced={pricing.data?.lines}
            showStock={false}
            allowAddLine={!webRequestQuote}
            allowRemoveLine={!webRequestQuote}
            priceEditable={!webRequestQuote}
            qtyEditable={!webRequestQuote}
            unitLockedToPack={webRequestQuote}
            roundPriceToThousand={webRequestQuote}
          />
          {touched && !linesValid && <p className="px-3 pb-3 text-small text-red-fg">Mỗi dòng cần chọn sản phẩm và số lượng là số nguyên dương.</p>}
        </Card>
        <div className="flex items-center justify-end gap-4">
          <span className="text-h2">Tổng cộng: <span className="tabular-nums">{money(displayTotal)}</span></span>
          <Button
            variant="primary"
            loading={save.isPending}
            onClick={() => {
              setTouched(true);
              if (!customerId || !linesValid) return;
              if (webRequestQuote && saveLines.some((l) => l.manualPrice == null)) return;
              save.mutate();
            }}
          >
            {isEdit ? 'Lưu thay đổi' : 'Lưu báo giá'}
          </Button>
        </div>
      </div>
    </>
  );
}
