package com.hbsisms.feature.storefront.dto;

import java.util.List;

/**
 * Snapshot chỉ-đọc cho trang chính sách / tóm tắt cọc (guest).
 * Không mở toàn bộ {@code /admin/config}.
 */
public record StorePolicySettingsResponse(
        int alwaysFreeShipMaxKm,
        int freeShipMaxKm,
        int freeShipThreshold,
        int busHandoffKm,
        /** Null = không giới hạn km giao. */
        Integer maxDeliveryKm,
        String busFeeNotice,
        int depositPercent,
        int depositPaymentHours,
        int largeOrderQtyThreshold,
        int largeOrderValueThreshold,
        /** % tiền hàng hoàn cho khách khi giao thất bại sau khi đã đi giao (NV / xe khách). */
        int deliveryFailRefundPercent,
        List<StorePolicyFeeBandResponse> feeBands,
        String storeName,
        String storeAddress,
        /** Null = chưa cấu hình. */
        String storePhone,
        /** Null = không hiển thị. */
        String storeOpeningHours) {}
