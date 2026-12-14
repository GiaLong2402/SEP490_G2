import { useAction } from '@/shared/api/useAction';
import { ConfirmDialog } from '@/shared/ui';
import { receiptsApi } from '../api';
import { useUnitLabel } from '../hooks';
import type { ReceiptListItem } from '../types';
import { shortText } from '../variance';

/** Chủ / Admin chấp nhận phần giao thiếu, không lập phiếu bù. */
export function AcceptShortDialog({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const unitLabel = useUnitLabel();
  const accept = useAction((note: string) => receiptsApi.acceptShort(receipt!.id, note || null), {
    success: (r) => `Đã chấp nhận phần thiếu của phiếu ${r.code}`,
    onDone: onClose,
  });
  return (
    <ConfirmDialog
      open={!!receipt}
      title={receipt ? `Chấp nhận thiếu · ${receipt.code}` : ''}
      message={receipt && `Chấp nhận thiếu ${shortText(receipt, unitLabel)} và không lập phiếu bù. Kho sẽ được báo.`}
      confirmLabel="Chấp nhận thiếu"
      loading={accept.isPending}
      withNote
      noteLabel="Lý do"
      onConfirm={(note) => accept.mutate(note)}
      onClose={onClose}
    />
  );
}
