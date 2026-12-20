// Ánh xạ 1-1 bảng trong database/schema.sql sang JSON camelCase (mặc định của Jackson/Spring Boot).
// numeric(14,2) -> number; date -> 'YYYY-MM-DD'; timestamptz -> ISO 8601.
import type * as E from './enums';

export type ID = number;
export type ISODate = string;
export type ISODateTime = string;

export interface AppRole { id: ID; code: string; name: string; permissions: E.Permission[] }

export interface AppUser {
  id: ID; username: string | null; email: string | null; phone: string | null; fullName: string; avatarUrl: string | null;
  userType: E.UserType; roleId: ID | null; employeeCode: string | null; position: string | null; hiredAt: ISODate | null;
  isActive: boolean; lastLoginAt: ISODateTime | null; createdAt: ISODateTime; updatedAt: ISODateTime;
}

export interface Customer {
  id: ID; code: string; customerType: E.CustomerType; name: string; email: string | null; phone: string | null;
  taxCode: string | null; contactName: string | null; contactPhone: string | null; accountUserId: ID | null;
  isActive: boolean; note: string | null;
  createdAt: ISODateTime; updatedAt: ISODateTime;
}

export interface CustomerAddress {
  id: ID; customerId: ID; kind: E.AddressKind; recipientName: string | null; phone: string | null; line1: string;
  ward: string | null; district: string | null; province: string | null; latitude: number | null; longitude: number | null;
  inDeliveryRadius: boolean; distanceKm: number | null;
  /** true = km chim bay (Goong đường đi lỗi) / nhập tay. */
  distanceEstimated?: boolean;
  isDefault: boolean; createdAt: ISODateTime;
}

export interface Category {
  id: ID; code: string; name: string; description: string | null; imageUrl: string | null; parentId: ID | null; sortOrder: number; isActive: boolean;
}

export interface Product {
  id: ID; code: string; name: string; slug: string | null; categoryId: ID | null; description: string | null; storageNote: string | null;
  origin: string | null; imageUrl: string | null; gallery: string[] | null; isPublished: boolean; isActive: boolean;
  /** Cột DB mở rộng; tạm SP = bán, NVL quản lý riêng (không vừa NVL vừa bán). */
  isRawMaterial: boolean; isSellable: boolean; isProducible: boolean; unitId: ID | null;
  createdAt: ISODateTime; updatedAt: ISODateTime;
}

export interface ProductVariant {
  id: ID; productId: ID; sku: string; packLabel: string; unitWeightG: number | null; listPrice: number; packPerCase: number;
  barcode: string | null; isActive: boolean; createdAt: ISODateTime; updatedAt: ISODateTime;
}

export interface VolumeTier { id: ID; variantId: ID; minQtyKhay: number; discountPercent: number }

export interface CustomerPrice {
  id: ID; customerId: ID; variantId: ID; unitPrice: number; status: E.ApprovalStatus; effectiveFrom: ISODate | null; effectiveTo: ISODate | null;
  approvedBy: ID | null; approvedAt: ISODateTime | null; updatedAt: ISODateTime;
}

/** Kho thành phẩm (vị trí chứa tồn theo lô) hoặc kho nguyên liệu (vị trí là khu cất: Khu lạnh / Khu khô). */
export type WarehouseKind = 'finished' | 'raw';
export interface Warehouse { id: ID; code: string; name: string; address: string | null; capacity: number; isActive: boolean; kind?: WarehouseKind }
export interface Location { id: ID; warehouseId: ID; code: string; zone: string | null; capacity: number; note: string | null }
export interface UnitOfMeasure { id: ID; code: string; name: string; isActive: boolean }
export interface RawMaterial {
  id: ID; code: string; name: string; unit: string; unitId: ID | null; qtyOnHand: number; reorderLevel: number | null; isActive: boolean;
  /** Khu cất trong kho nguyên liệu (vị trí của kho loại "raw"). */
  storageLocationId?: ID | null; storageLocationCode?: string | null; storageLocationName?: string | null;
}
/** Dòng BOM — qty cho 1 đơn vị thành phẩm. */
export interface ProductBomLine {
  id: ID;
  productId: ID;
  rawMaterialId: ID | null;
  componentProductId: ID | null;
  qty: number;
  unitId: ID;
  wastePercent: number | null;
  sortOrder: number;
}
export interface Lot { id: ID; lotCode: string; variantId: ID; mfgDate: ISODate | null; expDate: ISODate | null; receivedAt: ISODateTime | null; note: string | null }

