package com.hbsisms.feature.storefront.dto;

import com.hbsisms.feature.customer.dto.AddressResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Portal {@code /me/orders} detail — enums as UPPERCASE strings for external FE
 * (staff {@code OrderDetailResponse} keeps lowercase {@code @JsonValue}).
 */
public record MeOrderDetailResponse(
        Long id,
        String code,
        String state,
        String paymentStatus,
        String fulfillmentMethod,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal shippingFee,
        /** Cước tham chiếu trước miễn phí / phí nhà xe (không thu trên web nếu pay-on-delivery). */
        BigDecimal shippingFeeReference,
        boolean shippingPayOnDelivery,
        BigDecimal distanceKm,
        boolean distanceEstimated,
        BigDecimal total,
        BigDecimal paidAmount,
        Instant placedAt,
        Instant holdExpiresAt,
        boolean isPreorder,
        BigDecimal depositAmount,
        BigDecimal depositPercent,
        Instant depositDueAt,
        String note,
        /** Lý do hủy / hết hạn lấy từ lịch sử đơn — {@code null} khi đơn chưa hủy. */
        String cancelReason,
        boolean canCancel,
        /**
         * Khi hủy đơn đã cọc: {@code NONE} (chưa cọc / không áp dụng), {@code FORFEIT} (mất cọc),
         * {@code REFUND} (chờ cửa hàng hoàn cọc — lệnh SX chưa duyệt).
         */
        String depositCancelOutcome,
        /** Khách có thể bấm xác nhận đã nhận hàng (đơn đang DELIVERED). */
        boolean canConfirmReceived,
        String customerName,
        MeCustomer customer,
        AddressResponse address,
        List<MeLine> lines,
        List<MeDelivery> deliveries,
        List<MePayment> payments,
        List<MeEvent> events) {

    public record MeCustomer(String name, String phone) {}

    public record MeLine(
            Long id,
            Long variantId,
            String productName,
            String packLabel,
            String sku,
            int qtyKhay,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String imageUrl) {}

    public record MeDelivery(
            LocalDate scheduledDate,
            String timeWindow,
            String state,
            String shipperType,
            String shipperName,
            String carrierPhone,
            String driverName,
            String driverPhone,
            String driverLicensePlate,
            String pickupStopName,
            String pickupStopAddressText,
            BigDecimal pickupStopDistanceKm) {}

    public record MePayment(
            String method,
            String direction,
            String status,
            Instant paidAt,
            String checkoutUrl,
            Long payosOrderCode) {}

    public record MeEvent(Long id, String eventType, String description, Instant createdAt) {}
}
