import { useEffect, useState } from 'react';
import { useAction } from '@/shared/api/useAction';
import { date, todayISO } from '@/shared/lib/format';
import { Button, DateInput, Field, Modal, Textarea } from '@/shared/ui';
import { receiptsApi } from '../api';
import type { ReceiptListItem } from '../types';

/**
 * Nhà cung cấp hẹn lại ngày giao (phiếu nguyên liệu còn chờ). Ngày hẹn ban đầu giữ nguyên — khi hàng về vẫn tính
 * sớm / trễ theo lời hẹn đầu tiên; hệ thống đếm số lần dời.
 */
export function RescheduleReceiptModal({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const [newDate, setNewDate] = useState('');
  const [reason, setReason] = useState('');
  const [touched, setTouched] = useState(false);
  useEffect(() => {
    if (!receipt) return;
    setNewDate('');
    setReason('');
    setTouched(false);
  }, [receipt]);

  const today = todayISO();
  const dateError = !newDate
    ? 'Vui lòng chọn ngày hẹn mới'
    : newDate < today
      ? 'Ngày hẹn mới không được trước hôm nay'
      : newDate === receipt?.expectedDate
        ? 'Trùng ngày hẹn hiện tại'
        : undefined;
  const reasonError = !reason.trim() ? 'Vui lòng nhập lý do dời hẹn' : undefined;
  const save = useAction(() => receiptsApi.reschedule(receipt!.id, { expectedDate: newDate, reason: reason.trim() }), {
    success: (r) => `Đã dời ngày hẹn phiếu ${r.code} sang ${date(newDate)}`,
    onDone: onClose,
  });
  const due = receipt?.delivery?.dueDate;
  const count = receipt?.delivery?.rescheduleCount ?? 0;

  return (
    <Modal
      open={!!receipt}
      title={receipt ? `Dời ngày hẹn giao · ${receipt.code}` : ''}
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (!dateError && !reasonError) save.mutate();
      }}
      footer={<><Button onClick={onClose}>Hủy bỏ</Button><Button type="submit" variant="primary" loading={save.isPending}>Lưu ngày hẹn mới</Button></>}
    >
      {receipt && (
        <div className="space-y-3">
          <p className="text-small text-ink-muted">
            {receipt.supplierName} đang hẹn giao ngày <b className="text-ink">{receipt.expectedDate ? date(receipt.expectedDate) : '-'}</b>
            {count > 0 && due && <> (hẹn ban đầu {date(due)}, đã dời {count} lần)</>}.
            {' '}Khi hàng về, sớm hay trễ vẫn tính theo ngày hẹn ban đầu.
          </p>
          <Field label="Ngày hẹn mới" required error={touched ? dateError : undefined}>
            <DateInput value={newDate} onChange={setNewDate} min={today} />
          </Field>
          <Field label="Lý do dời hẹn" required error={touched ? reasonError : undefined}>
            <Textarea value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} rows={2} placeholder="VD: Tàu về muộn vì biển động" />
          </Field>
        </div>
      )}
    </Modal>
  );
}
