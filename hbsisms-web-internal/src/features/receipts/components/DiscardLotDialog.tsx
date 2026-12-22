import { useEffect, useState } from 'react';
import { ArrowRight } from 'lucide-react';
import { useAuth } from '@/features/auth';
import { useAction } from '@/shared/api/useAction';
import { date, daysUntil, num, todayISO } from '@/shared/lib/format';
import { Button, Chip, Field, Input, Modal, Textarea } from '@/shared/ui';
import { receiptsApi } from '../api';
import type { DiscardReason, RawMaterialLot } from '../types';

const reasonLabels: Record<DiscardReason, string> = { expired: 'Hết hạn', damaged: 'Hư hỏng', other: 'Khác' };

const round3 = (n: number) => Math.round(n * 1000) / 1000;

/** Một dòng "trước → sau" của phần tóm tắt cuối hộp thoại. */
function Change({ label, before, after, unit }: { label: string; before: number; after: number; unit: string }) {
  return (
    <div className="flex items-center justify-between gap-3">
      <span className="text-ink-muted">{label}</span>
      <span className="flex items-center gap-1.5 tabular-nums">
        <span className="text-ink-muted">{num(before)}</span>
        <ArrowRight size={13} className="text-ink-faint" aria-hidden />
        <span className="font-semibold text-ink">{num(after)} {unit}</span>
      </span>
    </div>
  );
}

/**
 * Bỏ lô NVL. Lô hết hạn: bỏ toàn bộ phần còn. Lô còn hạn: nhập số lượng bỏ.
 * Chủ / Quản trị bỏ ngay; nhân viên kho gửi yêu cầu, tồn chỉ trừ khi Chủ duyệt.
 * Mở từ popup lô hoặc từ cảnh báo lô hết hạn ở màn Xuất nguyên liệu.
 */
