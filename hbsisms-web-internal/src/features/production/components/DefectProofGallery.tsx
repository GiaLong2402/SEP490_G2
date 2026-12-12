import { useEffect, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { canWarehouseOps, useAuth } from '@/features/auth';
import { useAction } from '@/shared/api/useAction';
import { uploadImageToCloudinary } from '@/shared/media/cloudinaryUpload';
import { Field, useToast } from '@/shared/ui';
import { productionApi } from '../api';
import type { ProductionOrder } from '../types';

const MAX_DEFECT_PROOF_IMAGES = 5;

/**
 * Bước 4–5: xem lý do + ảnh đã ghi lúc báo làm xong (bước 3).
 * Chỉ cho bổ sung khi chưa có ảnh (lỡ thiếu lúc bước 3) — không sửa/xóa ảnh đã có.
 */
export function DefectProofGallery({ order }: { order: ProductionOrder }) {
  const toast = useToast();
  const queryClient = useQueryClient();
  const { user } = useAuth();
  const canBackfill = canWarehouseOps(user?.roleCode);
  const existing = order.defectProofImageUrls ?? [];
  const [urls, setUrls] = useState<string[]>(existing);
  const [uploading, setUploading] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  const existingKey = (order.defectProofImageUrls ?? []).join('|');
  useEffect(() => {
    setUrls(order.defectProofImageUrls ?? []);
  }, [order.id, existingKey]); // eslint-disable-line react-hooks/exhaustive-deps

  const attach = useAction(
    (next: string[]) => productionApi.attachDefectProof(order.id, next),
    {
      success: 'Đã bổ sung ảnh minh chứng hỏng',
      onDone: (r) => {
        queryClient.setQueryData(['production-order', order.id], r);
        void queryClient.invalidateQueries({ queryKey: ['production-order', order.id], refetchType: 'all' });
      },
    },
  );

  async function handleBackfill(files: FileList | null) {
    if (!files?.length || urls.length > 0) return;
    const batch = Array.from(files).slice(0, MAX_DEFECT_PROOF_IMAGES);
    setUploading(true);
    try {
      const uploaded: string[] = [];
      for (const file of batch) {
        const result = await uploadImageToCloudinary(file, { folder: 'production-defect-proofs' });
        uploaded.push(result.secureUrl);
      }
      setUrls(uploaded);
      attach.mutate(uploaded);
    } catch (err) {
      toast.error(err);
    } finally {
      setUploading(false);
      if (inputRef.current) inputRef.current.value = '';
    }
  }

  return (
    <div className="space-y-3 p-4">
      <div>
        <div className="text-small text-ink-muted">Lý do (ghi lúc báo làm xong)</div>
        <p className="mt-0.5 text-body font-medium text-ink">
          {order.defectReason?.trim() || '—'}
        </p>
      </div>

      {urls.length > 0 ? (
        <div>
          <div className="mb-1.5 text-small text-ink-muted">
            Ảnh minh chứng ({urls.length})
          </div>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-3 md:grid-cols-4">
            {urls.map((url) => (
              <a
                key={url}
                href={url}
                target="_blank"
                rel="noreferrer"
                title="Mở ảnh gốc"
                className="block overflow-hidden rounded-md border border-line bg-surface-2"
              >
                <img
                  src={url}
                  alt="Minh chứng khay hỏng"
                  className="aspect-square w-full object-contain"
                />
              </a>
            ))}
          </div>
        </div>
      ) : (
        <div className="space-y-2">
          <p className="text-small text-ink-muted">
            Chưa có ảnh — lẽ ra đính kèm ở bước báo làm xong.
          </p>
          {canBackfill && (
            <Field
              label="Bổ sung ảnh (chỉ khi thiếu)"
              tip={`Tối đa ${MAX_DEFECT_PROOF_IMAGES} ảnh · Cloudinary`}
            >
              <input
                ref={inputRef}
                type="file"
                accept="image/*"
                multiple
                capture="environment"
                className="block w-full text-small file:mr-3 file:rounded-md file:border-0 file:bg-surface-2 file:px-3 file:py-1.5 file:text-small file:font-medium"
                disabled={uploading || attach.isPending}
                onChange={(e) => void handleBackfill(e.target.files)}
              />
            </Field>
          )}
          {(uploading || attach.isPending) && (
            <p className="text-small text-ink-muted">Đang lưu ảnh…</p>
          )}
        </div>
      )}
    </div>
  );
}
