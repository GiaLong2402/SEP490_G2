import type { ID, ISODate, ISODateTime } from '@/shared/domain/entities';
import type { ProductionOrderStatus } from '@/shared/domain/enums';

/** Một dòng nguyên liệu của lệnh — snapshot định mức (BOM) lúc lập / sửa lệnh (Duy, dòng 48). */
export interface ProductionOrderMaterialLine {
  id: ID;
  rawMaterialId: ID;
  rawMaterialCode: string;
  rawMaterialName: string;
  unit: string;
  /** Định mức cho 1 khay của lệnh (dòng cân ký đã nhân theo cân nặng khay: khay 0,5 kg = nửa định mức 1 kg). */
  bomQtyPerUnit: number;
  wastePercent: number;
  /** = định mức / khay × số khay ÷ (1 − hao hụt%). */
  requiredQty: number;
  onHandQty: number;
  sufficient: boolean;
  stockStatus: string;
  /** Tạm tính theo giá lô FEFO. */
  lineEstimatedCost: number | null;
}

export interface ProductionOrder {
  id: ID;
  code: string;
  status: ProductionOrderStatus;
  productId: ID;
  productCode: string;
  productName: string;
  plannedQty: number;
  plannedDueDate: ISODate | null;
  note: string | null;
  estimatedProductionCost: number | null;
  estimatedMaterialCost: number | null;
  /** Số khay đạt khi báo làm xong. */
  actualQty: number | null;
  actualProductionCost: number | null;
  actualMaterialCost: number | null;
  /** Chi phí NVL chốt sau khóa sổ. */
  materialCostFinal?: number | null;
  /** OH tháng đã chia vào lệnh lúc khóa sổ. */
  overheadAllocated?: number | null;
  /** Giá vốn chốt / kg (quy đổi 1 kg). Đ/khay lô = × trayKg. */
  unitCostFinal?: number | null;
  costClosedPeriodId?: ID | null;
  /** Loại khay chọn lúc lập lệnh (báo làm xong dùng luôn loại này). */
  finishedVariantId: ID | null;
  finishedVariantSku: string | null;
  /** Nhãn quy cách (vd. Khay 0,5 kg). */
  finishedVariantPackLabel?: string | null;
  /** Cân nặng 1 khay thành phẩm (kg), vd. 0.5 — null nếu lệnh chưa chọn khay / API cũ. */
  finishedTrayKg?: number | null;
  finishedReceiptId: ID | null;
  finishedReceiptCode: string | null;
  allMaterialsSufficient: boolean;
  materialLineCount: number;
  materialIssueId: ID | null;
  materialIssueCode: string | null;
  creatorName: string | null;
  createdAt: ISODateTime;
  approvedAt: ISODateTime | null;
  approverName: string | null;
  materials: ProductionOrderMaterialLine[];
  // --- Đã chốt 24/11/2026, backend chưa trả (dòng 51–52). Trống thì giao diện tự ẩn. ---
  /** Số khay hỏng lúc làm (không vào kho, không qua Báo hỏng). */
  defectQty?: number | null;
  defectReason?: string | null;
  /** URL ảnh minh chứng khay hỏng (Cloudinary). */
  defectProofImageUrls?: string[] | null;
  /** Số khay thật nhập kho (bước 4, có thể khác actualQty). */
  receivedQty?: number | null;
  /** Nguyên liệu dư đã trả lại kho: đồ khu lạnh → lô -TL mới, đồ khu khô → cộng lại lô gốc. */
  leftovers?: ProductionLeftover[] | null;
  completedAt?: ISODateTime | null;
  finishedDate?: ISODate | null;
  /** Giá vốn tạm / kg sau nhập TP (null nếu chưa hoàn thành). Đ/khay = × trayKg. */
  unitCost?: number | null;
  /** % markup từ app_config `sell_price_markup_percent`. */
  markupPercent?: number | null;
  /** Gợi ý từ WAC + markup (không tự đổi listPrice). Khay 0,5 kg = nửa giá 1 kg. */
  suggestedSellPrice?: number | null;
  /** Giá niêm yết hiện tại của quy cách thành phẩm. */
  currentListPrice?: number | null;
  /** Giá đang bán / giá gợi ý của từng khay (lệnh đã hoàn thành) — hệ thống không tự đổi giá đang bán. */
  trayPrices?: ProductionTrayPrice[] | null;
  /** Lô / HSD / vị trí thành phẩm đã nhập kho (null nếu chưa nhập). */
  finishedPutAway?: FinishedPutAway | null;
  /** Đơn bán gắn lệnh (đặt trước). */
  salesOrderId?: ID | null;
  salesOrderCode?: string | null;
  /** Ngày dự kiến giao khách từ yêu cầu (SalesRequest.expectedDate). */
  customerPromisedDate?: ISODate | null;
  /** Ngày cần hoàn thành gợi ý (lệnh nháp từ đơn đặt trước); null nếu đã quá hẹn. */
  suggestedDueDate?: ISODate | null;
  /** Khóa quy cách/SL theo đơn đặt trước. */
  packLocked?: boolean;
  /** Quy cách khay đã khóa lúc kế hoạch (số khay vật lý). */
  plannedPacks?: PlannedPack[] | null;
  /** Lần gửi Chủ duyệt hàng hỏng gần nhất (null nếu không có). */
  defectReview?: DefectReview | null;
  /** Trống nếu chưa hủy, hoặc lệnh hủy từ trước không ghi lý do. */
  cancelReason?: string | null;
  cancelledByName?: string | null;
  cancelledAt?: ISODateTime | null;
  /** Đơn đặt cọc đang chờ hàng từ lệnh này: không cho hủy. */
  cancelBlocked?: boolean;
}

