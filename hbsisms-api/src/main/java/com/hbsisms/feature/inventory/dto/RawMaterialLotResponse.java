package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.RawMaterialLot;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** Lô NVL ({@code GET /raw-materials/{id}/lots}), theo thứ tự FEFO. */
public record RawMaterialLotResponse(
        Long id,
        String lotCode,
        LocalDate mfgDate,
        LocalDate expDate,
        BigDecimal unitPrice,
        BigDecimal qtyReceived,
        BigDecimal qtyRemaining,
        Long receiptId,
        String receiptCode,
        Instant receivedAt,
        String note,
        /** Số lượng đang chờ Chủ duyệt bỏ; {@code null} khi không có yêu cầu chờ. */
        BigDecimal pendingDiscardQty) {

    public static RawMaterialLotResponse from(RawMaterialLot lot) {
        return from(lot, null);
    }

    public static RawMaterialLotResponse from(RawMaterialLot lot, BigDecimal pendingDiscardQty) {
        GoodsReceipt receipt = lot.getReceipt();
        return new RawMaterialLotResponse(
                lot.getId(),
                lot.getLotCode(),
                lot.getMfgDate(),
                lot.getExpDate(),
                lot.getUnitPrice(),
                lot.getQtyReceived(),
                lot.getQtyRemaining(),
                receipt == null ? null : receipt.getId(),
                receipt == null ? null : receipt.getCode(),
                lot.getReceivedAt(),
                lot.getNote(),
                pendingDiscardQty);
    }
}
