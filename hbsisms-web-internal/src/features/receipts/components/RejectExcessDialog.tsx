import { useAction } from '@/shared/api/useAction';
import { ConfirmDialog } from '@/shared/ui';
import { receiptsApi } from '../api';
import { excessText } from '../variance';
import { useUnitLabel } from '../hooks';
import type { ReceiptListItem } from '../types';

/** Chủ / Admin không lấy phần giao dư đang chờ. */
export function RejectExcessDialog({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const unitLabel = useUnitLabel();
  const reject = useAction((note: string) => receiptsApi.rejectExcess(receipt!.id, note || null), {
    success: (r) => `Đã ghi không lấy phần dư của phiếu ${r.code}`,
    onDone: onClose,
  });
  return (
    <ConfirmDialog
      open={!!receipt}
      danger
      title={receipt ? `Không lấy phần dư · ${receipt.code}` : ''}
      message={receipt && `Không lấy ${excessText(receipt, unitLabel)}. Kho sẽ được báo để trả lại cho nhà cung cấp ${receipt.supplierName}.`}
      confirmLabel="Không lấy"
      loading={reject.isPending}
      withNote
      noteLabel="Lý do"
      onConfirm={(note) => reject.mutate(note)}
      onClose={onClose}
    />
  );
}