/** Legacy: lệnh cũ từng chờ duyệt hỏng. Luồng mới ghi hỏng + ảnh rồi hoàn tất luôn. */
export interface DefectReview {
  status: 'pending' | 'rejected' | 'approved';
  /** Quy đổi khay 1 kg, cùng đơn vị với plannedQty. */
  actualQty: number;
  defectQty: number;
  defectReason: string;
  defectProofImageUrls: string[];
  finishedDate: ISODate;
  /** Số khay đạt thật theo từng quy cách. */
  packs: FinishedPackInput[];
  submittedByName: string | null;
  submittedAt: ISODateTime | null;
  reviewedByName: string | null;
  reviewedAt: ISODateTime | null;
  rejectReason: string | null;
}

/** Quy cách khay khóa lúc kế hoạch. */
export interface PlannedPack {
  variantId: ID;
  sku: string;
  packLabel: string | null;
  trayKg: number;
  qty: number;
}

export interface FinishedPutAway {
  lotCode: string | null;
  expDate: ISODate | null;
  locationCode: string | null;
  locationZone: string | null;
  warehouseName: string | null;
  /** Giá vốn / khay tạm lúc nhập TP. */
  unitCost?: number | null;
  /** Giá vốn / khay chốt sau khóa sổ. */
  unitCostFinal?: number | null;
  /** Tổng số khay thực nhập kho (có thể khác số báo đạt). */
  receivedQty?: number | null;
  /** Tổng kg thực nhập = Σ khay × cân nặng khay. */
  receivedKg?: number | null;
}

export interface ProductionLeftover {
  rawMaterialId: ID;
  rawMaterialName: string;
  unit: string;
  qty: number;
  lotCode: string;
  /** HSD lô nhận phần dư (lô gốc đồ khô có thể không có HSD). */
  expDate: ISODate | null;
  amount: number;
}

export type MaterialIssueStatus = 'pending' | 'completed' | 'cancelled';