export interface Stock {
  id: ID; variantId: ID; lotId: ID; locationId: ID; qtyAvailable: number; qtyHeld: number; qtyQuarantine: number; qtyExpired: number; updatedAt: ISODateTime;
}

export interface StockLedger {
  id: ID; variantId: ID; lotId: ID | null; locationId: ID | null; toLocationId: ID | null; entryType: E.LedgerEntryType; qtyDelta: number;
  balanceAfter: number | null; refType: string | null; refId: ID | null; note: string | null; createdBy: ID | null; createdAt: ISODateTime;
}

/** Nhà cung cấp nguyên liệu (bảng supplier). Không xóa, chỉ ngừng hợp tác. */
export interface Supplier {
  id: ID; code: string; name: string; supplierType: E.SupplierType; taxCode: string | null; contactName: string | null; phone: string | null; email: string | null;
  address: string | null; note: string | null; isActive: boolean; createdAt: ISODateTime; updatedAt: ISODateTime;
  /** Nhóm hàng nhà cung cấp bán (rỗng = chưa phân nhóm). */
  goodsGroups: E.GoodsGroup[];
}

export interface GoodsReceipt {
  id: ID; code: string; receiptType: E.ReceiptType; source: string | null; receivedBy: ID | null; receivedAt: ISODateTime; note: string | null;
}

export interface Stocktake {
  id: ID; code: string; scope: string | null; status: E.StocktakeStatus; createdBy: ID | null; countedBy: ID | null;
  startedAt: ISODateTime | null; closedAt: ISODateTime | null; note: string | null;
  recountCount?: number;
  decidedBy?: ID | null;
  decidedAt?: ISODateTime | null;
  decisionNote?: string | null;
  deciderName?: string | null;
}

export interface StocktakeCountHistory {
  id: ID;
  roundNo: number;
  lineId: ID;
  systemQty: number;
  countedQty: number;
  diff: number;
  recordedAt: ISODateTime;
  recordedByName: string | null;
}

export interface StocktakeLine {
  id: ID; stocktakeId: ID; variantId: ID; lotId: ID | null; locationId: ID | null; systemQty: number; countedQty: number | null; diff: number;
}

export interface DamageReport {
  id: ID; code: string; variantId: ID; lotId: ID | null; locationId: ID | null; qty: number; reason: string | null; status: E.ApprovalStatus;
  reportedBy: ID | null; reviewedBy: ID | null; reportedAt: ISODateTime; reviewedAt: ISODateTime | null; note: string | null;
}

export interface SalesRequestLine {
  id: ID;
  variantId: ID;
  sku: string;
  productName: string | null;
  packLabel: string | null;
  packPerCase: number;
  unit: E.SellUnit;
  qty: number;
  qtyKhay: number;
  fulfillableQty: number | null;
  shortageQty: number | null;
}

export interface SalesRequestShippingQuote {
  distanceKm: number | null;
  distanceEstimated?: boolean;
  inFreeShipZone?: boolean;
  allowed?: boolean;
  blockReason?: string | null;
  fee: number;
  feeBeforeWaiver: number;
  waived?: boolean;
  waivedAmount?: number;
  payer?: 'customer' | 'shop' | null;
  notice?: string | null;
  handler?: 'shop' | 'bus' | null;
  customerPaysCarrier?: boolean;
  /** Địa chỉ backend dùng để tính km + phí. */
  addressId?: ID | null;
  addressText?: string | null;
  /** SHIP_ADDRESS = khách chọn · MATCHED_TEXT = khớp chữ địa chỉ liên hệ · DEFAULT = không khớp → địa chỉ mặc định. */
  addressBasis?: 'SHIP_ADDRESS' | 'MATCHED_TEXT' | 'DEFAULT' | null;
}

