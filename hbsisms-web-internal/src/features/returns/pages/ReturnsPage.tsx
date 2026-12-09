import { useEffect, useRef, useState } from 'react';
import { Plus } from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { useAuth } from '@/features/auth';
import { useAction } from '@/shared/api/useAction';
import { returnStatusMeta } from '@/shared/domain/enums';
import { date, money } from '@/shared/lib/format';
import { uploadImageToCloudinary } from '@/shared/media/cloudinaryUpload';
import { Button, Card, ConfirmDialog, DataTable, Field, FilterBar, FilterSelect, Input, Modal, PageHeader, Pagination, SearchBox, StatusChip, enumOptions, useListParams, type Column } from '@/shared/ui';
import { useToast } from '@/shared/ui/Toast';
import { returnsApi } from '../api';
import { ReturnableOrderSearchField } from '../components/ReturnableOrderSearchField';
import { useReturns } from '../hooks';
import type { ReturnListItem, ReturnStatus, ReturnableOrder } from '../types';

type ConfirmTarget = {
  id: number;
  status: ReturnStatus;
  code?: string;
  /** Phiếu nhận về từ giao thất bại — toast HOLD. */
  receiveBack?: boolean;
  /** Giá trị phiếu — hoàn đủ số này. */
  amount?: number;
};

type EvidenceTarget = {
  id: number;
  code: string;
  reason: string | null;
  amount: number;
  refundProofUrl: string | null;
};

function statusToast(status: ReturnStatus, receiveBack?: boolean) {
  switch (status) {
    case 'received':
      return receiveBack
        ? 'Đã nhận về — nhả HOLD (nếu còn) hoặc cộng tồn về vị trí đã xuất. F5 Tồn kho.'
        : 'Đã nhận hàng — cộng tồn về vị trí đã xuất. F5 Tồn kho.';
    case 'discarded':
      return receiveBack
        ? 'Đã bỏ hàng — trừ HOLD (không cộng khả dụng). Không nhập bán lại.'
        : 'Đã bỏ hàng — không nhập tồn (hàng đã xuất trước đó). Có thể hoàn tiền sau.';
    case 'rejected':
      return 'Đã hủy phiếu — không thay đổi tồn kho.';
    case 'refunded':
      return 'Đã ghi nhận hoàn tiền đủ giá trị phiếu (kèm bill CK). Tồn không đổi — F5 Thanh toán.';
    default:
      return 'Đã cập nhật phiếu trả';
  }
}