export interface MaterialIssueLine {
  id: ID;
  rawMaterialId: ID;
  rawMaterialCode: string;
  rawMaterialName: string;
  unit: string;
  qtyRequired: number;
  qtyIssued: number | null;
  /** Trống khi phiếu còn chờ xuất; sau khi xuất mỗi lô một dòng. */
  rawMaterialLotId: ID | null;
  lotCode: string | null;
  /** Khu lạnh → dư tạo lô -TL, bắt buộc HSD. */
  coldStorage?: boolean;
  /** Hạn lô đã xuất (khu lạnh: HSD dư ≤ hạn này). */
  lotExpDate?: ISODate | null;
}

export interface MaterialIssue {
  id: ID;
  code: string;
  status: MaterialIssueStatus;
  productionOrderId: ID;
  productionOrderCode: string;
  productId: ID;
  productCode: string;
  productName: string;
  creatorName: string | null;
  createdAt: ISODateTime;
  completedAt: ISODateTime | null;
  completerName: string | null;
  note: string | null;
  lines: MaterialIssueLine[];
}

export interface ProductionOrderInput {
  productId: ID;
  plannedQty: number;
  plannedDueDate: ISODate | null;
  note: string | null;
  estimatedProductionCost: number | null;
  /** @deprecated Dùng packs. */
  variantId: ID | null;
  /** Quy cách khay khóa lúc kế hoạch (số khay vật lý). Tổng kg quy đổi = plannedQty. */
  packs: FinishedPackInput[] | null;
}

export type ProductionOrderUpdateInput = Omit<ProductionOrderInput, 'productId'>;

export interface LeftoverInput {
  rawMaterialId: ID;
  qty: number;
  /** Đồ khu lạnh (lô -TL): mặc định hôm nay + 1 ngày, không muộn hơn hạn lô gốc. Đồ khu khô trả về lô gốc → null. */
  expDate: ISODate | null;
}

/** Một quy cách đóng gói khi báo làm xong (1 kg / 0,5 kg). */
export interface FinishedPackInput {
  variantId: ID;
  qty: number;
}

/** POST /production-orders/{id}/complete. */
export interface ProductionCompleteInput {
  actualQty: number;
  actualProductionCost: number | null;
  variantId: ID | null;
  /** Ngày làm xong → ngày sản xuất của lô thành phẩm. */
  finishedDate: ISODate | null;
  defectQty: number | null;
  defectReason: string | null;
  /** URL Cloudinary — bắt buộc (≥1) khi có hỏng; tối đa 5. Không hỏng → []. */
  defectProofImageUrls: string[];
  leftovers: LeftoverInput[];
  /** Chọn/chia quy cách; tổng qty = actualQty. */
  packs: FinishedPackInput[] | null;
}

/** GET /production-orders/bom-products — quyền inventory. */
export interface ProductionBomProduct {
  id: ID;
  code: string;
  name: string;
  isProducible: boolean;
  bomLineCount: number;
  /** Loại khay đang bán — khay 1 kg đứng đầu. */
  variants: ProductionTrayOption[];
}

export interface ProductionTrayPrice {
  variantId: ID;
  sku: string;
  packLabel: string | null;
  unitWeightG: number | null;
  active: boolean;
  /** Khay vừa làm trong lệnh này. */
  produced: boolean;
  listPrice: number | null;
  suggestedPrice: number | null;
}

export interface ProductionTrayOption {
  id: ID;
  sku: string;
  packLabel: string | null;
  unitWeightG: number | null;
}

/** GET /production-orders/material-preview — tồn dùng được (bỏ lô hết hạn). */
export interface ProductionMaterialNeed {
  rawMaterialId: ID;
  rawMaterialCode: string;
  rawMaterialName: string;
  unit: string;
  bomQtyPerUnit: number;
  wastePercent: number | null;
  requiredQty: number;
  onHandQty: number;
  expiredQty: number;
  sufficient: boolean;
  stockStatus: string;
  lineEstimatedCost: number | null;
}

export interface ProductionMaterialPreview {
  productId: ID;
  productCode: string;
  productName: string;
  plannedQty: number;
  estimatedMaterialCost: number;
  allMaterialsSufficient: boolean;
  materials: ProductionMaterialNeed[];
}
