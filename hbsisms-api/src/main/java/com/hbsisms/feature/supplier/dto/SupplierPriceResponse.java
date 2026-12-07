package com.hbsisms.feature.supplier.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Giá mua một nguyên liệu từ nhà cung cấp (các phiếu đã nhập kho).
 *
 * @param purchases số lần mua (số dòng phiếu có hàng về)
 * @param totalAmount tổng tiền đã mua món này (Σ thực nhận × đơn giá)
 * @param avgPrice giá bình quân theo số lượng (tổng tiền / tổng số lượng)
 * @param previousPrice đơn giá lần mua ngay trước lần gần nhất; trống khi mới mua một lần
 * @param history từng lần mua, mới nhất trước
 */
public record SupplierPriceResponse(
        Long rawMaterialId,
        String rawMaterialCode,
        String rawMaterialName,
        String unit,
        int purchases,
        BigDecimal totalQty,
        BigDecimal totalAmount,
        BigDecimal lastPrice,
        LocalDate lastPurchasedOn,
        String lastReceiptCode,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        BigDecimal avgPrice,
        BigDecimal previousPrice,
        List<Purchase> history) {

    /**
     * Một lần mua món này (một dòng phiếu đã nhập kho).
     *
     * @param purchasedOn ngày hàng về (phiếu cũ chưa có thì ngày lập phiếu)
     * @param amount thực nhận × đơn giá
     */
    public record Purchase(
            Long receiptId,
            String receiptCode,
            LocalDate purchasedOn,
            BigDecimal qty,
            BigDecimal unitPrice,
            BigDecimal amount) {
    }
}
