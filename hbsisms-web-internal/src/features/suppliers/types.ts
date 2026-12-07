import type { Supplier } from '@/shared/domain/entities';
import type { SupplierType } from '@/shared/domain/enums';

export interface SupplierListItem extends Supplier {
  /** Số phiếu nhập chưa hủy. */
  receiptCount: number;
  lastReceiptAt: string | null;
}

/** Một dòng trong ô chọn nhà cung cấp (GET /suppliers/options). */
export interface SupplierOption {
  id: number;
  code: string;
  name: string;
  supplierType: SupplierType;
  isActive: boolean;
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
}

/** Thống kê giao hàng trên các phiếu đã có kết quả (sớm / đúng hẹn / trễ / không giao). */
export interface SupplierDeliveryStats {
  judged: number;
  early: number;
  onTime: number;
  late: number;
  notDelivered: number;
  /** Số phiếu đã nhập có món nhận ít hơn số đặt. */
  shortDelivered: number;
  /** (sớm + đúng hẹn) / judged, 0..1; null khi chưa có phiếu nào có kết quả. */
  onTimeRate: number | null;
  /** Trung bình số ngày trễ của các lần trễ; null khi chưa trễ lần nào. */
  avgLateDays: number | null;
  /** Giao đủ số lượng: trung bình các phiếu đã nhập (thực nhận / số đặt, tối đa 100%), 0..1; null khi chưa nhập phiếu nào. */
  fillRate: number | null;
}

/** ranked = được xếp hạng; often_late = hay giao trễ; insufficient = chưa đủ dữ liệu. */
export type SupplierSuggestionStatus = 'ranked' | 'often_late' | 'insufficient';

/** Một nhà cung cấp gợi ý cho một nguyên liệu. */
export interface SupplierSuggestionItem {
  supplierId: number;
  supplierCode: string;
  supplierName: string;
  status: SupplierSuggestionStatus;
  /** 0..100; null khi chưa đủ dữ liệu. */
  score: number | null;
  /** Số phiếu đã nhập kho có món này. */
  receiptCount: number;
  /** Giá bình quân theo số lượng của món này từ nhà cung cấp này. */
  avgPrice: number;
  unit: string;
  /** Đắt hơn nhà cung cấp rẻ nhất bao nhiêu (0.1 = 10%). */
  priceVsCheapest: number;
  onTimeRate: number | null;
  fillRate: number | null;
  lastPurchasedOn: string | null;
}

/** GET /suppliers/suggestions?rawMaterialId= */
export interface SupplierSuggestions {
  rawMaterialId: number;
  onTimeWeight: number;
  priceWeight: number;
  fillWeight: number;
  minReceipts: number;
  lateThreshold: number;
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
