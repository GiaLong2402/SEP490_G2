import { useEffect, useState } from 'react';
import { useAction } from '@/shared/api/useAction';
import { Button, Field, Modal, Textarea } from '@/shared/ui';
import { receiptsApi } from '../api';
import type { ReceiptListItem } from '../types';

const REASONS = [
  { value: 'no_show', label: 'Nhà cung cấp không giao', hint: 'Ghi vào lịch sử giao hàng của nhà cung cấp là “Không giao”.' },
  { value: 'shop', label: 'Cửa hàng hủy', hint: 'Đặt nhầm, không cần nữa... Không tính vào lịch sử giao hàng của nhà cung cấp.' },
] as const;
type Reason = (typeof REASONS)[number]['value'];

/** Hủy phiếu còn chờ nhập. Phiếu nguyên liệu phải chọn ai hủy: nhà cung cấp không giao hay cửa hàng tự hủy. */
export function CancelReceiptModal({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const [reason, setReason] = useState<Reason | ''>('');
  const [note, setNote] = useState('');
  const [touched, setTouched] = useState(false);
  useEffect(() => {
    if (!receipt) return;
    setReason('');
    setNote('');
    setTouched(false);
  }, [receipt]);

  const raw = receipt?.receiptType === 'raw';
  const reasonError = raw && !reason ? 'Vui lòng chọn lý do hủy' : undefined;
  const cancel = useAction(() => receiptsApi.cancel(receipt!.id, note.trim() || null, raw && reason === 'no_show'), {
    success: (r) => `Đã hủy phiếu ${r.code}`,
    onDone: onClose,
  });

  return (
    <Modal
      open={!!receipt}
      title={receipt ? `Hủy phiếu ${receipt.code}` : ''}
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (!reasonError) cancel.mutate();
      }}
      footer={<><Button onClick={onClose}>Không hủy</Button><Button type="submit" variant="danger" loading={cancel.isPending}>Hủy phiếu</Button></>}
    >
      {receipt && (
        <div className="space-y-3">
          <p className="text-small text-ink-muted">Phiếu đang chờ nhập nên chưa cộng tồn - hủy không làm thay đổi tồn kho.</p>
          {raw && (
            <fieldset aria-invalid={touched && !!reasonError} aria-describedby={touched && reasonError ? 'cancel-reason-error' : undefined}>
              <legend className="mb-1.5 text-small font-medium text-ink">Lý do hủy <span className="text-red-fg">*</span></legend>
              <div className="grid gap-2 sm:grid-cols-2">
                {REASONS.map((o) => (
                  <label
                    key={o.value}
                    className={`flex cursor-pointer gap-2 rounded-md border px-3 py-2.5 transition-colors ${reason === o.value ? 'border-primary bg-primary-soft' : 'border-line hover:bg-rowalt'}`}
                  >
                    <input type="radio" name="cancel-reason" className="mt-1 h-4 w-4 shrink-0 accent-[var(--primary)]" checked={reason === o.value} onChange={() => setReason(o.value)} />
                    <span>
                      <span className="block font-medium text-ink">{o.label}</span>
                      <span className="block text-small text-ink-muted">{o.hint}</span>
                    </span>
                  </label>
                ))}
              </div>
              {touched && reasonError && <p id="cancel-reason-error" className="mt-1 text-small text-red-fg">{reasonError}</p>}
            </fieldset>
          )}
          <Field label="Ghi chú">
            <Textarea value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} rows={2} placeholder={raw && reason === 'no_show' ? 'VD: Gọi không nghe máy, hết hàng' : undefined} />
          </Field>
        </div>
      )}
    </Modal>
  );
}
