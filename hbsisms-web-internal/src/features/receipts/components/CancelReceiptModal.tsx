import { useEffect, useState } from 'react';
import { useAction } from '@/shared/api/useAction';
import { Button, Field, Modal, Textarea } from '@/shared/ui';
import { receiptsApi } from '../api';
import type { ReceiptListItem } from '../types';

/** Lý do hủy chọn nhanh cho phiếu nguyên liệu. "Khác" thì phải tự ghi. */
const QUICK_REASONS = ['Đặt nhầm', 'Tạo trùng phiếu', 'Không cần hàng nữa', 'Nhà cung cấp trễ', 'Khác'] as const;
type QuickReason = (typeof QUICK_REASONS)[number];
const OTHER: QuickReason = 'Khác';

/**
 * Hủy phiếu còn chờ nhập, lý do bắt buộc. Nhà cung cấp luôn giao (sớm / đúng hẹn / trễ) nên hủy là quyết định của
 * cửa hàng và không tính vào thống kê giao hàng của nhà cung cấp.
 */
export function CancelReceiptModal({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const [pick, setPick] = useState<QuickReason | ''>('');
  const [note, setNote] = useState('');
  const [touched, setTouched] = useState(false);
  useEffect(() => {
    if (!receipt) return;
    setPick('');
    setNote('');
    setTouched(false);
  }, [receipt]);

  const raw = receipt?.receiptType === 'raw';
  const text = note.trim();
  // Phiếu NVL: chọn nhanh một lý do (Khác → phải ghi). Phiếu thành phẩm: ghi lý do.
  const pickError = raw && !pick ? 'Vui lòng chọn lý do hủy' : undefined;
  const noteRequired = !raw || pick === OTHER;
  const noteError = noteRequired && !text ? 'Vui lòng ghi lý do hủy' : undefined;
  const reason = !raw || pick === OTHER ? text : text ? `${pick}: ${text}` : pick;

  const cancel = useAction(() => receiptsApi.cancel(receipt!.id, reason), {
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
        if (!pickError && !noteError) cancel.mutate();
      }}
      footer={<><Button onClick={onClose}>Không hủy</Button><Button type="submit" variant="danger" loading={cancel.isPending}>Hủy phiếu</Button></>}
    >
      {receipt && (
        <div className="space-y-3">
          <p className="text-small text-ink-muted">Phiếu đang chờ nhập nên chưa cộng tồn - hủy không làm thay đổi tồn kho.</p>
          {raw && (
            <p className="rounded-md bg-rowalt px-3 py-2 text-small text-ink-muted">
              Hủy phiếu <span className="font-medium text-ink">không tính vào thống kê giao hàng</span> của nhà cung cấp.
            </p>
          )}
          {raw && (
            <fieldset aria-invalid={touched && !!pickError} aria-describedby={touched && pickError ? 'cancel-reason-error' : undefined}>
              <legend className="mb-1.5 text-small font-medium text-ink">Lý do hủy <span className="text-red-fg">*</span></legend>
              <div className="flex flex-wrap gap-2">
                {QUICK_REASONS.map((o) => (
                  <label
                    key={o}
                    className={`flex cursor-pointer items-center gap-2 rounded-md border px-3 py-2 transition-colors ${pick === o ? 'border-primary bg-primary-soft' : 'border-line hover:bg-rowalt'}`}
                  >
                    <input type="radio" name="cancel-reason" className="h-4 w-4 shrink-0 accent-[var(--primary)]" checked={pick === o} onChange={() => setPick(o)} />
                    <span className="font-medium text-ink">{o}</span>
                  </label>
                ))}
              </div>
              {touched && pickError && <p id="cancel-reason-error" className="mt-1 text-small text-red-fg">{pickError}</p>}
            </fieldset>
          )}
          <Field label={raw ? 'Ghi chú' : 'Lý do hủy'} required={noteRequired} error={touched ? noteError : undefined}>
            <Textarea
              value={note}
              onChange={(e) => setNote(e.target.value)}
              maxLength={450}
              rows={2}
              placeholder={pick === OTHER || !raw ? 'Ghi rõ lý do hủy phiếu' : pick === 'Nhà cung cấp trễ' ? 'VD: Trễ 3 ngày, đã mua chỗ khác' : undefined}
            />
          </Field>
        </div>
      )}
    </Modal>
  );
}