export default function ReturnsPage() {
  const { can } = useAuth();
  const canRefund = can('approve');
  const toast = useToast();
  const list = useListParams(['status'] as const);
  const [params, setSearchParams] = useSearchParams();
  const presetOrder = params.get('orderId');
  const presetDelivery = params.get('deliveryId');
  const deliveryId = presetDelivery ? Number(presetDelivery) : null;
  const receiveBack = deliveryId != null && Number.isFinite(deliveryId);

  const { data, isLoading, error, refetch } = useReturns({ q: list.q, page: list.page, status: list.filters.status });
  const [open, setOpen] = useState(!!presetOrder || receiveBack);
  const [selectedOrder, setSelectedOrder] = useState<ReturnableOrder | null>(null);
  const [orderId, setOrderId] = useState<number | null>(presetOrder ? Number(presetOrder) : null);
  const [reason, setReason] = useState(receiveBack ? 'Giao thất bại — nhận hàng về' : '');
  const [quantities, setQuantities] = useState<Record<number, string>>({});
  const [touched, setTouched] = useState(false);
  const [confirm, setConfirm] = useState<ConfirmTarget | null>(null);
  const [refundProofUrl, setRefundProofUrl] = useState<string | null>(null);
  const [refundTouched, setRefundTouched] = useState(false);
  const [uploadingProof, setUploadingProof] = useState(false);
  const proofInputRef = useRef<HTMLInputElement>(null);
  const [evidence, setEvidence] = useState<EvidenceTarget | null>(null);
  const [evidenceUploading, setEvidenceUploading] = useState(false);
  const evidenceInputRef = useRef<HTMLInputElement>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [receiveLoading, setReceiveLoading] = useState(false);

  const selected = selectedOrder?.id === orderId ? selectedOrder : null;
  useEffect(() => {
    if (receiveBack) return;
    setQuantities({});
  }, [orderId, receiveBack]);

  useEffect(() => {
    if (!receiveBack) return;
    let cancelled = false;
    setLoadError(null);
    setReceiveLoading(true);
    setSelectedOrder(null);
    returnsApi
      .returnableOrders(undefined, deliveryId!)
      .then(async (rows) => {
        if (cancelled) return;
        const row = rows[0] ?? null;
        if (row) {
          setSelectedOrder(row);
          setOrderId(row.id);
          setQuantities(Object.fromEntries(row.lines.map((l) => [l.variantId, String(l.maxQty)])));
          setReason((prev) => prev.trim() || 'Giao thất bại — nhận hàng về');
          setOpen(true);
          return;
        }
        const page = await returnsApi.list({ page: 1, pageSize: 50, status: 'pending' });
        if (cancelled) return;
        const existing = page.items.find((r) => r.deliveryId === deliveryId) ?? null;
        setOpen(false);
        setSelectedOrder(null);
        setOrderId(null);
        clearQuery();
        if (existing) {
          setConfirm({ id: existing.id, status: 'received', code: existing.code, receiveBack: true });
          return;
        }
        toast.success(`Đợt giao #${deliveryId} đã nhận về xong — xem phiếu trên danh sách (Đã nhận hàng). Hoàn tiền do Chủ / Admin.`);
      })
      .catch(() => {
        if (!cancelled) {
          setLoadError('Không tải được hàng nhận về từ đợt giao thất bại.');
          setOpen(true);
        }
      })
      .finally(() => {
        if (!cancelled) setReceiveLoading(false);
      });
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- chỉ chạy lại khi đổi deliveryId
  }, [receiveBack, deliveryId]);

  const items = selected?.lines.map((l) => ({ variantId: l.variantId, qty: Number(quantities[l.variantId] ?? 0) })) ?? [];
  const qtyValid = items.some((i) => i.qty > 0) && (selected?.lines.every((l) => {
    const qty = Number(quantities[l.variantId] ?? 0);
    return Number.isInteger(qty) && qty >= 0 && qty <= l.maxQty;
  }) ?? false);
  const amount = selected?.lines.reduce((sum, l) => sum + Number(quantities[l.variantId] ?? 0) * l.unitPrice, 0) ?? 0;

  const clearQuery = () => {
    if (!presetOrder && !presetDelivery) return;
    const next = new URLSearchParams(params);
    next.delete('orderId');
    next.delete('deliveryId');
    setSearchParams(next, { replace: true });
  };

  const resetForm = () => {
    setOrderId(null);
    setSelectedOrder(null);
    setReason('');
    setQuantities({});
    setTouched(false);
    setLoadError(null);
    clearQuery();
  };

  const resetRefundForm = () => {
    setConfirm(null);
    setRefundProofUrl(null);
    setRefundTouched(false);
    setUploadingProof(false);
    if (proofInputRef.current) proofInputRef.current.value = '';
  };

  const create = useAction(
    () =>
      returnsApi.create({
        orderId: orderId!,
        deliveryId: receiveBack ? deliveryId : null,
        reason: reason.trim(),
        items,
      }),
    {
      success: (r) =>
        receiveBack
          ? `Đã tạo phiếu nhận về ${r.code} — Chờ nhận, chưa đụng tồn`
          : `Đã tạo phiếu ${r.code} — trạng thái Chờ nhận, chưa đổi tồn kho`,
      onDone: () => {
        setOpen(false);
        resetForm();
      },
    },
  );

  const setStatus = useAction(
    ({ id, status, proofUrl }: { id: number; status: ReturnStatus; proofUrl?: string | null }) =>
      returnsApi.setStatus(id, status, status === 'refunded' ? proofUrl : undefined),
    {
      success: () => statusToast(confirm?.status ?? 'received', confirm?.receiveBack),
      onDone: () => {
        resetRefundForm();
      },
    },
  );

  const openRefund = (r: ReturnListItem) => {
    setConfirm({ id: r.id, status: 'refunded', code: r.code, amount: r.amount });
    setRefundProofUrl(null);
    setRefundTouched(false);
  };

  const openEvidence = (r: ReturnListItem) => {
    setEvidence({
      id: r.id,
      code: r.code,
      reason: r.reason,
      amount: r.amount,
      refundProofUrl: r.refundProofUrl ?? null,
    });
  };

  const attachProof = useAction(
    ({ id, url }: { id: number; url: string }) => returnsApi.attachRefundProof(id, url),
    {
      success: 'Đã lưu ảnh bill minh chứng',
      onDone: () => {
        if (evidenceInputRef.current) evidenceInputRef.current.value = '';
      },
    },
  );

  async function handleEvidenceProofFile(file: File | undefined) {
    if (!file || !evidence) return;
    setEvidenceUploading(true);
    try {
      const uploaded = await uploadImageToCloudinary(file, { folder: 'refund-proofs' });
      await attachProof.mutateAsync({ id: evidence.id, url: uploaded.secureUrl });
      setEvidence((prev) => (prev ? { ...prev, refundProofUrl: uploaded.secureUrl } : prev));
    } catch (err) {
      toast.error(err);
    } finally {
      setEvidenceUploading(false);
      if (evidenceInputRef.current) evidenceInputRef.current.value = '';
    }
  }

  const askReceive = (r: ReturnListItem) => {
    setConfirm({
      id: r.id,
      status: 'received',
      code: r.code,
      receiveBack: r.deliveryId != null,
    });
  };

  async function handleProofFile(file: File | undefined) {
    if (!file) return;
    setUploadingProof(true);
    try {
      const uploaded = await uploadImageToCloudinary(file, { folder: 'refund-proofs' });
      setRefundProofUrl(uploaded.secureUrl);
    } catch (err) {
      toast.error(err);
    } finally {
      setUploadingProof(false);
      if (proofInputRef.current) proofInputRef.current.value = '';
    }
  }

  const columns: Column<ReturnListItem>[] = [
    { key: 'code', header: 'Mã', cell: (r) => <span className="num">{r.code}</span> },
    { key: 'order', header: 'Đơn hàng', cell: (r) => (r.orderId ? <Link to={`/orders/${r.orderId}`} className="num whitespace-nowrap text-primary hover:underline">{r.orderCode}</Link> : '—') },
    { key: 'customer', header: 'Khách hàng', cell: (r) => <span className="font-medium">{r.customerName ?? '—'}</span> },
    { key: 'reason', header: 'Lý do', hideOnMobile: true, cell: (r) => r.reason ?? '—' },
    {
      key: 'items',
      header: 'Hàng trả',
      hideOnMobile: true,
      cell: (r) => {
        const label = r.items.map((i) => `${i.qty} × ${i.sku}`).join(', ');
        const sku = r.items[0]?.sku;
        if ((r.status === 'received' || r.status === 'refunded') && sku) {
          return (
            <span>
              {label}{' '}
              <Link to={`/inventory?q=${encodeURIComponent(sku)}`} className="text-micro text-primary hover:underline">
                Tồn
              </Link>
            </span>
          );
        }
        return label || '—';
      },
    },
    { key: 'at', header: 'Ngày tạo', hideOnMobile: true, cell: (r) => date(r.createdAt) },
    { key: 'amount', header: 'Giá trị', align: 'right', cell: (r) => <span className="num">{money(r.amount)}</span> },
    {
      key: 'status',
      header: 'Trạng thái',
      cell: (r) => <StatusChip meta={returnStatusMeta} value={r.status} />,
    },
    {
      key: 'actions', header: '', align: 'right',
      cell: (r) => (
        <div className="flex justify-end gap-1.5">
          {r.status === 'pending' && (
            <>
              <Button variant="ghost" onClick={() => setConfirm({ id: r.id, status: 'rejected', code: r.code })}>Hủy phiếu</Button>
              <Button
                variant="ghost"
                onClick={() => setConfirm({ id: r.id, status: 'discarded', code: r.code, receiveBack: r.deliveryId != null })}
              >
                Bỏ hàng
              </Button>
              <Button onClick={() => askReceive(r)}>Nhận hàng</Button>
            </>
          )}
          {(r.status === 'received' || r.status === 'discarded') && canRefund && (
            <Button variant="primary" onClick={() => openRefund(r)}>Hoàn tiền</Button>
          )}
          {r.status === 'refunded' && (
            <Button variant="ghost" onClick={() => openEvidence(r)}>Minh chứng</Button>
          )}
        </div>
      ),
    },
  ];

  const confirmCopy = confirm?.status === 'rejected'
    ? {
        title: 'Hủy phiếu trả?',
        message: `Hủy ${confirm.code ?? ''} nếu tạo nhầm hoặc khách không gửi hàng về. Tồn kho không đổi.`,
        confirmLabel: 'Hủy phiếu',
        danger: true,
      }
    : confirm?.status === 'discarded'
      ? {
          title: 'Bỏ hàng trên phiếu trả?',
          message: confirm.receiveBack
            ? `Phiếu ${confirm.code ?? ''}: bỏ cả số trên phiếu — trừ hàng đang giữ, không cộng khả dụng. Không dùng Báo hỏng kho.`
            : `Phiếu ${confirm.code ?? ''}: bỏ cả số trên phiếu — không nhập lại tồn (hàng không bán lại). Không dùng Báo hỏng kho.`,
          confirmLabel: 'Bỏ hàng',
          danger: true,
        }
      : confirm?.status === 'received'
        ? {
            title: 'Nhận hàng?',
            message: confirm.receiveBack
              ? `Phiếu ${confirm.code ?? ''}: còn HOLD → nhả giữ về kệ; đã xuất → cộng tồn về vị trí đã xuất.`
              : `Phiếu ${confirm.code ?? ''}: cộng tồn khả dụng về vị trí đã xuất. Không chọn kệ khác.`,
            confirmLabel: 'Nhận hàng',
            danger: false,
          }
        : {
            title: 'Ghi nhận hoàn tiền?',
            message: `Phiếu ${confirm?.code ?? ''}: hoàn đủ giá trị phiếu ngoài hệ thống (CK/tiền mặt). Đính kèm ảnh bill làm minh chứng. Không gọi PayOS. Tồn kho không đổi.`,
            confirmLabel: 'Đã hoàn tiền',
            danger: false,
          };

  const slipAmount = confirm?.amount ?? 0;
  const proofMissing = confirm?.status === 'refunded' && !refundProofUrl;

  return (
    <>
      <PageHeader
        title="Trả hàng"
        actions={<Button variant="primary" icon={<Plus size={15} />} onClick={() => { resetForm(); setOpen(true); }}>Tạo phiếu trả</Button>}
      />
      <Card flush>
        <FilterBar>
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm mã, đơn, khách..." />
          <FilterSelect label="Trạng thái" value={list.filters.status} onChange={(v) => list.setFilter('status', v)}>{enumOptions(returnStatusMeta)}</FilterSelect>
        </FilterBar>
        <DataTable columns={columns} rows={data?.items} rowKey={(r) => r.id} loading={isLoading} error={error} onRetry={refetch} emptyText="Chưa có phiếu trả hàng" />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>

      {confirm?.status === 'refunded' ? (
        <Modal
          open
          title={confirmCopy.title}
          onClose={resetRefundForm}
          onSubmit={() => {
            setRefundTouched(true);
            if (!confirm || !refundProofUrl || uploadingProof) return;
            setStatus.mutate({ id: confirm.id, status: 'refunded', proofUrl: refundProofUrl });
          }}
          footer={
            <>
              <Button onClick={resetRefundForm}>Hủy bỏ</Button>
              <Button
                type="submit"
                variant="primary"
                loading={setStatus.isPending || uploadingProof}
                disabled={proofMissing && refundTouched}
              >
                {confirmCopy.confirmLabel}
              </Button>
            </>
          }
        >
          <p className="text-body text-ink-muted">{confirmCopy.message}</p>
          <Field label="Số tiền hoàn (₫)" className="mt-3">
            <Input type="text" readOnly disabled className="text-right" value={money(slipAmount)} />
          </Field>
          <p className="mt-1 text-small text-ink-faint">Hoàn đủ giá trị phiếu — không chỉnh sửa số tiền.</p>
          <Field
            label="Ảnh bill chuyển khoản"
            required
            className="mt-3"
            error={refundTouched && proofMissing ? 'Vui lòng tải ảnh bill hoàn tiền' : undefined}
          >
            <input
              ref={proofInputRef}
              type="file"
              accept="image/*"
              className="block w-full text-small file:mr-3 file:rounded-md file:border-0 file:bg-surface-2 file:px-3 file:py-1.5 file:text-small file:font-medium"
              disabled={uploadingProof || setStatus.isPending}
              onChange={(e) => void handleProofFile(e.target.files?.[0])}
            />
          </Field>
          {refundProofUrl && (
            <div className="mt-3 overflow-hidden rounded-md border border-line">
              <img src={refundProofUrl} alt="Bill hoàn tiền" className="max-h-56 w-full object-contain bg-surface-2" />
            </div>
          )}
        </Modal>
      ) : (
        <ConfirmDialog
          open={!!confirm}
          title={confirmCopy.title}
          message={confirmCopy.message}
          confirmLabel={confirmCopy.confirmLabel}
          danger={confirmCopy.danger}
          loading={setStatus.isPending}
          onClose={() => setConfirm(null)}
          onConfirm={() => confirm && setStatus.mutate({ id: confirm.id, status: confirm.status })}
        />
      )}

      <Modal
        open={!!evidence}
        title={`Minh chứng hoàn tiền — ${evidence?.code ?? ''}`}
        onClose={() => setEvidence(null)}
        footer={<Button onClick={() => setEvidence(null)}>Đóng</Button>}
      >
        {evidence && (
          <div className="space-y-3">
            <div>
              <p className="text-small text-ink-faint">Lý do trả hàng</p>
              <p className="text-body text-ink">{evidence.reason?.trim() || '—'}</p>
            </div>
            <div>
              <p className="text-small text-ink-faint">Số tiền đã hoàn</p>
              <p className="text-h2 tabular-nums">{money(evidence.amount)}</p>
            </div>
            <div>
              <p className="mb-2 text-small text-ink-faint">Ảnh bill chuyển khoản (Cloudinary)</p>
              {evidence.refundProofUrl ? (
                <a href={evidence.refundProofUrl} target="_blank" rel="noreferrer" className="block overflow-hidden rounded-md border border-line">
                  <img src={evidence.refundProofUrl} alt="Bill hoàn tiền" className="max-h-80 w-full object-contain bg-surface-2" />
                </a>
              ) : (
                <p className="text-small text-ink-muted">Phiếu này chưa có ảnh bill đính kèm.</p>
              )}
              {canRefund && (
                <Field label={evidence.refundProofUrl ? 'Đổi ảnh bill' : 'Tải ảnh bill'} className="mt-3">
                  <input
                    ref={evidenceInputRef}
                    type="file"
                    accept="image/*"
                    className="block w-full text-small file:mr-3 file:rounded-md file:border-0 file:bg-surface-2 file:px-3 file:py-1.5 file:text-small file:font-medium"
                    disabled={evidenceUploading || attachProof.isPending}
                    onChange={(e) => void handleEvidenceProofFile(e.target.files?.[0])}
                  />
                </Field>
              )}
              {(evidenceUploading || attachProof.isPending) && (
                <p className="text-small text-ink-muted">Đang tải lên Cloudinary…</p>
              )}
            </div>
          </div>
        )}
      </Modal>

      <Modal
        open={open}
        title={receiveBack ? 'Nhận hàng về (giao thất bại)' : 'Tạo phiếu trả hàng'}
        width="lg"
        onClose={() => { setOpen(false); resetForm(); }}
        onSubmit={() => {
          setTouched(true);
          if (selected && reason.trim() && qtyValid) create.mutate();
        }}
        footer={<><span className="mr-auto self-center text-h2 tabular-nums">{money(amount)}</span><Button onClick={() => { setOpen(false); resetForm(); }}>{loadError ? 'Đóng' : 'Hủy bỏ'}</Button><Button type="submit" variant="primary" loading={create.isPending} disabled={!!loadError || !selected || !qtyValid || !reason.trim()}>{receiveBack ? 'Tạo phiếu nhận về' : 'Tạo phiếu'}</Button></>}
      >
        <div className="space-y-3">
          {loadError && <p className="text-small text-red-fg">{loadError}</p>}
          <Field label="Đơn hàng" required error={touched && !selected && !loadError ? 'Vui lòng chọn đơn đã giao' : undefined}>
            {receiveBack ? (
              <Input
                value={
                  selected
                    ? `${selected.code} · ${selected.customerName ?? 'Khách lẻ'}`
                    : receiveLoading
                      ? 'Đang tải…'
                      : loadError
                        ? '—'
                        : 'Đang tải…'
                }
                readOnly
                disabled
              />
            ) : (
              <ReturnableOrderSearchField
                value={orderId}
                onChange={(o) => {
                  setSelectedOrder(o);
                  setOrderId(o?.id ?? null);
                }}
              />
            )}
          </Field>
          {receiveBack && (
            <p className="text-small text-ink-muted">Đợt giao #{deliveryId} — phiếu gắn deliveryId, chưa đụng tồn đến khi kho nhận hàng.</p>
          )}
          <Field label="Lý do" required error={touched && !reason.trim() ? 'Vui lòng nhập lý do' : undefined}><Input value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
          {selected && (
            <ul className="space-y-2 border-t border-line pt-3">
              {selected.lines.map((l) => (
                <li key={l.variantId} className="flex items-center gap-3">
                  <span className="min-w-0 flex-1">{l.productName} · {l.packLabel} <span className="text-small text-ink-faint">tối đa {l.maxQty} khay · {money(l.unitPrice)}</span></span>
                  <Input
                    aria-label={`Số khay ${receiveBack ? 'nhận về' : 'trả'} ${l.sku}`}
                    type="number"
                    min={0}
                    max={l.maxQty}
                    step={1}
                    className="!w-24 text-right"
                    value={quantities[l.variantId] ?? ''}
                    onChange={(e) => {
                      const raw = e.target.value;
                      if (raw === '') {
                        setQuantities({ ...quantities, [l.variantId]: '' });
                        return;
                      }
                      const n = Number(raw);
                      if (!Number.isFinite(n)) return;
                      const clamped = Math.min(l.maxQty, Math.max(0, Math.trunc(n)));
                      setQuantities({ ...quantities, [l.variantId]: String(clamped) });
                    }}
                  />
                </li>
              ))}
            </ul>
          )}
          {touched && selected && !qtyValid && <p className="text-small text-red-fg">Nhập số khay là số nguyên từ 0 đến tối đa đã gửi, ít nhất một dòng &gt; 0.</p>}
        </div>
      </Modal>
    </>
  );
}