export function DiscardLotDialog({ lot, materialName, unit, qtyOnHand, onClose }: { lot: RawMaterialLot | null; materialName: string; unit: string; qtyOnHand?: number; onClose: () => void }) {
  const { can } = useAuth();
  const needsApproval = !can('approve');
  // Ngày theo giờ máy (VN), không theo UTC — khớp backend tính "hết hạn" theo giờ cửa hàng.
  const expired = !!lot?.expDate && lot.expDate < todayISO();
  const [reason, setReason] = useState<DiscardReason>('expired');
  const [note, setNote] = useState('');
  const [qtyText, setQtyText] = useState('');
  const [touched, setTouched] = useState(false);

  useEffect(() => {
    if (!lot) return;
    setReason(expired ? 'expired' : 'damaged');
    setNote('');
    setQtyText('');
    setTouched(false);
  }, [lot, expired]);

  const remaining = lot?.qtyRemaining ?? 0;
  const qty = expired ? remaining : Number(qtyText.replace(',', '.'));
  const qtyError = expired
    ? undefined
    : qtyText.trim() === '' || !Number.isFinite(qty) || qty <= 0
      ? 'Nhập số lượng cần bỏ'
      : qty > remaining
        ? `Lô chỉ còn ${num(remaining)} ${unit}`
        : undefined;
  const noteMissing = reason === 'other' && note.trim() === '';
  const hasPending = (lot?.pendingDiscardQty ?? 0) > 0;
  const shown = qtyError ? 0 : qty;
  const left = daysUntil(lot?.expDate);

  const discard = useAction(
    () => receiptsApi.discardRawLot(lot!.id, { reason, note: note.trim() || null, qty: expired ? null : qty }),
    {
      success: (r) =>
        r?.pendingApproval
          ? `Đã gửi yêu cầu bỏ ${num(qty)} ${unit} lô ${lot!.lotCode}, chờ Chủ cửa hàng duyệt`
          : `Đã bỏ ${num(qty)} ${unit} của lô ${lot!.lotCode}`,
      onDone: onClose,
    },
  );

  return (
    <Modal
      open={!!lot}
      title={lot ? <>Bỏ lô <span className="font-mono">{lot.lotCode}</span></> : ''}
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (!noteMissing && !qtyError && !hasPending) discard.mutate();
      }}
      footer={
        <>
          <Button onClick={onClose}>Hủy</Button>
          <Button type="submit" variant="danger" loading={discard.isPending} disabled={hasPending}>
            {needsApproval ? 'Gửi Chủ duyệt' : 'Xác nhận bỏ'}
          </Button>
        </>
      }
    >
      {lot && (
        <div className="space-y-4">
          <dl className="grid grid-cols-3 gap-px overflow-hidden rounded-md border border-line bg-line">
            {[
              { label: 'Nguyên liệu', value: materialName || '-' },
              { label: 'Còn trong lô', value: `${num(remaining)} ${unit}` },
              {
                label: 'Hạn sử dụng',
                value: lot.expDate ? date(lot.expDate) : 'Không có',
                chip: expired ? <Chip tone="red">Đã hết hạn</Chip> : left !== null ? <Chip tone={left <= 7 ? 'amber' : 'green'}>Còn {left} ngày</Chip> : null,
              },
            ].map((item) => (
              <div key={item.label} className="min-w-0 bg-card px-3 py-2.5">
                <dt className="text-small text-ink-muted">{item.label}</dt>
                <dd className="mt-0.5 break-words font-semibold text-ink">{item.value}</dd>
                {item.chip && <dd className="mt-1">{item.chip}</dd>}
              </div>
            ))}
          </dl>

          {hasPending && (
            <div className="rounded-md bg-amber-bg px-3 py-2.5 text-small text-amber-fg">
              Lô này đang có yêu cầu bỏ {num(lot.pendingDiscardQty ?? 0)} {unit} chờ Chủ cửa hàng duyệt.
            </div>
          )}

          {expired ? (
            <div className="rounded-md border border-red-fg/30 bg-red-bg px-3 py-2.5">
              <div className="text-small text-red-fg">Số lượng bỏ</div>
              <div className="font-semibold text-red-fg">Toàn bộ {num(remaining)} {unit}</div>
              <p className="mt-0.5 text-small text-red-fg/80">Lô đã hết hạn nên phải bỏ hết phần còn lại.</p>
            </div>
          ) : (
            <Field label={`Số lượng bỏ (${unit})`} required error={touched ? qtyError : undefined}>
              <div className="flex items-center gap-2">
                <Input
                  type="number"
                  inputMode="decimal"
                  min={0}
                  max={remaining}
                  step="any"
                  className="text-right"
                  value={qtyText}
                  onChange={(e) => setQtyText(e.target.value)}
                  placeholder={`Tối đa ${num(remaining)}`}
                  autoFocus
                />
                <Button type="button" onClick={() => setQtyText(String(remaining))}>Bỏ hết</Button>
              </div>
            </Field>
          )}

          <fieldset>
            <legend className="mb-1.5 text-small font-medium text-ink">Lý do <span className="text-red-fg">*</span></legend>
            <div className="flex flex-wrap gap-2">
              {(Object.keys(reasonLabels) as DiscardReason[]).map((k) => {
                const off = k === 'expired' && !expired;
                return (
                  <label
                    key={k}
                    title={off ? 'Lô chưa hết hạn' : undefined}
                    className={`flex items-center gap-2 rounded-md border px-3 py-2 transition-colors ${
                      off ? 'cursor-not-allowed border-line opacity-50' : `cursor-pointer ${reason === k ? 'border-primary bg-primary-soft' : 'border-line hover:bg-rowalt'}`
                    }`}
                  >
                    <input type="radio" name="discard-reason" className="h-4 w-4 shrink-0 accent-[var(--primary)]" disabled={off} checked={reason === k} onChange={() => setReason(k)} />
                    <span className="font-medium text-ink">{reasonLabels[k]}</span>
                  </label>
                );
              })}
            </div>
            {!expired && <p className="mt-1.5 text-small text-ink-faint">Lô còn hạn nên không chọn được "Hết hạn".</p>}
          </fieldset>

          <Field label="Ghi chú" required={reason === 'other'} error={touched && noteMissing ? 'Ghi rõ lý do khi chọn "Khác"' : undefined}>
            <Textarea rows={2} maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} />
          </Field>

          <div className="space-y-1.5 rounded-md bg-rowalt px-3 py-2.5 text-small">
            <div className="font-medium text-ink">{needsApproval ? 'Nếu được duyệt' : 'Sau khi bỏ'}</div>
            <Change label={`Lô ${lot.lotCode}`} before={remaining} after={Math.max(0, round3(remaining - shown))} unit={unit} />
            {qtyOnHand !== undefined && (
              <Change label={`Tồn ${materialName}`} before={qtyOnHand} after={Math.max(0, round3(qtyOnHand - shown))} unit={unit} />
            )}
            {needsApproval ? (
              <p className="pt-1 text-amber-fg">Cần Chủ cửa hàng duyệt — tồn chỉ bị trừ sau khi được duyệt.</p>
            ) : (
              <p className="pt-1 text-ink-faint">Không hoàn tác được. Sổ nguyên liệu ghi một dòng "Bỏ lô".</p>
            )}
          </div>
        </div>
      )}
    </Modal>
  );
}
