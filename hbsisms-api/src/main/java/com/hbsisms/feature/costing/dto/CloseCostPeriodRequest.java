package com.hbsisms.feature.costing.dto;

/**
 * Khóa sổ kỳ. Nếu chưa nhập chi phí SX chung cho nhãn tháng, phải {@code confirmZeroOverhead=true}.
 */
public record CloseCostPeriodRequest(Boolean confirmZeroOverhead) {

    public boolean confirmsZeroOverhead() {
        return Boolean.TRUE.equals(confirmZeroOverhead);
    }
}
