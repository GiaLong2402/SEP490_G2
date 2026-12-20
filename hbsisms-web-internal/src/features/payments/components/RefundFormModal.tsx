import { useQuery } from '@tanstack/react-query';
import { Banknote, CircleCheck, Landmark, TriangleAlert } from 'lucide-react';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { useAction } from '@/shared/api/useAction';
import type { ID } from '@/shared/domain/entities';
import type { PaymentMethod } from '@/shared/domain/enums';
import { dateTime, formatThousands, money, parseThousands } from '@/shared/lib/format';
import { uploadImageToCloudinary } from '@/shared/media/cloudinaryUpload';
import { Button, Field, Input, Modal, Select } from '@/shared/ui';
import { useToast } from '@/shared/ui/Toast';
import { paymentsApi } from '../api';
import type { PaymentListItem } from '../types';

interface Props {
  open: boolean;
  onClose: () => void;
  orderId: ID;
  /** Hoàn theo phiếu trả cụ thể (trang Hoàn hàng). Bỏ trống → BE tự chọn phiếu chưa hoàn của đơn (nếu có). */
  returnId?: ID | null;
  /** Lần khách chuyển vào — để Chủ biết đang hoàn cho giao dịch nào, chuyển trả về đâu. */
  source?: PaymentListItem | null;
}

const METHODS: { value: PaymentMethod; label: string; icon: ReactNode }[] = [
  { value: 'bank_transfer', label: 'Chuyển khoản', icon: <Landmark size={16} /> },
  { value: 'cash', label: 'Tiền mặt', icon: <Banknote size={16} /> },
];

const FILE_INPUT_CLASS =
  'block w-full text-small file:mr-3 file:rounded-md file:border-0 file:bg-surface-2 file:px-3 file:py-1.5 file:text-small file:font-medium';

/**
 * Popup hoàn tiền dùng chung (Thanh toán, Hoàn hàng, Chi tiết đơn). Mức hoàn do phiếu trả quyết định
 * (GET /payments/refund-context); chuyển khoản bắt buộc ảnh bill, tiền mặt bắt buộc ghi chú.
 */
