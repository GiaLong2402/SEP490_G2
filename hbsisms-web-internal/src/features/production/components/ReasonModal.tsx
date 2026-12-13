import { useEffect, useState } from 'react';
import { Button, Field, Modal, Textarea } from '@/shared/ui';

const OTHER = 'Khác';

/** Hộp từ chối / hủy: chọn nhanh một lý do và bắt buộc ghi chú để người nhận biết vì sao. */
export function ReasonModal({
  open,
  title,
  message,
  reasonLabel,
  reasons,
  stacked,
  noteMissing,
  confirmLabel,
  closeLabel = 'Hủy bỏ',
  loading,
  onConfirm,
  onClose,
}: {
  open: boolean;
  title: string;
  message: string;
  /** vd. "Lý do từ chối". */
  reasonLabel: string;
  /** Không gồm "Khác" (tự thêm ở cuối). */
  reasons: readonly string[];
  /** Lý do dài thì xếp mỗi dòng một cái. */
  stacked?: boolean;
  /** Câu nhắc khi bỏ trống ghi chú. */
  noteMissing: string;
  confirmLabel: string;
  closeLabel?: string;
  loading: boolean;
  onConfirm: (reason: string) => void;
  onClose: () => void;
}) {
  const [pick, setPick] = useState('');
  const [note, setNote] = useState('');
  const [touched, setTouched] = useState(false);
  useEffect(() => {
    if (!open) return;
    setPick('');
    setNote('');
    setTouched(false);
  }, [open]);

  const text = note.trim();
  const pickError = !pick ? `Vui lòng chọn ${reasonLabel.toLowerCase()}` : undefined;
  const noteError = !text ? noteMissing : undefined;

  return (
    <Modal
      open={open}
      title={title}
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (pickError || noteError) return;
        onConfirm(pick === OTHER ? text : `${pick}: ${text}`);
      }}
      footer={
        <>
          <Button onClick={onClose}>{closeLabel}</Button>
          <Button type="submit" variant="danger" loading={loading}>
            {confirmLabel}
          </Button>
        </>
      }
    >
      <div className="space-y-3">
        <p className="text-small text-ink-muted">{message}</p>
        <fieldset aria-invalid={touched && !!pickError} aria-describedby={touched && pickError ? 'quick-reason-error' : undefined}>
          <legend className="mb-1.5 text-small font-medium text-ink">
            {reasonLabel} <span className="text-red-fg">*</span>
          </legend>
          <div className={`grid gap-2 ${stacked ? '' : 'sm:grid-cols-2'}`}>
            {[...reasons, OTHER].map((o) => (
              <label
                key={o}
                className={`flex cursor-pointer items-center gap-2 rounded-md border px-3 py-2 transition-colors ${pick === o ? 'border-primary bg-primary-soft' : 'border-line hover:bg-rowalt'}`}
              >
                <input
                  type="radio"
                  name="quick-reason"
                  className="h-4 w-4 shrink-0 accent-[var(--primary)]"
                  checked={pick === o}
                  onChange={() => setPick(o)}
                  // Bấm lại lý do đang chọn thì bỏ chọn.
                  onClick={() => pick === o && setPick('')}
                />
                <span className="font-medium text-ink">{o}</span>
              </label>
            ))}
          </div>
          {touched && pickError && (
            <p id="quick-reason-error" className="mt-1 text-small text-red-fg">
              {pickError}
            </p>
          )}
        </fieldset>
        <Field label="Ghi chú" required error={touched ? noteError : undefined}>
          <Textarea
            value={note}
            onChange={(e) => setNote(e.target.value)}
            maxLength={450}
            rows={2}
          />
        </Field>
      </div>
    </Modal>
  );
}
