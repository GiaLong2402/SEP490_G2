package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.inventory.MinShelfLife;
import com.hbsisms.feature.inventory.QtyTolerance;
import com.hbsisms.feature.inventory.RawMaterial;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Dòng phiếu nhập NVL (dự kiến + thực nhận). {@code amount} = thực nhận × đơn giá (phần dư nhập thêm có thể giá khác).
 *
 * @param qtyDelivered số nhà cung cấp giao, chỉ có khi giao dư quá mức cho phép
 * @param qtyExcessPending phần giao dư chưa vào tồn, chờ Chủ quyết
 * @param excessUnitPrice đơn giá phần dư nhập thêm, chỉ có khi khác {@code unitPrice}
 * @param qtyTolerancePercent mức lệch số lượng cho phép (%) của món này, theo nhóm hàng; phiếu đã nhập giữ mức lúc nhập
 * @param minShelfLifeDays số ngày hạn sử dụng tối thiểu phải còn lúc hàng về; trống = không xét (khay, túi). Phiếu đã nhập giữ
 *     mức lúc nhập
 */
public record ReceiptLineResponse(
        Long id,
        Long rawMaterialId,
        String rawMaterialCode,
        String rawMaterialName,
        String unit,
        BigDecimal qtyExpected,
        BigDecimal qtyReceived,
        BigDecimal qtyDelivered,
        BigDecimal qtyExcessPending,
        String lotCode,
        LocalDate mfgDate,
        LocalDate expDate,
        BigDecimal unitPrice,
        BigDecimal excessUnitPrice,
        BigDecimal amount,
        BigDecimal qtyTolerancePercent,
        Integer minShelfLifeDays) {

    /**
     * @param tolerance mức lệch áp dụng khi dòng chưa chốt mức riêng
     * @param minShelfLife hạn sử dụng tối thiểu áp dụng khi dòng chưa chốt mức riêng
     */
    public static ReceiptLineResponse from(GoodsReceiptLine line, QtyTolerance tolerance, MinShelfLife minShelfLife) {
        RawMaterial material = line.getRawMaterial();
        BigDecimal amount = line.getAmount() == null ? null : line.getAmount().setScale(2, RoundingMode.HALF_UP);
        return new ReceiptLineResponse(
                line.getId(),
                material.getId(),
                material.getCode(),
                material.getName(),
                material.getUnit(),
                line.getQtyExpected(),
                line.getQtyReceived(),
                line.getQtyDelivered(),
                line.getQtyExcessPending(),
                line.getLotCode(),
                line.getMfgDate(),
                line.getExpDate(),
                line.getUnitPrice(),
                line.getExcessUnitPrice(),
                amount,
                line.getQtyTolerancePercent() == null ? tolerance.percentFor(material) : line.getQtyTolerancePercent(),
                line.getMinShelfLifeDays() == null ? minShelfLife.daysFor(material) : line.getMinShelfLifeDays());
    }
}
