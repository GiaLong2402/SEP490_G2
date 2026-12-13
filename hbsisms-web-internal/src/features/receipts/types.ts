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
  qtyReceived: number | null;
  lotCode: string | null;
  mfgDate: ISODate | null;
  expDate: ISODate | null;
  unitPrice: number | null;
  /** SL thực nhận × đơn giá. */
  amount: number | null;
}

/**
 * Tình trạng giao hàng của nhà cung cấp (tính theo ngày, so với ngày hẹn giao).
 * waiting / overdue: phiếu còn chờ; early / on_time / late: chốt lúc nhập kho.
 * NCC luôn giao (sớm / đúng hẹn / trễ); phiếu hủy là do cửa hàng nên không có tình trạng giao hàng.
 */
export type DeliveryStatus = 'waiting' | 'overdue' | 'early' | 'on_time' | 'late';

export interface ReceiptDelivery {
  /** null: phiếu không có ngày hẹn, hoặc phiếu đã hủy. */
  status: DeliveryStatus | null;
  /** Số ngày sớm / trễ / quá hẹn; với waiting là số ngày còn lại tới hẹn. */
  days: number | null;
  /** Ngày hẹn giao, mốc tính sớm / trễ. */
  dueDate: ISODate | null;
  /** Ngày hàng thực tế về. */
  deliveredOn: ISODate | null;
  /** Đã nhập kho nhưng có món nhận ít hơn dự kiến. */
  shortDelivered: boolean;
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
  qtyReceived: number;
  lotCode: string | null;
  mfgDate: ISODate | null;
  expDate: ISODate | null;
  unitPrice: number | null;
  /** Có tách lô: tổng số lượng phải bằng qtyReceived; không gửi = cả dòng là một lô. */
  lots?: RawReceiptLotInput[];
}

export interface RawReceiptCompleteInput {
  lines: RawReceiptCompleteLineInput[];
  note: string | null;
  /** Ngày hàng thực tế về; null = hôm nay. */
  deliveredOn?: ISODate | null;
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
