import type { GoodsReceipt, ID, ISODate, ISODateTime, RawMaterial } from '@/shared/domain/entities';
import type { ReceiptStatus, ReceiptType } from '@/shared/domain/enums';

export interface ReceiptItemView {
  name: string;
  qty: number;
  unit: string;
}

/** Dòng phiếu NVL: SL dự kiến lúc tạo; SL thực nhận / lô / HSD / đơn giá điền khi xác nhận nhập kho. */
export interface ReceiptLineView {
  id: ID;
  rawMaterialId: ID;
  rawMaterialCode: string;
  rawMaterialName: string;
  unit: string;
  qtyExpected: number;
  /** Số đã vào kho. */
  qtyReceived: number | null;
  /** Số nhà cung cấp giao, chỉ có khi giao dư quá mức cho phép. */
  qtyDelivered?: number | null;
  /** Phần giao dư chưa vào kho, chờ Chủ quyết. */
  qtyExcessPending?: number | null;
  lotCode: string | null;
  mfgDate: ISODate | null;
  expDate: ISODate | null;
  unitPrice: number | null;
  /** Đơn giá phần dư nhập thêm, chỉ có khi khác đơn giá dòng. */
  excessUnitPrice?: number | null;
  /** SL thực nhận × đơn giá. */
  amount: number | null;
  /** Mức lệch số lượng cho phép (%) theo nhóm hàng, chỉnh ở màn Cấu hình; phiếu đã nhập giữ mức lúc nhập. */
  qtyTolerancePercent: number;
  /** Số ngày hạn sử dụng tối thiểu phải còn lúc hàng về, theo nhóm hàng; null = không xét (khay, túi). Phiếu đã nhập giữ mức lúc nhập. */
  minShelfLifeDays: number | null;
}

/**
 * Tình trạng giao hàng của nhà cung cấp (tính theo ngày, so với ngày hẹn giao).
 * waiting / overdue: phiếu còn chờ (overdue = trễ quá số ngày cho phép); early / on_time / late: chốt lúc nhập kho.
 * Phiếu hủy vì nhà cung cấp trễ = late; hủy vì lý do của cửa hàng thì không có tình trạng giao hàng.
 */
export type DeliveryStatus = 'waiting' | 'overdue' | 'early' | 'on_time' | 'late';

export interface ReceiptDelivery {
  /** null: phiếu không có ngày hẹn, hoặc hủy vì lý do của cửa hàng. */
  status: DeliveryStatus | null;
  /** Số ngày sớm / trễ / quá hẹn; với waiting là số ngày còn lại tới hẹn, số âm = đã trễ nhưng còn trong hạn cho phép. */
  days: number | null;
  /** Ngày hẹn giao, mốc tính sớm / trễ. */
  dueDate: ISODate | null;
  /** Ngày hàng thực tế về. */
  deliveredOn: ISODate | null;
  /** Đã nhập kho nhưng có món nhận thiếu quá mức cho phép, hoặc hủy vì hàng không đạt hạn dùng. */
  shortDelivered: boolean;
  /** Giao thiếu và còn chờ Chủ chọn lập phiếu bù hoặc chấp nhận thiếu. */
  shortPending?: boolean;
  /** Đã nhập kho và có món nhận dư quá mức cho phép. */
  overDelivered: boolean;
}

/** GET /goods-receipts/total — cộng tiền các phiếu đã nhập kho khớp bộ lọc. */
export interface ReceiptTotal {
  /** Thực nhận × đơn giá. */
  amount: number;
  /** Số phiếu đã nhập kho được cộng. */
  count: number;
}

