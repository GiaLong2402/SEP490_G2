package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.ReceiptType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/**
 * Body of POST /goods-receipts.
 *
 * <p>Phiếu nguyên liệu: bắt buộc {@code supplierId} và {@code expectedDate}; {@code source} bỏ qua (hệ thống lưu
 * tên nhà cung cấp vào đó để các màn cũ vẫn hiện được).
 */
public record GoodsReceiptRequest(
        @NotNull(message = "Loại phiếu là bắt buộc") ReceiptType receiptType,
        @Size(max = 200, message = "Nguồn hàng tối đa 200 ký tự") String source,
        @Size(max = 2000, message = "Ghi chú quá dài") String note,
        @Valid List<FinishedReceiptLineRequest> finishedLines,
        @Valid List<RawReceiptLineRequest> rawLines,
        /** Phiếu NVL: ngày nhà cung cấp hẹn giao (bắt buộc). */
        LocalDate expectedDate,
        /** Phiếu NVL: nhà cung cấp (bắt buộc, đang hợp tác). */
        Long supplierId,
        /** Phiếu NVL: mua để phục vụ lệnh sản xuất nào (không bắt buộc). */
        Long forProductionOrderId,
        /** Phiếu NVL: lập bù phần thiếu của phiếu nào (không bắt buộc, chỉ Chủ / Admin). */
        Long compensatesReceiptId) {

    /** Dạng cũ (chưa có nhà cung cấp / lệnh sản xuất). */
    public GoodsReceiptRequest(
            ReceiptType receiptType,
            String source,
            String note,
            List<FinishedReceiptLineRequest> finishedLines,
            List<RawReceiptLineRequest> rawLines,
            LocalDate expectedDate) {
        this(receiptType, source, note, finishedLines, rawLines, expectedDate, null, null, null);
    }

    /** Phiếu thường, không phải phiếu bù. */
    public GoodsReceiptRequest(
            ReceiptType receiptType,
            String source,
            String note,
            List<FinishedReceiptLineRequest> finishedLines,
            List<RawReceiptLineRequest> rawLines,
            LocalDate expectedDate,
            Long supplierId,
            Long forProductionOrderId) {
        this(receiptType, source, note, finishedLines, rawLines, expectedDate, supplierId, forProductionOrderId, null);
    }
}
