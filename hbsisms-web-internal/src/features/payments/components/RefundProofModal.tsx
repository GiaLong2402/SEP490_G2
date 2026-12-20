import { useEffect, useRef, useState } from 'react';
import { useAction } from '@/shared/api/useAction';
import type { Payment } from '@/shared/domain/entities';
import { paymentMethodLabels } from '@/shared/domain/enums';
import { dateTime, money } from '@/shared/lib/format';
import { uploadImageToCloudinary } from '@/shared/media/cloudinaryUpload';
import { Button, Field, Modal } from '@/shared/ui';
import { useToast } from '@/shared/ui/Toast';
import { paymentsApi } from '../api';

interface Props {
  /** Dòng hoàn (direction = refund); null → đóng. */
  payment: Payment | null;
  onClose: () => void;
  /** Chủ / Admin được đổi ảnh bill. */
  canEdit?: boolean;
}

/** Xem minh chứng một lần hoàn tiền (ảnh bill, ghi chú, phiếu trả) — dùng ở Thanh toán và Chi tiết đơn. */
export function RefundProofModal({ payment, onClose, canEdit = false }: Props) {
  const toast = useToast();
  const [proofUrl, setProofUrl] = useState<string | null>(payment?.proofUrl ?? null);
  const [uploading, setUploading] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    setProofUrl(payment?.proofUrl ?? null);
  }, [payment]);

  const attach = useAction(
    ({ id, url }: { id: number; url: string }) => paymentsApi.attachRefundProof(id, url),
    { success: 'Đã lưu ảnh bill minh chứng' },
  );

  async function handleFile(file: File | undefined) {
    if (!file || !payment) return;
    setUploading(true);
    try {
      const uploaded = await uploadImageToCloudinary(file, { folder: 'refund-proofs' });
      await attach.mutateAsync({ id: payment.id, url: uploaded.secureUrl });
      setProofUrl(uploaded.secureUrl);
    } catch (err) {
      toast.error(err);
    } finally {
      setUploading(false);
      if (fileRef.current) fileRef.current.value = '';
    }
  }

  return (
    <Modal
      open={!!payment}
      title={`Minh chứng hoàn tiền — ${payment?.code ?? ''}`}
      onClose={onClose}
      footer={<Button onClick={onClose}>Đóng</Button>}
    >
      {payment && (
        <div className="space-y-3">
          <div className="grid grid-cols-2 gap-3">
            <div>
              <p className="text-small text-ink-faint">Số tiền đã hoàn</p>
              <p className="text-h2 tabular-nums">{money(payment.amount)}</p>
            </div>
            <div>
              <p className="text-small text-ink-faint">Cách hoàn</p>
              <p className="text-body text-ink">{paymentMethodLabels[payment.method]}</p>
              {payment.paidAt && <p className="text-small text-ink-faint">{dateTime(payment.paidAt)}</p>}
            </div>
          </div>
          {payment.salesReturnCode && (
            <div>
              <p className="text-small text-ink-faint">Theo phiếu trả</p>
              <p className="num text-body text-ink">{payment.salesReturnCode}</p>
            </div>
          )}
          {payment.note && (
            <div>
              <p className="text-small text-ink-faint">Ghi chú</p>
              <p className="text-body text-ink">{payment.note}</p>
            </div>
          )}
          <div>
            <p className="mb-2 text-small text-ink-faint">Ảnh bill</p>
            {proofUrl ? (
              <a href={proofUrl} target="_blank" rel="noreferrer" className="block overflow-hidden rounded-md border border-line">
                <img src={proofUrl} alt="Bill hoàn tiền" className="max-h-80 w-full object-contain bg-surface-2" />
              </a>
            ) : (
              <p className="text-small text-ink-muted">
                Chưa có ảnh bill đính kèm{payment.reference ? ` — tham chiếu: ${payment.reference}` : ''}.
              </p>
            )}
            {canEdit && (
              <Field label={proofUrl ? 'Đổi ảnh bill' : 'Tải ảnh bill'} className="mt-3">
                <input
                  ref={fileRef}
                  type="file"
                  accept="image/*"
                  className="block w-full text-small file:mr-3 file:rounded-md file:border-0 file:bg-surface-2 file:px-3 file:py-1.5 file:text-small file:font-medium"
                  disabled={uploading || attach.isPending}
                  onChange={(e) => void handleFile(e.target.files?.[0])}
                />
              </Field>
            )}
            {(uploading || attach.isPending) && <p className="text-small text-ink-muted">Đang tải lên Cloudinary…</p>}
          </div>
        </div>
      )}
    </Modal>
  );
}