export function RefundFormModal({ open, onClose, orderId, returnId = null, source = null }: Props) {
  const toast = useToast();
  const { data: ctx, isLoading, error } = useQuery({
    queryKey: ['refund-context', orderId, returnId ?? null],
    queryFn: ({ signal }) => paymentsApi.refundContext(orderId, returnId, signal),
    enabled: open,
    staleTime: 0,
  });

  const slip = ctx?.pendingReturn ?? null;
  const mode = slip?.refundMode ?? null;
  const maxAmount = Math.max(0, Number(ctx?.netPaid ?? 0));
  const refunded = Number(ctx?.refunded ?? 0);
  const base = Number(slip?.merchandiseBase ?? slip?.amount ?? 0);
  const excess = !slip && source?.excessAmount && source.excessAmount > 0 ? source.excessAmount : 0;
  // Phần thừa còn phải hoàn (khoản hoàn trước đó trừ vào phần thừa trước)
  const excessLeft = Math.max(0, Math.min(excess - refunded, maxAmount));
  const needsRefund = !slip && Boolean(source?.needsRefund);

  const [digits, setDigits] = useState('');
  const [percent, setPercent] = useState<number | ''>('');
  const [method, setMethod] = useState<PaymentMethod>('bank_transfer');
  const [note, setNote] = useState('');
  const [proofUrl, setProofUrl] = useState<string | null>(null);
  const [uploading, setUploading] = useState(false);
  const [touched, setTouched] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);
  const initKey = useRef<string | null>(null);

  useEffect(() => {
    if (!open) {
      initKey.current = null;
      return;
    }
    if (!ctx) return;
    const key = `${ctx.orderId}:${slip?.id ?? 'none'}`;
    if (initKey.current === key) return;
    initKey.current = key;
    setMethod('bank_transfer');
    setProofUrl(null);
    setTouched(false);
    if (fileRef.current) fileRef.current.value = '';
    if (slip) {
      setDigits(String(Math.round(Number(slip.suggestedRefundAmount ?? 0))));
      setPercent(slip.refundMode === 'staff_percent' ? slip.defaultRefundPercent ?? 70 : '');
      setNote('');
      return;
    }
    // Điền sẵn: còn phần thừa → phần thừa; đơn hủy cần hoàn → toàn bộ; còn lại để Chủ tự nhập
    const start = excessLeft > 0 ? excessLeft : needsRefund ? maxAmount : 0;
    setDigits(start > 0 ? String(Math.round(start)) : '');
    setPercent('');
    setNote(excessLeft > 0 ? 'Hoàn phần chuyển thừa' : needsRefund ? 'Đơn đã hủy, hoàn tiền cho khách' : '');
  }, [open, ctx, slip, excessLeft, needsRefund, maxAmount]);

  const value = Number(digits || 0);
  const amountOk = value > 0 && value <= maxAmount;
  const isTransfer = method === 'bank_transfer';
  const percentAmount =
    mode === 'staff_percent' && typeof percent === 'number' && base > 0
      ? Math.min(Math.round((base * percent) / 100), Math.round(maxAmount))
      : null;
  const differsFromPercent = percentAmount != null && Math.round(value) !== percentAmount;
  const proofOk = !isTransfer || !!proofUrl;
  const noteRequired = !isTransfer || differsFromPercent;
  const noteOk = !noteRequired || note.trim() !== '';
  const blocked = ctx?.blockedReason ?? null;
  const valid = !!ctx && !blocked && amountOk && proofOk && noteOk && !uploading;

  const create = useAction(
    () =>
      paymentsApi.refund({
        orderId,
        sourcePaymentId: slip ? null : source?.id ?? null,
        method,
        amount: value,
        note: note.trim() || null,
        returnId: slip?.id ?? null,
        proofUrl,
      }),
    {
      success: (p) => `Đã ghi nhận hoàn ${money(p.amount)} (${p.code})`,
      onDone: onClose,
    },
  );

  async function handleFile(file: File | undefined) {
    if (!file) return;
    setUploading(true);
    try {
      const uploaded = await uploadImageToCloudinary(file, { folder: 'refund-proofs' });
      setProofUrl(uploaded.secureUrl);
    } catch (err) {
      toast.error(err);
    } finally {
      setUploading(false);
      if (fileRef.current) fileRef.current.value = '';
    }
  }

  const quick = slip
    ? []
    : [
        excessLeft > 0 ? { label: 'Phần thừa', amount: excessLeft } : null,
        maxAmount > 0 && maxAmount !== excessLeft ? { label: 'Toàn bộ còn lại', amount: maxAmount } : null,
      ].filter((x): x is { label: string; amount: number } => x !== null);
  const payer = [source?.payerName, source?.payerBank, source?.payerAccount].filter(Boolean).join(' · ');

  return (
    <Modal
      open={open}
      title="Hoàn tiền cho khách"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (valid) create.mutate();
      }}
      footer={
        <>
          <Button onClick={onClose}>Hủy bỏ</Button>
          <Button
            type="submit"
            variant="primary"
            loading={create.isPending || uploading}
            disabled={!ctx || !!blocked}
          >
            Ghi nhận hoàn {amountOk ? money(value) : ''}
          </Button>
        </>
      }
    >
      {isLoading || (!ctx && !error) ? (
        <p className="text-ink-muted">Đang tải thông tin hoàn tiền…</p>
      ) : error || !ctx ? (
        <p className="text-red-fg">Không tải được thông tin hoàn tiền của đơn.</p>
      ) : (
        <div className="space-y-4">
          <p className="-mt-1 text-ink-muted">
            {ctx.orderCode ? <span className="num">{ctx.orderCode}</span> : 'Đơn hàng'}
            {' · '}
            <span className="font-medium text-ink">{ctx.customerName ?? 'Khách'}</span>
          </p>

          {/* Bức tranh tiền của đơn */}
          <div className="overflow-hidden rounded-md border border-line">
            <div className="grid grid-cols-3 divide-x divide-line bg-thead">
              <Stat label="Khách đã chuyển" value={money(ctx.paidIn)} />
              <Stat label="Đã hoàn" value={money(ctx.refunded)} />
              <Stat label="Còn có thể hoàn" value={money(maxAmount)} strong />
            </div>
            {source && (source.reference || source.payosOrderCode || source.paidAt || payer) ? (
              <div className="space-y-0.5 border-t border-line px-3 py-2 text-small text-ink-muted">
                {source.reference || source.payosOrderCode ? (
                  <div>
                    {source.reference ? 'Mã giao dịch khách chuyển: ' : 'Mã PayOS: '}
                    <span className="num text-ink">{source.reference ?? source.payosOrderCode}</span>
                    {source.paidAt ? <> · {dateTime(source.paidAt)}</> : null}
                  </div>
                ) : null}
                {payer ? (
                  <div>
                    Chuyển trả về: <span className="text-ink">{payer}</span>
                  </div>
                ) : null}
              </div>
            ) : null}
          </div>

          {blocked ? (
            <Notice tone="amber" icon={<TriangleAlert size={16} />}>
              {blocked}
            </Notice>
          ) : slip ? (
            <Notice tone="green" icon={<CircleCheck size={16} />}>
              Hoàn theo phiếu trả <b className="num">{slip.code}</b> — {slipRuleText(slip.refundMode, slip.deliveryId != null)}
              <span className="mt-0.5 block text-small">
                Giá trị hàng trên phiếu: <span className="num">{money(slip.amount)}</span>
                {slip.refundMode === 'staff_percent' && slip.shipperType === 'carrier'
                  ? ' · Cước nhà xe khách đã trả nhà xe, không thuộc khoản hoàn.'
                  : ''}
              </span>
            </Notice>
          ) : excess > 0 && excessLeft > 0 ? (
            <Notice tone="amber" icon={<TriangleAlert size={16} />}>
              Khách chuyển thừa <b className="num">{money(excess)}</b>. Cần hoàn lại <b className="num">{money(excessLeft)}</b>.
            </Notice>
          ) : excess > 0 ? (
            <Notice tone="green" icon={<CircleCheck size={16} />}>
              Đã hoàn đủ phần chuyển thừa <b className="num">{money(excess)}</b>. Chỉ hoàn thêm khi đơn bị hủy hoặc khách trả hàng.
            </Notice>
          ) : needsRefund ? (
            <Notice tone="amber" icon={<TriangleAlert size={16} />}>
              Đơn đã hủy sau khi khách chuyển tiền — cần hoàn lại toàn bộ.
            </Notice>
          ) : null}

          {!blocked && (
            <>
              {mode === 'staff_percent' && (
                <Field label="Mức hoàn (% tiền hàng)">
                  <Select
                    value={percent === '' ? '' : String(percent)}
                    onChange={(e) => {
                      const next = Number(e.target.value);
                      setPercent(next);
                      if (base > 0 && Number.isFinite(next)) {
                        setDigits(String(Math.min(Math.round((base * next) / 100), Math.round(maxAmount))));
                      }
                    }}
                  >
                    {(slip?.refundPercentOptions?.length ? slip.refundPercentOptions : [50, 70, 100]).map((p) => (
                      <option key={p} value={p}>{p}%</option>
                    ))}
                  </Select>
                </Field>
              )}

              <Field
                label="Số tiền hoàn"
                required
                hint={mode === 'full' ? 'Hoàn đủ theo phiếu trả (giới hạn số đã thu còn lại).' : undefined}
                error={touched && !amountOk ? `Nhập số tiền từ 1 đến ${money(maxAmount)}` : undefined}
              >
                <div className="relative">
                  <Input
                    inputMode="numeric"
                    autoComplete="off"
                    placeholder="0"
                    className="h-11 pr-9 text-right text-h1 num"
                    value={formatThousands(digits)}
                    readOnly={mode === 'full'}
                    disabled={mode === 'full'}
                    onChange={(e) => setDigits(parseThousands(e.target.value).replace(/^0+/, ''))}
                  />
                  <span className="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2 text-ink-muted">₫</span>
                </div>
              </Field>
              {quick.length ? (
                <div className="-mt-2 flex flex-wrap gap-2">
                  {quick.map((q) => (
                    <button
                      key={q.label}
                      type="button"
                      onClick={() => setDigits(String(Math.round(q.amount)))}
                      className={`rounded-full border px-3 py-1 text-small transition-colors ${
                        value === q.amount
                          ? 'border-primary bg-primary-soft text-primary'
                          : 'border-line text-ink-muted hover:border-primary hover:text-primary'
                      }`}
                    >
                      {q.label} · <span className="num">{money(q.amount)}</span>
                    </button>
                  ))}
                </div>
              ) : null}

              <div>
                <div className="mb-1 text-small font-medium text-ink-muted">
                  Cách hoàn<span className="text-red-fg"> *</span>
                </div>
                <div role="radiogroup" aria-label="Cách hoàn" className="grid grid-cols-2 gap-2">
                  {METHODS.map((m) => (
                    <button
                      key={m.value}
                      type="button"
                      role="radio"
                      aria-checked={method === m.value}
                      onClick={() => setMethod(m.value)}
                      className={`flex h-10 items-center justify-center gap-2 rounded-md border text-body font-medium transition-colors ${
                        method === m.value
                          ? 'border-primary bg-primary-soft text-primary'
                          : 'border-line text-ink-muted hover:border-primary/50 hover:text-ink'
                      }`}
                    >
                      {m.icon}
                      {m.label}
                    </button>
                  ))}
                </div>
              </div>

              <Field
                label={isTransfer ? 'Ảnh bill chuyển khoản' : 'Ảnh minh chứng (không bắt buộc)'}
                required={isTransfer}
                error={touched && !proofOk ? 'Vui lòng tải ảnh bill chuyển khoản hoàn tiền' : undefined}
              >
                <input
                  ref={fileRef}
                  type="file"
                  accept="image/*"
                  className={FILE_INPUT_CLASS}
                  disabled={uploading || create.isPending}
                  onChange={(e) => void handleFile(e.target.files?.[0])}
                />
              </Field>
              {uploading && <p className="-mt-2 text-small text-ink-muted">Đang tải lên Cloudinary…</p>}
              {proofUrl && (
                <div className="overflow-hidden rounded-md border border-line">
                  <img src={proofUrl} alt="Bill hoàn tiền" className="max-h-56 w-full object-contain bg-surface-2" />
                </div>
              )}

              <Field
                label={isTransfer ? (differsFromPercent ? 'Ghi chú (lệch mức %)' : 'Ghi chú') : 'Đã trả cho ai, ở đâu (bằng chứng)'}
                required={noteRequired}
                error={
                  touched && !noteOk
                    ? isTransfer
                      ? 'Vui lòng ghi chú lý do khi số hoàn lệch mức %'
                      : 'Ghi rõ đã trả tiền mặt cho ai, ở đâu'
                    : undefined
                }
              >
                <Input
                  placeholder={isTransfer ? 'Lý do hoàn...' : 'VD: Đã trả chị Lan tại cửa hàng'}
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                />
              </Field>
            </>
          )}
        </div>
      )}
    </Modal>
  );
}

