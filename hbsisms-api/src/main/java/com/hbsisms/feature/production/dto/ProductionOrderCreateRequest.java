package com.hbsisms.feature.production.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Tạo lệnh SX — {@code packs} khóa quy cách khay (số khay vật lý); tổng kg quy đổi = plannedQty. */
public record ProductionOrderCreateRequest(
        @NotNull Long productId,
        @NotNull @DecimalMin(value = "0.0001", inclusive = true, message = "Số lượng kế hoạch phải > 0")
                BigDecimal plannedQty,
        LocalDate plannedDueDate,
        String note,
        BigDecimal estimatedProductionCost,
        Long variantId,
        @Valid List<FinishedPackInput> packs) {}
