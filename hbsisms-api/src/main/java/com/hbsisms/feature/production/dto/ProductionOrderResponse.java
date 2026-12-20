package com.hbsisms.feature.production.dto;

import com.hbsisms.feature.catalog.PackSizes;
import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.dto.FinishedPutAwayResponse;
import com.hbsisms.feature.production.MaterialIssue;
import com.hbsisms.feature.production.PreorderDueDates;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.sales.SalesOrder;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record ProductionOrderResponse(
        Long id,
        String code,
        ProductionOrderStatus status,
        Long productId,
        String productCode,
        String productName,
        BigDecimal plannedQty,
        LocalDate plannedDueDate,
        String note,
        BigDecimal estimatedProductionCost,
        BigDecimal estimatedMaterialCost,
        BigDecimal actualQty,
        BigDecimal actualProductionCost,
        BigDecimal actualMaterialCost,
        /** Chi phí NVL chốt sau khóa sổ (null nếu chưa chốt). */
        BigDecimal materialCostFinal,
        /** OH tháng đã chia vào lệnh lúc khóa sổ. */
        BigDecimal overheadAllocated,
        /** Giá vốn chốt / kg (quy đổi 1 kg). Đ/khay lô = × cân nặng khay. */
        BigDecimal unitCostFinal,
        /** Kỳ đã gắn số chốt. */
        Long costClosedPeriodId,
        LocalDate finishedDate,
        BigDecimal defectQty,
        String defectReason,
        /** URL ảnh minh chứng khay hỏng (Cloudinary). */
        List<String> defectProofImageUrls,
        Long finishedVariantId,
        String finishedVariantSku,
        /** Nhãn quy cách (vd. Khay 0,5 kg). */
        String finishedVariantPackLabel,
        /** Cân nặng 1 khay thành phẩm (kg) — null nếu lệnh chưa chọn khay. */
        BigDecimal finishedTrayKg,
        Long finishedReceiptId,
        String finishedReceiptCode,
        boolean allMaterialsSufficient,
        int materialLineCount,
        Long materialIssueId,
        String materialIssueCode,
        String creatorName,
        Instant createdAt,
        Instant approvedAt,
        String approverName,
        Instant completedAt,
        /** Giá vốn tạm / kg sau nhập TP (null nếu chưa hoàn thành). Đ/khay = × trayKg. */
        BigDecimal unitCost,
        /** % markup cấu hình (app_config sell_price_markup_percent). */
        Integer markupPercent,
        /** Giá bán 1 kg = unitCost × (1 + markup/100), tròn 1.000; khay 0,5 kg = nửa. */
        BigDecimal suggestedSellPrice,
        /** Giá niêm yết hiện tại của quy cách thành phẩm. */
        BigDecimal currentListPrice,
        /** Giá đang bán / giá gợi ý của từng khay (chỉ khi lệnh đã hoàn thành). */
        List<TrayPriceResponse> trayPrices,
        /** Lô / HSD / vị trí thành phẩm đã nhập kho (null nếu chưa nhập). */
        FinishedPutAwayResponse finishedPutAway,
        List<ProductionOrderMaterialLineResponse> materials,
        List<ProductionLeftoverResponse> leftovers,
        /** Đơn bán gắn lệnh (đặt trước) — null nếu lệnh SX tay. */
        Long salesOrderId,
        String salesOrderCode,
        /** Ngày dự kiến giao khách từ yêu cầu (SalesRequest.expectedDate). */
        LocalDate customerPromisedDate,
        /** Ngày cần hoàn thành gợi ý (lệnh nháp từ đơn đặt trước) — null nếu đã quá hẹn. */
        LocalDate suggestedDueDate,
        /** Khóa quy cách/SL theo đơn đặt trước — không chọn lại lúc plan/complete. */
        boolean packLocked,
        /** Quy cách khay đã khóa lúc kế hoạch (số khay vật lý). */
        List<PlannedPackResponse> plannedPacks,
        /** Lần gửi Chủ duyệt hàng hỏng gần nhất — null nếu không có. */
        DefectReviewResponse defectReview,
        /** Lý do hủy — null nếu chưa hủy hoặc lệnh hủy từ trước không ghi. */
        String cancelReason,
        String cancelledByName,
        Instant cancelledAt,
        /** Đơn đặt cọc đang chờ hàng từ lệnh này — không cho hủy. */
        boolean cancelBlocked) {

    public static ProductionOrderResponse from(
            ProductionOrder order,
            List<ProductionOrderMaterialLineResponse> materials,
            List<ProductionLeftoverResponse> leftovers) {
        return from(order, materials, leftovers, null, null, null, null, null, List.of(), List.of(), null);
    }

    public static ProductionOrderResponse from(
            ProductionOrder order,
            List<ProductionOrderMaterialLineResponse> materials,
            List<ProductionLeftoverResponse> leftovers,
            BigDecimal unitCost,
            Integer markupPercent,
            BigDecimal suggestedSellPrice,
            BigDecimal currentListPrice,
            FinishedPutAwayResponse finishedPutAway,
            List<TrayPriceResponse> trayPrices) {
        return from(
                order,
                materials,
                leftovers,
                unitCost,
                markupPercent,
                suggestedSellPrice,
                currentListPrice,
                finishedPutAway,
                trayPrices,
                List.of(),
                null);
    }

    public static ProductionOrderResponse from(
            ProductionOrder order,
            List<ProductionOrderMaterialLineResponse> materials,
            List<ProductionLeftoverResponse> leftovers,
            BigDecimal unitCost,
            Integer markupPercent,
            BigDecimal suggestedSellPrice,
            BigDecimal currentListPrice,
            FinishedPutAwayResponse finishedPutAway,
            List<TrayPriceResponse> trayPrices,
            List<PlannedPackResponse> plannedPacks,
            LocalDate suggestedDueDate) {
        MaterialIssue issue = order.getMaterialIssue();
        GoodsReceipt finished = order.getFinishedReceipt();
        var variant = order.getFinishedVariant();
        Instant completedAt = order.getStatus() == ProductionOrderStatus.COMPLETED && finished != null
                ? finished.getCompletedAt()
                : null;
        SalesOrder salesOrder = order.getSalesOrder();
        LocalDate promised = PreorderDueDates.promisedDate(salesOrder);
        boolean packLocked = salesOrder != null && variant != null;
        List<PlannedPackResponse> packs =
                plannedPacks == null ? List.of() : plannedPacks;
        return new ProductionOrderResponse(
                order.getId(),
                order.getCode(),
                order.getStatus(),
                order.getProduct().getId(),
                order.getProduct().getCode(),
                order.getProduct().getName(),
                order.getPlannedQty(),
                order.getPlannedDueDate(),
                order.getNote(),
                order.getEstimatedProductionCost(),
                order.getEstimatedMaterialCost(),
                order.getActualQty(),
                order.getActualProductionCost(),
                order.getActualMaterialCost(),
                order.getMaterialCostFinal(),
                order.getOverheadAllocated(),
                order.getUnitCostFinal(),
                order.getCostClosedPeriodId(),
                order.getFinishedDate(),
                order.getDefectQty(),
                order.getDefectReason(),
                order.getDefectProofImageUrls() == null ? List.of() : List.copyOf(order.getDefectProofImageUrls()),
                variant == null ? null : variant.getId(),
                variant == null ? null : variant.getSku(),
                variant == null ? null : variant.getPackLabel(),
                variant == null ? null : PackSizes.weightKg(variant),
                finished == null ? null : finished.getId(),
                finished == null ? null : finished.getCode(),
                materials.isEmpty()
                        ? order.allMaterialsSufficient()
                        : materials.stream().allMatch(ProductionOrderMaterialLineResponse::sufficient),
                materials.size(),
                issue == null ? null : issue.getId(),
                issue == null ? null : issue.getCode(),
                order.getCreatedBy() == null ? null : order.getCreatedBy().getFullName(),
                order.getCreatedAt(),
                order.getApprovedAt(),
                order.getApprovedBy() == null ? null : order.getApprovedBy().getFullName(),
                completedAt,
                unitCost,
                markupPercent,
                suggestedSellPrice,
                currentListPrice != null
                        ? currentListPrice
                        : (variant == null ? null : variant.getListPrice()),
                trayPrices == null ? List.of() : trayPrices,
                finishedPutAway,
                materials,
                leftovers == null ? List.of() : leftovers,
                salesOrder == null ? null : salesOrder.getId(),
                salesOrder == null ? null : salesOrder.getCode(),
                promised,
                suggestedDueDate,
                packLocked,
                packs,
                DefectReviewResponse.from(order),
                order.getCancelReason(),
                order.getCancelledBy() == null ? null : order.getCancelledBy().getFullName(),
                order.getCancelledAt(),
                order.isNeededBySalesOrder());
    }
}
