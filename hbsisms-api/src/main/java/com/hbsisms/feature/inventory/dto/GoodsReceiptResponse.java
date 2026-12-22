package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.ReceiptStatus;
import com.hbsisms.feature.inventory.ReceiptType;
import com.hbsisms.feature.supplier.Supplier;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Matches FE {@code ReceiptListItem}. {@code supplierName}: tên nhà cung cấp nếu phiếu đã gắn, ngược lại là
 * {@code source} (phiếu cũ gõ tay, phiếu thành phẩm = mã lệnh).
 *
 * @param status phiếu NVL: chờ nhập / hoàn thành / đã hủy; phiếu thành phẩm luôn hoàn thành
 * @param totalAmount NVL/TP đã nhập: tổng thực nhận × đơn giá (vốn); trống khi chờ nhập / hủy / thiếu đơn giá
 * @param lines phiếu NVL: các dòng dự kiến + thực nhận; phiếu thành phẩm / phiếu NVL cũ: rỗng
 * @param delivery phiếu NVL: tình trạng giao hàng của nhà cung cấp; phiếu thành phẩm: trống
 */
public record GoodsReceiptResponse(
        Long id,
        String code,
        ReceiptType receiptType,
        String source,
        Long receivedBy,
        Instant receivedAt,
        String note,
        String receiverName,
        String supplierName,
        List<ReceiptItemResponse> items,
        ReceiptStatus status,
        LocalDate expectedDate,
        Instant completedAt,
        String completerName,
        BigDecimal totalAmount,
        List<ReceiptLineResponse> lines,
        Long supplierId,
        String supplierCode,
        Long forProductionOrderId,
        String forProductionOrderCode,
        ReceiptDeliveryResponse delivery,
        /** Phiếu NVL đã khai nhập kho, đang chờ Chủ duyệt (tồn chưa cộng). */
        boolean completionPending) {

    /** Bản sao kèm tình trạng giao hàng (service tính, cần ngày hôm nay). */
    public GoodsReceiptResponse withDelivery(ReceiptDeliveryResponse value) {
        return new GoodsReceiptResponse(id, code, receiptType, source, receivedBy, receivedAt, note, receiverName,
                supplierName, items, status, expectedDate, completedAt, completerName, totalAmount, lines, supplierId,
                supplierCode, forProductionOrderId, forProductionOrderCode, value, completionPending);
    }

    public static GoodsReceiptResponse from(GoodsReceipt receipt, List<ReceiptItemResponse> items) {
        return from(receipt, items, List.of(), null);
    }

    public static GoodsReceiptResponse from(
            GoodsReceipt receipt, List<ReceiptItemResponse> items, BigDecimal totalAmount) {
        return from(receipt, items, List.of(), totalAmount);
    }

    public static GoodsReceiptResponse from(
            GoodsReceipt receipt, List<ReceiptItemResponse> items, List<ReceiptLineResponse> lines) {
        BigDecimal total = lines.stream().map(ReceiptLineResponse::amount).anyMatch(Objects::nonNull)
                ? lines.stream()
                        .map(ReceiptLineResponse::amount)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)
                : null;
        return from(receipt, items, lines, total);
    }

    public static GoodsReceiptResponse from(
            GoodsReceipt receipt,
            List<ReceiptItemResponse> items,
            List<ReceiptLineResponse> lines,
            BigDecimal totalAmount) {
        String source = receipt.getSource();
        Supplier supplier = receipt.getSupplier();
        String supplierName = supplier != null
                ? supplier.getName()
                : source == null || source.isBlank() ? "—" : source;
        return new GoodsReceiptResponse(
                receipt.getId(),
                receipt.getCode(),
                receipt.getReceiptType(),
                source,
                receipt.getReceivedBy() == null ? null : receipt.getReceivedBy().getId(),
                receipt.getReceivedAt(),
                receipt.getNote(),
                receipt.getReceivedBy() == null ? null : receipt.getReceivedBy().getFullName(),
                supplierName,
                items,
                // getStatus() đã coalesce null → COMPLETED (phiếu cũ trước khi có cột status).
                Objects.requireNonNullElse(receipt.getStatus(), ReceiptStatus.COMPLETED),
                receipt.getExpectedDate(),
                receipt.getCompletedAt(),
                receipt.getCompletedBy() == null ? null : receipt.getCompletedBy().getFullName(),
                totalAmount,
                lines,
                supplier == null ? null : supplier.getId(),
                supplier == null ? null : supplier.getCode(),
                receipt.getForProductionOrderId(),
                receipt.getForProductionOrderCode(),
                null,
                Boolean.TRUE.equals(receipt.getCompletionPending()));
    }
}
