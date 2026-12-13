import { isReason } from './quickReasons';
import type { DefectReview, FinishedPackInput } from './types';

/** Lý do Chủ từ chối hàng hỏng — chọn nhanh. Đổi chữ thì đổi cả DefectResubmitRule ở API. */
export const REJECT_PHOTO = 'Ảnh không rõ / không đúng';
export const REJECT_QTY = 'Số lượng không khớp ảnh';
export const REJECT_VAGUE = 'Lý do chưa cụ thể';
export const REJECT_REPACK = 'Vẫn đóng gói lại được';
export const REJECT_REASONS = [REJECT_PHOTO, REJECT_QTY, 'Tỷ lệ hỏng bất thường', REJECT_VAGUE, REJECT_REPACK] as const;

export const isRejectedFor = (review: DefectReview, reason: string) => isReason(review.rejectReason, reason);

export interface DefectDraft {
  actualQty: number;
  defectQty: number;
  defectReason: string | null;
  proofUrls: string[];
  packs: FinishedPackInput[];
}

const sameNumber = (a: number, b: number) => Math.abs(a - b) < 1e-6;
const plain = (text: string | null) =>
  (text ?? '').normalize('NFC').toLowerCase().replace(/[\s.!…]+$/, '').replace(/\s+/g, ' ').trim();
const VAGUE = ['hỏng', 'bị hỏng', 'hàng hỏng', 'khay hỏng', 'hỏng khay', 'hư', 'bị hư', 'hư hỏng', 'bị hư hỏng', 'lỗi', 'bị lỗi', 'hàng lỗi'];

/** Còn thiếu gì thì chưa gửi lại được; null = gửi được. API kiểm tra lại y như vậy. */
export function resubmitBlock(review: DefectReview, draft: DefectDraft): string | null {
  const packQty = (packs: FinishedPackInput[], id: FinishedPackInput['variantId']) =>
    packs.find((p) => p.variantId === id)?.qty ?? 0;
  const qtyChanged =
    !sameNumber(draft.actualQty, review.actualQty) ||
    !sameNumber(draft.defectQty, review.defectQty) ||
    [...draft.packs, ...review.packs].some((p) => !sameNumber(packQty(draft.packs, p.variantId), packQty(review.packs, p.variantId)));
  const reasonChanged = plain(draft.defectReason) !== plain(review.defectReason);
  const hasNewPhoto = draft.proofUrls.some((url) => !review.defectProofImageUrls.includes(url));
  const photoRemoved = review.defectProofImageUrls.some((url) => !draft.proofUrls.includes(url));

  if (!qtyChanged && !reasonChanged && !hasNewPhoto && !photoRemoved) return 'Chưa có thay đổi so với lần bị từ chối';
  if (isRejectedFor(review, REJECT_PHOTO) && !hasNewPhoto) return 'Cần ít nhất 1 ảnh mới';
  if (isRejectedFor(review, REJECT_QTY) && !qtyChanged && !hasNewPhoto) return 'Cần sửa số khay hoặc thêm ảnh mới';
  if (isRejectedFor(review, REJECT_VAGUE) && (!reasonChanged || VAGUE.includes(plain(draft.defectReason)))) {
    return 'Cần ghi rõ hơn lý do hỏng';
  }
  return null;
}
