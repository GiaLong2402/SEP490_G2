import type { ID, Payment } from '@/shared/domain/entities';
import type { PaymentMethod, PaymentReconcileFlag, PaymentStatus, PayTxnStatus, SaleChannel } from '@/shared/domain/enums';
import type { ReturnListItem } from '@/features/returns/types';

export interface PaymentListItem extends Payment {
  orderCode: string | null;
  customerName: string | null;
  receiverName: string | null;
  channel: SaleChannel | null;
  reconcileFlag: PaymentReconcileFlag;
  needsRefund: boolean;
  /** Trạng thái thanh toán của đơn; `refunded` → đã hoàn hết, ẩn nút hoàn tiền. */
  orderPaymentStatus?: PaymentStatus | null;
  /** Tiền khách chuyển thừa (giao dịch gắn "thừa"); null nếu không thừa. */
  excessAmount?: number | null;
  /** Tài khoản người chuyển do PayOS gửi kèm (có thể trống). */
  payerName?: string | null;
  payerAccount?: string | null;
  payerBank?: string | null;
}

export interface PaymentInput {
  customerId: ID | null;
  orderId: ID | null;
  method: PaymentMethod;
  amount: number;
  reference: string | null;
  note: string | null;
}

/**
 * Body of POST /payments/refund (Excel #40). `returnId` → mức hoàn theo phiếu trả.
 * Chuyển khoản bắt buộc `proofUrl` (ảnh bill); tiền mặt bắt buộc `note`.
 */
export interface PaymentRefundInput {
  orderId: ID;
  sourcePaymentId: ID | null;
  method: PaymentMethod;
  amount: number;
  note: string | null;
  returnId: ID | null;
  proofUrl: string | null;
}

/** GET /payments/refund-context — dữ liệu popup hoàn tiền dùng chung. */
export interface RefundContext {
  orderId: ID;
  orderCode: string | null;
  customerName: string | null;
  paidIn: number;
  refunded: number;
  netPaid: number;
  /** Phiếu trả mà lần hoàn này phải theo (null = hoàn không theo phiếu). */
  pendingReturn: ReturnListItem | null;
  /** Khác null → không được hoàn. */
  blockedReason: string | null;
}

export type { PaymentReconcileFlag, PayTxnStatus };
