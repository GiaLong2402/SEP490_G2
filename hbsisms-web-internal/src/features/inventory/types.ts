import type { ID, Location, StockLedger } from '@/shared/domain/entities';

/** v_variant_stock + danh sách lô theo FEFO. */
export interface VariantStockRow {
  variantId: ID;
  productId: ID;
  sku: string;
  packLabel: string;
  productName: string;
  available: number;
  held: number;
  quarantine: number;
  expired: number;
  /** Khay khả dụng ở lô còn đủ HSD tối thiểu khi bán — tồn thấp xét theo số này. */
  sellable: number;
  isLow: boolean;
  lots: LotStockRow[];
}

export interface LotStockRow {
  stockId: ID;
  lotId: ID;
  lotCode: string;
  variantId: ID;
  sku: string;
  productName: string;
  locationId: ID;
  locationCode: string;
  mfgDate: string | null;
  expDate: string | null;
  daysLeft: number | null;
  available: number;
  held: number;
  quarantine: number;
  expired: number;
  /** Giá vốn / khay tạm lúc nhập. */
  unitCost?: number | null;
  /** Giá vốn / khay chốt sau khóa sổ. */
  unitCostFinal?: number | null;
}

export interface InventorySummary {
  available: number;
  held: number;
  quarantine: number;
  nearExpiryLots: number;
  /** Task 9 — dòng còn qtyExpired > 0. */
  expiredLots: number;
  lowStockVariants: number;
  lowStockThreshold: number;
  expiryWarningDays: number;
  /** Lô còn dưới số ngày HSD này không giao cho đơn web/app. */
  onlineMinShelfLifeDays: number;
}

/** GET /inventory/expiry-warnings — task 9. */
export interface ExpiryWarnings {
  expiryWarningDays: number;
  nearExpiry: LotStockRow[];
  expired: LotStockRow[];
}

/** GET /inventory/alerts — tồn thấp + sắp hết hạn (task 32). */
export interface InventoryAlerts {
  available: number;
  lowStockThreshold: number;
  expiryWarningDays: number;
  lowStock: { sku: string; productName: string; available: number }[];
  nearExpiry: { lotCode: string; productName: string; daysLeft: number; qty: number }[];
}

export interface LedgerRow extends StockLedger {
  sku: string;
  productName: string;
  lotCode: string | null;
  locationCode: string | null;
  toLocationCode: string | null;
  creatorName: string | null;
}

export interface MoveInput {
  stockId: ID;
  toLocationId: ID;
  qty: number;
}

export interface AdjustInput {
  stockId: ID;
  qtyDelta: number;
  note: string;
}

/** API trả 204 (không body) khi điều chỉnh ngay; có body khi nhân viên kho gửi yêu cầu chờ Chủ duyệt. */
export interface AdjustResult {
  pendingApproval: boolean;
  requestId: ID;
}

/** Vị trí kèm nhãn sẵn để hiển thị trong ô chọn. */
export interface LocationOption extends Location {
  label: string;
}