export interface SalesRequest {
  id: ID; code: string; customerId: ID | null; customerName: string | null;
  contactPhone: string | null; contactAddress: string | null;
  shipAddressId?: ID | null;
  channel: E.SaleChannel; summary: string | null;
  status: E.RequestStatus; receivedAt: ISODateTime; handledBy: ID | null; note: string | null;
  /** Ngày khách muốn nhận hàng (portal / bulk). */
  neededDate: ISODate | null;
  /** Kết quả khả thi: true=Có, false=Không, null=chưa đánh giá. */
  feasible: boolean | null;
  fulfillableQty: number | null;
  shortageQty: number | null;
  expectedDate: ISODate | null;
  rejectReason: string | null;
  /** Số khay khách yêu cầu (portal / bulk). */
  requestedQty?: number | null;
  availableQty?: number | null;
  orderCode?: string | null;
  /** Dòng hàng (detail); list thường trả []. */
  lines?: SalesRequestLine[];
  /** Phí ship tham chiếu theo địa chỉ yêu cầu (detail). */
  shipping?: SalesRequestShippingQuote | null;
}

export interface Quote {
  id: ID; code: string; customerId: ID; requestId: ID | null; status: E.QuoteStatus; subtotal: number; total: number; validUntil: ISODate | null;
  createdBy: ID | null; approvedBy: ID | null; note: string | null; createdAt: ISODateTime; updatedAt: ISODateTime;
}

export interface QuoteLine {
  id: ID; quoteId: ID; variantId: ID; unit: E.SellUnit; qty: number; qtyKhay: number; unitPrice: number; lineTotal: number; priceBasis: E.PriceBasis;
}

export interface SalesOrder {
  id: ID; code: string; customerId: ID | null; customerName?: string | null; orderType: E.OrderType; channel: E.SaleChannel | null; sourceQuoteId: ID | null;
  paymentMethod: E.PaymentMethod; paymentTermDays: number; paymentStatus: E.PaymentStatus; allocationStatus: E.AllocationStatus;
  fulfillmentMethod: E.FulfillmentMethod; shipAddressId: ID | null; state: E.OrderState; subtotal: number; discountTotal: number;
  shippingFee: number; total: number;
  /** Σ coalesce(finalUnitCost, unitCost, 0) × qtyKhay — BE list/detail. */
  cogs?: number;
  /** Σ lineTotal − cogs dòng — BE list/detail. */
  grossProfit?: number;
  voucherCode: string | null; isOverLimit: boolean; overLimitAmount: number; approvedBy: ID | null;
  placedBy: ID | null; placedAt: ISODateTime; holdExpiresAt: ISODateTime | null;
  isPreorder?: boolean;
  depositAmount?: number;
  depositPercent?: number;
  depositDueAt?: ISODateTime | null;
  /** Snapshot đã thu trên đơn (BE); chi tiết vẫn tính lại từ payments. */
  storedPaidAmount?: number;
  note: string | null;
  createdAt: ISODateTime; updatedAt: ISODateTime;
  recipientName?: string | null;
  recipientPhone?: string | null;
  shipAddressText?: string | null;
  distanceKm?: number | null;
  distanceEstimated?: boolean;
  shippingFeePayer?: 'customer' | 'shop' | null;
  shippingFeeWaived?: number | null;
  shippingFeeOverrideReason?: string | null;
  /** Cước tham chiếu theo bậc km (nhà xe); không cộng vào total khi pay-on-delivery. */
  shippingFeeReference?: number | null;
  shippingPayOnDelivery?: boolean;
}

export interface SalesOrderLine {
  id: ID; orderId: ID; variantId: ID; unit: E.SellUnit; qty: number; qtyKhay: number; unitPrice: number;
  /** COGS tạm lúc OUT. */
  unitCost?: number | null;
  /** COGS chốt sau khóa sổ. */
  finalUnitCost?: number | null;
  discountPct: number;
  lineTotal: number; priceBasis: E.PriceBasis; outstandingQty: number; note: string | null;
}

export interface DeliveryItem { orderLineId: ID; qtyKhay: number }

export type ShipperType = 'staff' | 'carrier';
export type DeliveryFailureReason =
  | 'shop_fault'
  | 'customer_unavailable'
  | 'wrong_address'
  | 'customer_refused'
  | 'other';