function slipRuleText(mode: string | null | undefined, fromDelivery: boolean) {
  if (mode === 'staff_percent') return 'giao thất bại sau khi đã đi giao: hoàn theo mức % tiền hàng của chính sách cửa hàng.';
  if (fromDelivery) return 'hủy trước khi đi giao: hoàn đủ số đã thu.';
  return 'khách trả hàng sau khi nhận: hoàn giá trị hàng trả.';
}

function Stat({ label, value, strong }: { label: string; value: string; strong?: boolean }) {
  return (
    <div className="min-w-0 px-3 py-2.5">
      <div className="text-micro text-ink-muted">{label}</div>
      <div className={`num mt-0.5 truncate ${strong ? 'text-h2 font-semibold text-primary' : 'text-body font-medium text-ink'}`}>{value}</div>
    </div>
  );
}

function Notice({ tone, icon, children }: { tone: 'amber' | 'green'; icon: ReactNode; children: ReactNode }) {
  const cls = tone === 'amber' ? 'border-amber-fg/25 bg-amber-bg text-amber-fg' : 'border-green-fg/25 bg-green-bg text-green-fg';
  return (
    <div role="status" className={`flex gap-2 rounded-md border px-3 py-2 text-body ${cls}`}>
      <span className="mt-px shrink-0">{icon}</span>
      <div>{children}</div>
    </div>
  );
}
