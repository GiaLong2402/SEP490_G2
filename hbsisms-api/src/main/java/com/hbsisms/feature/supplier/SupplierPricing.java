package com.hbsisms.feature.supplier;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Cách tính giá chung cho trang chi tiết nhà cung cấp và gợi ý nhà cung cấp, để cột "Bình quân" ở thẻ
 * "Giá mua từng món" luôn khớp với giá dùng khi chấm điểm gợi ý.
 */
final class SupplierPricing {

    private SupplierPricing() {
    }

    /** Giá bình quân theo số lượng: tổng tiền / tổng số lượng, làm tròn tới đồng; trống khi chưa có số lượng. */
    static BigDecimal avgPrice(BigDecimal totalAmount, BigDecimal totalQty) {
        return totalQty == null || totalQty.signum() <= 0 ? null : totalAmount.divide(totalQty, 0, RoundingMode.HALF_UP);
    }
}