export interface Delivery {
  id: ID; code: string | null; orderId: ID; legLabel: string | null; scheduledDate: ISODate | null; timeWindow: string | null;
  fulfillmentMethod: E.FulfillmentMethod; addressId: ID | null; inRadius: boolean; distanceKm: number | null;
  items: DeliveryItem[] | null; state: E.DeliveryState; startedAt: ISODateTime | null; deliveredAt: ISODateTime | null; note: string | null;
  recipientName?: string | null;
  recipientPhone?: string | null;
  addressText?: string | null;
  shipperType?: ShipperType | null;
  shipperName?: string | null;
  /** SĐT nhà xe snapshot lúc bắt đầu gửi. */
  carrierPhone?: string | null;
  /** Tài xế nhà xe snapshot lúc bắt đầu gửi. */
  driverName?: string | null;
  driverPhone?: string | null;
  driverLicensePlate?: string | null;
  carrierStopId?: ID | null;
  pickupStopName?: string | null;
  pickupStopAddressText?: string | null;
  pickupStopLat?: number | null;
  pickupStopLng?: number | null;
  pickupStopDistanceKm?: number | null;
  actualCost?: number | null;
  failureReason?: DeliveryFailureReason | null;
  redeliveryFee?: number | null;
  /** URL ảnh bằng chứng giao hàng (Cloudinary). */
  proofImageUrls?: string[] | null;
}

export interface ReturnItem { variantId: ID; lotId: ID | null; qty: number; amount: number }

export interface SalesReturn {
  id: ID; code: string; orderId: ID | null; deliveryId?: ID | null; customerId: ID | null; reason: string | null; amount: number; items: ReturnItem[] | null;
  status: E.ReturnStatus; refundProofUrl?: string | null; refundedAmount?: number | null; refundNote?: string | null;
  createdBy: ID | null; createdAt: ISODateTime;
}

export interface OrderEvent { id: ID; orderId: ID; eventType: string; description: string | null; createdBy: ID | null; createdAt: ISODateTime }

export interface Payment {
  id: ID; code: string | null; orderId: ID | null; customerId: ID | null; method: E.PaymentMethod; direction: E.PayDirection; amount: number;
  status: E.PayTxnStatus; reference: string | null; gateway: string | null; payosOrderCode: number | null; checkoutUrl: string | null;
  qrCode?: string | null;
  paidAt: ISODateTime; receivedBy: ID | null; note: string | null;
  channel?: E.SaleChannel | null;
  reconcileFlag?: E.PaymentReconcileFlag;
  needsRefund?: boolean;
  /** Ảnh bill hoàn tiền (dòng refund). */
  proofUrl?: string | null;
  /** Phiếu trả mà dòng hoàn thực hiện. */
  salesReturnId?: ID | null;
  salesReturnCode?: string | null;
}

/** 1 lần thu → nhiều đơn (task 71). */
export interface PaymentAllocation {
  id: ID; paymentId: ID; orderId: ID; amount: number; createdAt: ISODateTime;
}

export interface ProductReview {
  id: ID; productId: ID; customerId: ID | null; orderId: ID | null; rating: number; title: string | null; body: string | null;
  status: E.ReviewStatus; createdAt: ISODateTime;
}

export interface Voucher {
  id: ID; code: string; name: string | null; voucherType: E.VoucherType; value: number; minOrder: number; maxDiscount: number | null;
  startsAt: ISODateTime | null; endsAt: ISODateTime | null; usageLimit: number | null; perCustomerLimit: number | null; usedCount: number; isActive: boolean;
}

export interface ApprovalTask {
  id: ID; approvalType: E.ApprovalType; refType: string; refId: ID; title: string; status: E.ApprovalStatus; requestedBy: ID | null;
  decidedBy: ID | null; decidedAt: ISODateTime | null; note: string | null; createdAt: ISODateTime;
}

export interface Notification {
  id: ID; userId: ID; type: string | null; title: string; body: string | null; link: string | null; isRead: boolean; createdAt: ISODateTime;
}

export interface AppConfig { key: string; value: string | null; valueType: 'string' | 'int' | 'bool' | 'json'; description: string | null; updatedBy: ID | null; updatedAt: ISODateTime }

export interface AuditLog { id: ID; userId: ID | null; action: string; entityType: string | null; entityId: ID | null; detail: unknown; ipAddress: string | null; createdAt: ISODateTime }