export interface ReceiptListItem extends GoodsReceipt {
  receiverName: string | null;
  /** Tên nhà cung cấp; phiếu cũ (gõ tay) / phiếu thành phẩm = nguồn hàng. */
  supplierName: string;
  /** Phiếu nguyên liệu mới: nhà cung cấp đã chọn. Phiếu cũ / thành phẩm: null. */
  supplierId: ID | null;
  supplierCode: string | null;
  /** Phiếu nguyên liệu mua cho lệnh sản xuất nào (không bắt buộc). */
  forProductionOrderId: ID | null;
  forProductionOrderCode: string | null;
  items: ReceiptItemView[];
  status: ReceiptStatus;
  expectedDate: ISODate | null;
  completedAt: ISODateTime | null;
  /** Người xác nhận nhập kho / hủy phiếu. */
  completerName: string | null;
  /** Phiếu NVL đã nhập: tổng tiền theo thực nhận × đơn giá. */
  totalAmount: number | null;
  /** Phiếu NVL: các dòng; phiếu thành phẩm / phiếu NVL cũ: rỗng. */
  lines: ReceiptLineView[];
  /** Phiếu nguyên liệu: tình trạng giao hàng; phiếu thành phẩm: null. */
  delivery: ReceiptDelivery | null;
  /** Nhân viên kho đã khai nhập kho, đang chờ Chủ duyệt — tồn chưa cộng. */
  completionPending?: boolean;
}

export interface FinishedLineInput {
  variantId: ID;
  lotCode: string | null;
  mfgDate: string | null;
  expDate: string;
  locationId: ID;
  qty: number;
}

export interface RawLineInput {
  rawMaterialId: ID;
  /** Số lượng dự kiến — chưa cộng tồn. */
  qty: number;
}

export interface ReceiptInput {
  receiptType: ReceiptType;
  /** Không dùng cho phiếu nguyên liệu (API lấy tên nhà cung cấp). */
  source?: string | null;
  /** Phiếu nguyên liệu: bắt buộc. */
  supplierId?: ID | null;
  /** Phiếu nguyên liệu: mua cho lệnh sản xuất (không bắt buộc). */
  forProductionOrderId?: ID | null;
  /** Lập bù phần thiếu của phiếu nào; chỉ Chủ / Admin. */
  compensatesReceiptId?: ID | null;
  note: string | null;
  finishedLines?: FinishedLineInput[];
  rawLines?: RawLineInput[];
  /** Phiếu NVL: ngày hàng dự kiến về. */
  expectedDate?: ISODate | null;
}

/** Một lô khi tách dòng (hàng về gồm nhiều bao khác NSX / HSD); mã lô tự sinh, đơn giá theo dòng. */
export interface RawReceiptLotInput {
  qty: number;
  mfgDate: ISODate | null;
  expDate: ISODate | null;
}

export interface RawReceiptCompleteLineInput {
  lineId: ID;
  /** Số nhà cung cấp giao. Dư quá mức cho phép thì chỉ số đặt vào kho, phần dư chờ Chủ quyết. */
  qtyReceived: number;
  lotCode: string | null;
  mfgDate: ISODate | null;
  expDate: ISODate | null;
  unitPrice: number | null;
  /** Có tách lô: tổng số lượng phải bằng số vào kho; không gửi = cả dòng là một lô. */
  lots?: RawReceiptLotInput[];
}

export interface RawReceiptCompleteInput {
  lines: RawReceiptCompleteLineInput[];
  /** Bắt buộc khi hàng về trước hôm nay (nhập muộn). */
  note: string | null;
  /** Ngày hàng thực tế về; null = hôm nay. */
  deliveredOn?: ISODate | null;
}

/** Yêu cầu nhập kho phiếu NVL đang chờ Chủ duyệt: dữ liệu nhân viên kho đã khai. */
export interface RawReceiptCompletionRequest {
  requestId: ID;
  requestedByName: string | null;
  requestedAt: string;
  totalAmount: number | null;
  declared: RawReceiptCompleteInput;
}

/** Chủ duyệt / từ chối nhập kho; duyệt thì chọn luôn cách xử lý phần dư / thiếu vượt mức. */
export interface RawReceiptReviewInput {
  approved: boolean;
  note: string | null;
  excessAction: 'receive' | 'reject' | null;
  shortAction: 'accept' | 'compensate' | null;
}

