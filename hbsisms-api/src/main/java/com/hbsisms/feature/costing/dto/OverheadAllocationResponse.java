package com.hbsisms.feature.costing.dto;

import com.hbsisms.feature.production.ProductionOrder;
import java.math.BigDecimal;
import java.util.List;

/** Phân bổ OH tháng vào lệnh sau khóa sổ — UI hội đồng. */
public record OverheadAllocationResponse(
        Long periodId,
        String yearMonth,
        String periodStatus,
        BigDecimal overheadTotalAllocated,
        List<Line> lines) {

    public record Line(
            Long productionOrderId,
            String productionOrderCode,
            BigDecimal kgConsumed,
            BigDecimal sharePercent,
            BigDecimal overheadAllocated,
            BigDecimal materialCostFinal,
            BigDecimal unitCostFinal,
            BigDecimal actualQty) {

        public static Line from(
                ProductionOrder order, BigDecimal kgConsumed, BigDecimal sharePercent, BigDecimal overhead) {
            return new Line(
                    order.getId(),
                    order.getCode(),
                    kgConsumed,
                    sharePercent,
                    overhead,
                    order.getMaterialCostFinal(),
                    order.getUnitCostFinal(),
                    order.getActualQty());
        }
    }
}
