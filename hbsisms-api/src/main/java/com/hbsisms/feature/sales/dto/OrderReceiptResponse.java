package com.hbsisms.feature.sales.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Snapshot biên lai bán hàng (trang in) — không phải hóa đơn điện tử.
 * Matches FE {@code Receipt}.
 */
public record OrderReceiptResponse(
        Long orderId,
        String code,
        Instant placedAt,
        /** Thời điểm thanh toán thành công (biên lai ưu tiên hiển thị giờ này). */
        Instant paidAt,
        String customerName,
        String cashierName,
        String paymentMethod,
        /** shop_delivery | pickup | partner_delivery */
        String fulfillmentMethod,
        /** Nhãn tiếng Việt cách giao. */
        String fulfillmentLabel,
        String shipRecipientName,
        String shipPhone,
        /** Địa chỉ giao (null khi lấy tại quầy). */
        String shipAddressText,
        List<OrderReceiptLineResponse> lines,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal total,
        BigDecimal tendered,
        BigDecimal change,
        /** Thông tin cửa hàng (cấu hình admin) tại thời điểm in. */
        String storeName,
        String storeAddress,
        String storePhone) {}