/** Chủ nhập thêm phần giao dư đang chờ; phần không nhập trong lượt này coi như không lấy. */
export interface ReceiptExcessInput {
  lines: { lineId: ID; qty: number; unitPrice: number; mfgDate: ISODate | null; expDate: ISODate | null }[];
  note: string | null;
}

export type ReceiptEventType = 'created' | 'completion_requested' | 'completion_approved' | 'completion_rejected' | 'completed' | 'excess' | 'excess_rejected' | 'compensated' | 'compensation_completed' | 'short_accepted' | 'cancelled';

export interface ReceiptLink {
  id: ID;
  code: string;
  status: ReceiptStatus;
}

/** Các mã lô còn trống hôm nay của một nguyên liệu, theo thứ tự máy sẽ cấp. Chỉ xem trước, không giữ chỗ. */
export interface NextLotCodes {
  rawMaterialId: ID;
  lotCodes: string[];
}

/** GET /goods-receipts/:id/detail — phiếu, các lô đã nhập, lịch sử (cũ nhất trước). */
export interface ReceiptDetail {
  receipt: ReceiptListItem;
  /** Phiếu này lập bù phần thiếu của phiếu nào. */
  compensates: ReceiptLink | null;
  /** Các phiếu đã lập để bù phần thiếu của phiếu này. */
  compensations: ReceiptLink[];
  lots: { id: ID; rawMaterialId: ID; lotCode: string; mfgDate: ISODate | null; expDate: ISODate | null; qtyReceived: number }[];
  history: {
    type: ReceiptEventType;
    actorName: string | null;
    /** null: phiếu cũ không còn giờ lập. */
    at: ISODateTime | null;
    /** Nhận thêm phần dư: các món và số lượng. Lập phiếu bù: mã phiếu bù. */
    items: string | null;
    note: string | null;
  }[];
}

/** Nhập kho phiếu thành phẩm chờ (từ lệnh sản xuất). Số khay điền sẵn = số báo đạt, sửa được. */
export interface FinishedReceiptCompleteInput {
  lotCode: string | null;
  mfgDate: string | null;
  expDate: string;
  locationId: ID;
  qty: number;
  note: string | null;
}

export type DiscardReason = 'expired' | 'damaged' | 'other';
export interface DiscardLotInput {
  reason: DiscardReason;
  note: string | null;
  /** Bắt buộc với lô còn hạn (bỏ một phần); lô hết hạn bỏ toàn bộ phần còn. */
  qty?: number | null;
}

/** POST /raw-material-lots/:id/discard — Chủ bỏ ngay (lot), nhân viên kho chờ Chủ duyệt (requestId). */
export interface DiscardLotResult {
  pendingApproval: boolean;
  requestId: ID | null;
  lot: RawMaterialLot | null;
}

/** Lô NVL (FEFO: HSD gần nhất trước). */
export interface RawMaterialLot {
  id: ID;
  lotCode: string;
  mfgDate: ISODate | null;
  expDate: ISODate | null;
  /** Trống với lô tồn đầu kỳ. */
  unitPrice: number | null;
  qtyReceived: number;
  qtyRemaining: number;
  receiptId: ID | null;
  receiptCode: string | null;
  receivedAt: ISODateTime;
  note: string | null;
  /** Số lượng đang chờ Chủ duyệt bỏ; null khi không có yêu cầu chờ. */
  pendingDiscardQty?: number | null;
}

export interface RawMaterialInput {
  code: string;
  name: string;
  /** Đơn vị tính trong danh mục /units. */
  unitId: ID;
  reorderLevel: number | null;
  isActive: boolean;
  /** Khu cất trong kho nguyên liệu — bắt buộc khi tạo mới. */
  storageLocationId: ID | null;
}

export type { RawMaterial };
