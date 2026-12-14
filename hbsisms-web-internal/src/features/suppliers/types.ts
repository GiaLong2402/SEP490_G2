import type { Supplier } from '@/shared/domain/entities';
import type { GoodsGroup, SupplierType } from '@/shared/domain/enums';

export interface SupplierListItem extends Supplier {
  /** Số phiếu nhập chưa hủy. */
  receiptCount: number;
  lastReceiptAt: string | null;
  /** Chưa có phiếu nhập nào (kể cả đã hủy) → được xóa hẳn. */
  deletable: boolean;
}

/** Một dòng trong ô chọn nhà cung cấp (GET /suppliers/options). */
export interface SupplierOption {
  id: number;
  code: string;
  name: string;
  supplierType: SupplierType;
  isActive: boolean;
  /** Nhóm hàng nhà cung cấp bán (rỗng = chưa phân nhóm). */
  goodsGroups: GoodsGroup[];
}

export interface SupplierInput {
  name: string;
  supplierType: SupplierType;
  taxCode: string | null;
  contactName: string | null;
  phone: string | null;
  email: string | null;
  address: string | null;
  note: string | null;
  isActive: boolean;
  goodsGroups: GoodsGroup[];
}

/** Thống kê giao hàng trên các phiếu đã có kết quả (sớm / đúng hẹn / trễ; phiếu hủy không tính). */
export interface SupplierDeliveryStats {
  judged: number;
  early: number;
  onTime: number;
  late: number;
  /** Số phiếu đã nhập có món nhận thiếu quá mức cho phép (2%). */
  shortDelivered: number;
  /** Số phiếu đã nhập có món nhận dư quá mức cho phép (2%); không ảnh hưởng tỷ lệ. */
  overDelivered: number;
  /** (sớm + đúng hẹn) / judged, 0..1; null khi chưa có phiếu nào có kết quả. */
  onTimeRate: number | null;
  /** Trung bình số ngày trễ của các lần trễ; null khi chưa trễ lần nào. */
  avgLateDays: number | null;
  /** Giao đủ số lượng: trung bình các phiếu đã nhập (thực nhận / số đặt, tối đa 100%), 0..1; null khi chưa nhập phiếu nào. */
  fillRate: number | null;
  /** Số phiếu đã nhập kho mà không có ngày hẹn giao, nên không tính vào tỷ lệ giao không trễ. */
  noDueDate: number;
}

/** ranked = được xếp hạng; insufficient = chưa đủ dữ liệu (xếp cuối). */
export type SupplierSuggestionStatus = 'ranked' | 'insufficient';

/** Một nhà cung cấp gợi ý cho một nguyên liệu. */
export interface SupplierSuggestionItem {
  supplierId: number;
  supplierCode: string;
  supplierName: string;
  status: SupplierSuggestionStatus;
  /** Số phiếu đã nhập kho có món này. */
  receiptCount: number;
  /** Giá bình quân theo số lượng của món này từ nhà cung cấp này (giống cột "Bình quân" ở trang chi tiết NCC). */
  avgPrice: number;
  unit: string;
  /** Tỷ lệ giao không trễ (0..1), giống trang chi tiết NCC; null khi chưa có phiếu nào có kết quả. */
  onTimeRate: number | null;
  lastPurchasedOn: string | null;
}

/** GET /suppliers/suggestions?rawMaterialId= — xếp theo tỷ lệ giao không trễ giảm dần, bằng nhau thì rẻ hơn trước. */
export interface SupplierSuggestions {
  rawMaterialId: number;
  /** Số phiếu tối thiểu với món này mới được xếp hạng. */
  minReceipts: number;
  items: SupplierSuggestionItem[];
}

/** GET /suppliers/:id/summary — trang chi tiết nhà cung cấp. */
export interface SupplierSummary {
  supplier: SupplierListItem;
  /** Phiếu chưa hủy (đã nhập + đang chờ). */
  receiptCount: number;
  completedCount: number;
  pendingCount: number;
  overdueCount: number;
  cancelledCount: number;
  /** Tổng tiền đã mua (thực nhận × đơn giá). */
  totalAmount: number;
  firstReceiptAt: string | null;
  lastReceiptAt: string | null;
  delivery: SupplierDeliveryStats;
}

/** GET /suppliers/:id/prices — giá mua một nguyên liệu từ nhà cung cấp. */
export interface SupplierPrice {
  rawMaterialId: number;
  rawMaterialCode: string;
  rawMaterialName: string;
  unit: string;
  /** Số lần mua. */
  purchases: number;
  totalQty: number;
  /** Tổng tiền đã mua món này (thực nhận × đơn giá). */
  totalAmount: number;
  lastPrice: number;
  lastPurchasedOn: string | null;
  lastReceiptCode: string;
  minPrice: number;
  maxPrice: number;
  /** Bình quân theo số lượng. */
  avgPrice: number | null;
  /** Đơn giá lần mua ngay trước lần gần nhất; null khi mới mua một lần. */
  previousPrice: number | null;
  /** Từng lần mua, mới nhất trước. */
  history: SupplierPurchase[];
}

/** Một lần mua một nguyên liệu (dòng phiếu đã nhập kho). */
export interface SupplierPurchase {
  receiptId: number;
  receiptCode: string;
  /** Ngày hàng về (phiếu cũ: ngày lập phiếu). */
  purchasedOn: string | null;
  qty: number;
  unitPrice: number;
  amount: number;
}
