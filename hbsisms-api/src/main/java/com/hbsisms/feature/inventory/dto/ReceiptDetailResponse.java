package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.ReceiptStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Trang chi tiết phiếu nhập: phiếu, các lô đã nhập của từng nguyên liệu và lịch sử thao tác (cũ nhất trước).
 *
 * @param compensates phiếu này lập bù phần thiếu của phiếu nào; trống nếu là phiếu thường
 * @param compensations các phiếu đã lập để bù phần thiếu của phiếu này
 */
public record ReceiptDetailResponse(
        GoodsReceiptResponse receipt, List<Lot> lots, List<Event> history, Link compensates, List<Link> compensations) {

    /** Phiếu liên quan. */
    public record Link(Long id, String code, ReceiptStatus status) {
    }

    /** Một lô nguyên liệu sinh ra từ phiếu. */
    public record Lot(
            Long id, Long rawMaterialId, String lotCode, LocalDate mfgDate, LocalDate expDate, BigDecimal qtyReceived) {
    }

    /**
     * @param type created | completed | excess | excess_rejected | compensated | compensation_completed | short_accepted | cancelled
     * @param at trống khi phiếu cũ đã mất giờ lập phiếu
     * @param items nhận thêm phần dư: các món và số lượng, ví dụ {@code "Cá thu 5 kg"}; lập phiếu bù: mã phiếu bù
     */
    public record Event(String type, String actorName, Instant at, String items, String note) {
    }
}
